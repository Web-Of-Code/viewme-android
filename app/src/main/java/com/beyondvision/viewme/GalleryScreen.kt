package com.beyondvision.viewme

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class Tab(val label: Int) { Dates(R.string.tab_dates), Folders(R.string.tab_folders) }

@Composable
fun GalleryScreen() {
    val context = LocalContext.current
    val repo = GalleryRepository
    var denied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        repo.start()
        denied = repo.access == Access.None
    }
    val ask = { launcher.launch(repo.permissions) }
    val openSettings = {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (repo.access == Access.None) PermissionScreen(denied, ask, openSettings)
        else Gallery(onChangeAccess = ask)
    }
}

@Composable
private fun PermissionScreen(denied: Boolean, onAllow: () -> Unit, onSettings: () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current
    // After a second "Don't allow" Android stops showing the prompt: send the user to settings instead.
    val blocked = denied && GalleryRepository.permissions.none { activity?.shouldShowRequestPermissionRationale(it) == true }
    Message(
        title = stringResource(R.string.permission_title),
        body = stringResource(if (denied) R.string.permission_denied else R.string.permission_body),
    ) {
        if (blocked) Button(onClick = onSettings) { Text(stringResource(R.string.permission_settings)) }
        else {
            Button(onClick = onAllow) { Text(stringResource(R.string.permission_allow)) }
            if (denied) OutlinedButton(onClick = onSettings) { Text(stringResource(R.string.permission_settings)) }
        }
    }
}

@Composable
private fun Message(title: String, body: String, actions: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(ViewIcons.PhotoLibrary, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 420.dp), textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
    }
}

@Composable
private fun Gallery(onChangeAccess: () -> Unit) {
    val repo = GalleryRepository
    val contents = repo.contents
    var tab by rememberSaveable { mutableStateOf(Tab.Dates) }
    var filter by rememberSaveable { mutableStateOf(MediaFilter.All) }
    var openFolder by rememberSaveable { mutableStateOf<Long?>(null) }
    val datesState = rememberLazyGridState()
    val foldersState = rememberLazyGridState()
    val snackbar = remember { SnackbarHostState() }
    // The open viewer: the item shown, and whether it was opened from a folder (else from Dates).
    var viewerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewerInFolder by rememberSaveable { mutableStateOf(false) }
    // After the viewer closes, the grid scrolls to the item last shown if it is off screen.
    var scrollTo by remember { mutableStateOf<Long?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(onClose = { showSettings = false })
        return
    }
    val onOpen = { item: MediaItem ->
        viewerInFolder = openFolder != null
        viewerId = item.id
    }

    // The time zone is read when the list changes; a trip abroad regroups on the next scan or restart.
    val zone = remember(contents) { ZoneId.systemDefault() }
    val shown = remember(contents, filter) { contents.items.filter(filter::accepts) }
    val dateEntries = remember(shown, zone) { Gallery.entries(shown, zone) }
    val folders = remember(shown) { Gallery.folders(shown) }
    val folder = openFolder?.let { id -> folders.firstOrNull { it.id == id } }
    // The folder emptied or was filtered away: go back to the list.
    if (openFolder != null && folder == null && repo.loaded) openFolder = null

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val widthDp = maxWidth.value.toInt()
            Column(Modifier.fillMaxSize()) {
                if (folder != null) {
                    BackHandler { openFolder = null }
                    FolderBar(folder, onBack = { openFolder = null })
                } else {
                    TopBar(scanning = repo.scanning, onRefresh = repo::refresh, onSettings = { showSettings = true })
                    PrimaryTabRow(selectedTabIndex = tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
                        Tab.entries.forEach { t ->
                            Tab(selected = tab == t, onClick = { tab = t }, text = { Text(stringResource(t.label)) })
                        }
                    }
                }
                FilterRow(filter) { filter = it }
                if (repo.access == Access.Partial) PartialBanner(onChangeAccess)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        !repo.loaded -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        contents.items.isEmpty() -> Message(
                            stringResource(R.string.empty_title), stringResource(R.string.empty_body),
                        )
                        shown.isEmpty() -> Message(
                            stringResource(if (filter == MediaFilter.Videos) R.string.empty_videos else R.string.empty_photos),
                            stringResource(R.string.empty_filter_body),
                        ) { OutlinedButton(onClick = { filter = MediaFilter.All }) { Text(stringResource(R.string.filter_all)) } }
                        folder != null -> {
                            val state = rememberSaveable(folder.id, saver = LazyGridState.Saver) { LazyGridState() }
                            val entries = remember(folder, zone) { Gallery.entries(folder.items, zone) }
                            MediaGrid(entries, LayoutRules.mediaColumns(widthDp), state, onOpen, scrollTo) { scrollTo = null }
                        }
                        tab == Tab.Dates -> MediaGrid(
                            dateEntries, LayoutRules.mediaColumns(widthDp), datesState, onOpen, scrollTo,
                        ) { scrollTo = null }
                        else -> FolderGrid(folders, LayoutRules.folderColumns(widthDp), foldersState) { openFolder = it.id }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())

        viewerId?.let { id ->
            // The list the item was tapped in, kept up to date: a trashed or deleted item drops out of it.
            val list = if (viewerInFolder) folder?.items.orEmpty() else shown
            val close = { last: Long -> scrollTo = last; viewerId = null }
            if (list.isEmpty()) {
                LaunchedEffect(Unit) { viewerId = null }
            } else {
                Viewer(list, startId = id, onCurrent = { viewerId = it }, onClose = close)
            }
        }
    }
}

