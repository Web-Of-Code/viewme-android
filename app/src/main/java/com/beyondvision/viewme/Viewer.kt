package com.beyondvision.viewme

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.text.format.DateFormat
import android.text.format.Formatter
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The full-screen viewer: swipes through [items] (the list the user tapped in), starting at [startId].
 * Tap shows or hides the bars; Info, Share and Delete act on the photo shown. [onClose] gets the id last shown,
 * so the grid can scroll to it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Viewer(items: List<MediaItem>, startId: Long, onCurrent: (Long) -> Unit, onClose: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var zoomedId by remember { mutableStateOf<Long?>(null) }
    // The photo being edited, if any: the editor covers the viewer until it closes.
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }

    // One video player for the viewer, released when it closes. Only the video on screen is ever loaded:
    // a video opened from the grid starts at once, one reached by swiping waits for its play button.
    val player = remember { newVideoPlayer(context) }
    DisposableEffect(player) { onDispose { player.release() } }
    val video = rememberVideoState(player)
    val startItem = remember { items.firstOrNull { it.id == startId } }
    var playingId by remember { mutableStateOf(startItem?.takeIf { it.isVideo }?.id) }
    // Where each video was left, so swiping back and pressing play carries on from there.
    val resumeAt = remember { mutableMapOf<Long, Long>() }
    var landscape by remember { mutableStateOf(false) }
    var savingFrame by remember { mutableStateOf(false) }
    var lastUse by remember { mutableStateOf(0L) }
    val markUse = { lastUse = System.nanoTime() }

    val startIndex = remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(startIndex) { items.size }
    val current = items.getOrNull(pager.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    val currentId = current?.id ?: startId

    // Report the shown item, so a rotation or rescan reopens on it.
    LaunchedEffect(pager, items) {
        snapshotFlow { pager.currentPage }.collect { p -> items.getOrNull(p)?.let { onCurrent(it.id) } }
    }
    BackHandler { onClose(currentId) }
    SystemBars(visible = chrome)
    KeepScreenOn(video.isPlaying)

    // Swiping away from a playing video stops it and remembers where it was.
    LaunchedEffect(currentId) {
        // When the list changes (a rescan, say after saving a frame), the pager finds its item again by key a frame
        // later: wait, so that brief mismatch does not stop the video. A real page change outlasts the wait.
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        val id = playingId
        if (id != null && id != currentId) {
            // A video watched to the end starts again from the beginning next time.
            resumeAt[id] = if (video.ended) 0L else player.currentPosition
            player.stop()
            player.clearMediaItems()
            playingId = null
        }
    }
    LaunchedEffect(playingId) {
        val item = items.firstOrNull { it.id == playingId } ?: return@LaunchedEffect
        playVideo(player, item, resumeAt[item.id] ?: 0L)
    }
    // Leaving the app (Home, another app, screen off) pauses the video.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // The landscape lock holds while the viewer is open; closing it gives rotation back to the device.
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // While a video plays, the bars hide by themselves after a few seconds without a touch.
    LaunchedEffect(chrome, video.isPlaying, lastUse) {
        if (chrome && video.isPlaying) {
            kotlinx.coroutines.delay(VideoRules.HIDE_CONTROLS_MS)
            chrome = false
        }
    }
    // At the end of a video the bars come back, with play to watch it again.
    LaunchedEffect(video.ended) { if (video.ended) chrome = true }
    val playingCurrent = current != null && current.isVideo && playingId == current.id

    val maxSide = with(LocalConfiguration.current) {
        val d = context.resources.displayMetrics
        DecodeRules.maxSide(d.widthPixels, d.heightPixels)
    }
    val trashed = stringResource(R.string.moved_to_trash)
    val undo = stringResource(R.string.undo)
    val frameSaved = stringResource(R.string.frame_saved)
    val frameFailed = stringResource(R.string.frame_failed)
    val saveFrame = {
        val item = current
        if (item != null && !savingFrame) {
            savingFrame = true
            val at = player.currentPosition
            scope.launch {
                val name = FrameSaver.save(context, item, at)
                savingFrame = false
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(if (name != null) frameSaved.format(name, FrameSaver.FOLDER) else frameFailed)
            }
        }
    }
    var lastTrashed by remember { mutableStateOf<MediaItem?>(null) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        GalleryRepository.refresh()
    }
    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val item = lastTrashed
        if (r.resultCode == Activity.RESULT_OK && item != null) {
            GalleryRepository.refresh()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar(trashed, actionLabel = undo, duration = SnackbarDuration.Long)
                if (answer == SnackbarResult.ActionPerformed) {
                    trashRequest(context, item, trash = false)?.let { restoreLauncher.launch(it) }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pager,
            key = { items[it].id },
            beyondViewportPageCount = 1,
            userScrollEnabled = zoomedId != currentId,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            if (item.isVideo && playingId == item.id) {
                VideoSurface(player, item, onTap = { chrome = !chrome; markUse() })
            } else if (item.isVideo) {
                VideoPoster(item, onTap = { chrome = !chrome }, onPlay = { playingId = item.id; markUse() })
            } else {
                ZoomablePhoto(
                    item = item,
                    maxSide = maxSide,
                    onTap = { chrome = !chrome },
                    onZoomed = { z -> if (z) zoomedId = item.id else if (zoomedId == item.id) zoomedId = null },
                    failed = { Failed() },
                )
            }
        }

        AnimatedVisibility(chrome && current != null, enter = fadeIn(), exit = fadeOut()) {
            if (current != null) TopChrome(
                current,
                onBack = { onClose(currentId) },
                onInfo = { showInfo = true },
                onShare = { share(context, current) },
                onEdit = if (current.isVideo) null else { { editingId = current.id; chrome = true } },
                // Only library files can go to Android's trash.
                onDelete = if (current.isExternal) null else {
                    {
                        lastTrashed = current
                        trashRequest(context, current, trash = true)?.let { trashLauncher.launch(it) }
                    }
                },
            )
        }
        AnimatedVisibility(
            chrome && playingCurrent, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            VideoControls(
                video,
                landscape = landscape,
                saving = savingFrame,
                onRotate = {
                    landscape = !landscape
                    activity?.requestedOrientation =
                        if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                },
                onSaveFrame = saveFrame,
                onUse = markUse,
            )
        }
        // Above the video controls when they show.
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(bottom = if (chrome && playingCurrent) 150.dp else 0.dp),
        )
    }

    val savedCopy = stringResource(R.string.saved_copy)
    val saveFailed = stringResource(R.string.save_failed)
    items.firstOrNull { it.id == editingId }?.let { editing ->
        Editor(
            editing,
            onClose = { editingId = null },
            onSaved = { name ->
                if (name != null) editingId = null
                GalleryRepository.refresh()
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(if (name != null) savedCopy.format(name) else saveFailed)
                }
            },
        )
    }

    if (showInfo && current != null) {
        // Opens at full height: the sheet is short, and half height cut off its last rows.
        ModalBottomSheet(
            onDismissRequest = { showInfo = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) { InfoSheet(current) }
    }
}

