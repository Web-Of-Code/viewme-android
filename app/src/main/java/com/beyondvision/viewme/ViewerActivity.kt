package com.beyondvision.viewme

import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens a photo or video another app hands over ("Open with", or ViewME as the default viewer). It runs in that
 * app's task, so Back returns there. A file in the library opens with the rest of its folder to swipe through;
 * anything else opens on its own, read through the link the other app granted. It never asks for permissions.
 */
class ViewerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Settings.localized(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.init(this)
        GalleryRepository.init(this)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        val type = intent.type
        // Counted here, before onStart starts a scan: a quick scan can end before the screen first draws.
        val scansBefore = GalleryRepository.scans
        setContent { ThemedApp { OpenedViewer(uri, type, scansBefore, onClose = ::finish) } }
    }

    override fun onStart() {
        super.onStart()
        GalleryRepository.start()
    }
}

/** What the link turned out to be: a library item (by id), or a file on its own. */
private sealed interface Opened {
    data class Library(val id: Long) : Opened
    data class Single(val item: MediaItem) : Opened
}

@Composable
private fun OpenedViewer(uri: Uri, type: String?, scansBefore: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    val repo = GalleryRepository
    // A scan that started after this screen opened, so a file just added is found.
    val firstScan = scansBefore
    val ref = remember(uri) { libraryRef(context, uri) }
    val scanned = repo.scans > firstScan
    var currentId by rememberSaveable { mutableStateOf<Long?>(null) }

    val opened by produceState<Opened?>(null, uri, scanned, repo.access) {
        value = when {
            ref == null || repo.access == Access.None -> Opened.Single(singleItem(context, uri, type))
            !scanned -> null // wait for the library
            repo.contents.byId[ref.id] != null -> Opened.Library(ref.id)
            // Not in the library ViewME can see (limited access, or not indexed yet): on its own.
            else -> Opened.Single(singleItem(context, uri, type))
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val o = opened) {
            null -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            is Opened.Single -> Viewer(listOf(o.item), o.item.id, onCurrent = {}, onClose = { onClose() })
            is Opened.Library -> {
                val start = remember(o) { repo.contents.byId[o.id] }
                // The folder's items, kept up to date: a trashed item drops out, and an empty folder closes.
                val folderId = start?.folderId
                val list = repo.contents.folders.firstOrNull { it.id == folderId }?.items.orEmpty()
                if (list.isEmpty()) LaunchedEffect(Unit) { onClose() }
                else Viewer(list, currentId ?: o.id, onCurrent = { currentId = it }, onClose = { onClose() })
            }
        }
    }
}

/** The library row behind a link, if it is one: MediaStore links, the Files app's media and its storage links. */
private fun libraryRef(context: Context, uri: Uri): MediaRef? {
    OpenRules.mediaRef(uri.authority, uri.pathSegments)?.let { return it }
    // A Files-app link to a file on storage (com.android.externalstorage.documents): ask MediaStore for its row.
    return try {
        MediaStore.getMediaUri(context, uri)?.let { OpenRules.mediaRef(it.authority, it.pathSegments) }
    } catch (_: Exception) {
        null
    }
}

/** A file outside the library, described from what its link tells: name, size and type. */
private suspend fun singleItem(context: Context, uri: Uri, type: String?): MediaItem = withContext(Dispatchers.IO) {
    var name: String? = null
    var size = 0L
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
    } catch (_: Exception) {
        // Some links (file://, a few apps) answer no queries: fall back to the path.
    }
    val mime = type?.takeIf { it.contains('/') && !it.endsWith("/*") }
        ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?: type.orEmpty()
    val video = OpenRules.isVideo(mime)
    MediaItem(
        id = -1L,
        isVideo = video,
        name = name?.takeIf { it.isNotBlank() } ?: OpenRules.fallbackName(uri.lastPathSegment, video),
        folderId = -1L,
        folderName = "",
        folderPath = "",
        dateMs = 0L,
        version = 0L,
        sizeBytes = size,
        width = 0,
        height = 0,
        durationMs = 0L,
        mimeType = mime,
        orientation = 0,
        contentUri = uri.toString(),
    )
}