@Composable
private fun TopBar(scanning: Boolean, onRefresh: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val accent = MaterialTheme.colorScheme.primary
            Text(
                buildAnnotatedString {
                    append("View")
                    withStyle(SpanStyle(color = accent)) { append("ME") }
                },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRefresh, enabled = !scanning) {
                Icon(ViewIcons.Refresh, stringResource(R.string.refresh))
            }
            IconButton(onClick = onSettings) { Icon(ViewIcons.Settings, stringResource(R.string.settings)) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun FolderBar(folder: Folder, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(ViewIcons.Back, stringResource(R.string.back)) }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                folderName(folder), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                counts(folder), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}

@Composable
private fun FilterRow(filter: MediaFilter, onChange: (MediaFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val labels = mapOf(
            MediaFilter.All to R.string.filter_all,
            MediaFilter.Photos to R.string.filter_photos,
            MediaFilter.Videos to R.string.filter_videos,
        )
        MediaFilter.entries.forEach { f ->
            FilterChip(selected = filter == f, onClick = { onChange(f) }, label = { Text(stringResource(labels.getValue(f))) })
        }
    }
}

@Composable
private fun PartialBanner(onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.partial_access), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        TextButton(onClick = onChange) { Text(stringResource(R.string.partial_change)) }
    }
}

@Composable
private fun MediaGrid(
    entries: List<GridEntry>,
    columns: Int,
    state: LazyGridState,
    onOpen: (MediaItem) -> Unit,
    scrollTo: Long? = null,
    onScrolled: () -> Unit = {},
) {
    val today = remember { LocalDate.now() }
    val labels = rememberDateLabels()
    LaunchedEffect(scrollTo) {
        val id = scrollTo ?: return@LaunchedEffect
        val index = entries.indexOfFirst { it is GridEntry.Item && it.item.id == id }
        val visible = state.layoutInfo.visibleItemsInfo
        if (index >= 0 && visible.none { it.index == index && it.offset.y >= 0 && it.offset.y + it.size.height <= state.layoutInfo.viewportEndOffset }) {
            state.scrollToItem(index)
        }
        onScrolled()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
    ) {
        items(
            entries,
            key = { it.key },
            span = { if (it is GridEntry.Item) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
            contentType = { it::class },
        ) { e ->
            when (e) {
                is GridEntry.Month -> Text(
                    labels.month(e.month), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 2.dp),
                )
                is GridEntry.Day -> Text(
                    labels.day(e.date, today), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                is GridEntry.Item -> MediaCell(e.item) { onOpen(e.item) }
            }
        }
    }
}

@Composable
private fun MediaCell(item: MediaItem, onClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).padding(1.dp).clickable(onClick = onClick)) {
        Thumbnail(item, Modifier.fillMaxSize())
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f))
                    .padding(start = 2.dp, end = 6.dp, top = 1.dp, bottom = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ViewIcons.Play, stringResource(R.string.video), tint = Color.White, modifier = Modifier.size(16.dp))
                Text(TimeFormat.duration(item.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun FolderGrid(folders: List<Folder>, columns: Int, state: LazyGridState, onOpen: (Folder) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp, top = 8.dp,
            bottom = 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
    ) {
        items(folders, key = { it.id }) { f ->
            Column(
                Modifier.padding(4.dp).clip(RoundedCornerShape(12.dp)).clickable { onOpen(f) }.padding(4.dp),
            ) {
                FolderCover(f.items, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                Text(
                    folderName(f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    counts(f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun folderName(f: Folder): String = f.name.ifEmpty { stringResource(R.string.root_folder) }

@Composable
private fun counts(f: Folder): String {
    val photos = pluralStringResource(R.plurals.photo_count, f.photoCount, f.photoCount)
    val videos = pluralStringResource(R.plurals.video_count, f.videoCount, f.videoCount)
    return when {
        f.videoCount == 0 -> photos
        f.photoCount == 0 -> videos
        else -> stringResource(R.string.count_join, photos, videos)
    }
}

/** Day and month headings in the device's language and date order ("Mon 8 Dec", "Mon, Dec 8", "December 2026"). */
private class DateLabels(val todayText: String, val yesterdayText: String, locale: java.util.Locale) {
    private val thisYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale)
    private val otherYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMMyyyy"), locale)
    private val monthYear = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMyyyy"), locale)

    fun day(date: LocalDate, today: LocalDate): String = when (Gallery.dayLabel(date, today)) {
        DayLabel.Today -> todayText
        DayLabel.Yesterday -> yesterdayText
        DayLabel.ThisYear -> thisYear.format(date)
        DayLabel.OtherYear -> otherYear.format(date)
    }

    fun month(m: YearMonth): String = monthYear.format(m).replaceFirstChar { it.titlecase() }
}

@Composable
private fun rememberDateLabels(): DateLabels {
    val locale = LocalConfiguration.current.locales[0]
    val today = stringResource(R.string.today)
    val yesterday = stringResource(R.string.yesterday)
    return remember(locale, today, yesterday) { DateLabels(today, yesterday, locale) }
}