/** Hides the status and navigation bars with the viewer's bars; a swipe from the edge shows them for a moment. */
@Composable
private fun SystemBars(visible: Boolean) {
    val view = LocalView.current
    val window = androidx.activity.compose.LocalActivity.current?.window ?: return
    val controller = remember(window) { WindowCompat.getInsetsController(window, view) }
    DisposableEffect(controller) {
        // White bar icons over the black viewer; the gallery's own setting comes back on close.
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNav
        }
    }
    LaunchedEffect(visible) {
        if (visible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun TopChrome(
    item: MediaItem,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onShare: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .statusBarsPadding()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(ViewIcons.Back, stringResource(R.string.back), tint = Color.White) }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                item.name, color = Color.White, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (item.dateMs > 0) Text(
                rememberDateTime(item.dateMs), color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodySmall, maxLines = 1,
            )
        }
        if (onEdit != null) IconButton(onClick = onEdit) { Icon(ViewIcons.Edit, stringResource(R.string.edit), tint = Color.White) }
        IconButton(onClick = onInfo) { Icon(ViewIcons.Info, stringResource(R.string.info), tint = Color.White) }
        IconButton(onClick = onShare) { Icon(ViewIcons.Share, stringResource(R.string.share), tint = Color.White) }
        if (onDelete != null) {
            IconButton(onClick = onDelete) { Icon(ViewIcons.Delete, stringResource(R.string.delete), tint = Color.White) }
        }
    }
}

@Composable
private fun Failed() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        Icon(ViewIcons.Photo, null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.cant_open), color = Color.White.copy(alpha = 0.8f))
    }
}

/** A video's still with a play button, before it plays. */
@Composable
private fun VideoPoster(item: MediaItem, onTap: () -> Unit, onPlay: () -> Unit) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, item.id, item.version) {
        value = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(GalleryRepository.uriOf(item), Size(1280, 1280), null).asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    Box(Modifier.fillMaxSize().clickable(onClick = onTap), contentAlignment = Alignment.Center) {
        val img = image
        if (img != null) Image(img, item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        else ThumbnailFit(item, Modifier.fillMaxSize())
        IconButton(
            onClick = onPlay,
            modifier = Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Icon(ViewIcons.Play, stringResource(R.string.video), tint = Color.White, modifier = Modifier.size(40.dp))
        }
    }
}

@Composable
private fun InfoSheet(item: MediaItem) {
    val context = LocalContext.current
    // Scrolls when a landscape phone is too short for every row; clear of the gesture bar.
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
    ) {
        Text(stringResource(R.string.info), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        InfoRow(stringResource(R.string.info_name), item.name)
        if (item.dateMs > 0) InfoRow(stringResource(R.string.info_date), rememberDateTime(item.dateMs, long = true))
        if (!item.isExternal) {
            InfoRow(stringResource(R.string.info_folder), item.folderPath.ifEmpty { stringResource(R.string.root_folder) })
        }
        if (item.width > 0 && item.height > 0) {
            val mp = item.width.toLong() * item.height / 1_000_000.0
            InfoRow(
                stringResource(R.string.info_dimensions),
                stringResource(R.string.info_dimensions_value, item.width, item.height, mp),
            )
        }
        if (item.isVideo) InfoRow(stringResource(R.string.info_length), TimeFormat.duration(item.durationMs))
        if (item.sizeBytes > 0) InfoRow(stringResource(R.string.info_size), Formatter.formatFileSize(context, item.sizeBytes))
        if (item.mimeType.isNotEmpty()) InfoRow(stringResource(R.string.info_type), item.mimeType)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** "Mon 14 Dec 2026, 10:00" in the device's language and clock style; [long] spells the day and month out. */
@Composable
private fun rememberDateTime(ms: Long, long: Boolean = false): String {
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val skeleton = (if (long) "EEEEdMMMMyyyy" else "EEEdMMMyyyy") + if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
    return remember(ms, locale, skeleton) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
            .format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    }
}

/** Shares the file through the system share sheet; the receiving app gets read access to this one file only. */
private fun share(context: Context, item: MediaItem) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType.ifEmpty { if (item.isVideo) "video/*" else "image/*" }
        putExtra(Intent.EXTRA_STREAM, GalleryRepository.uriOf(item))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        // No app can receive it; the chooser normally says so itself.
    }
}

/**
 * Asks Android to move the file to its trash (or back out of it). Android shows its own confirmation, so
 * ViewME needs no write access; trashed files are deleted for good by Android after 30 days.
 */
private fun trashRequest(context: Context, item: MediaItem, trash: Boolean): IntentSenderRequest? = try {
    val pending = MediaStore.createTrashRequest(context.contentResolver, listOf(GalleryRepository.uriOf(item)), trash)
    IntentSenderRequest.Builder(pending.intentSender).build()
} catch (_: IllegalArgumentException) {
    null
} catch (_: SecurityException) {
    null
}
