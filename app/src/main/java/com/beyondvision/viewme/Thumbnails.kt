package com.beyondvision.viewme

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Grid thumbnails from MediaStore's own thumbnail call (photos and video frames alike), kept in memory.
 * Keyed by id and file version, so an edited file gets a fresh thumbnail.
 */
object ThumbnailCache {
    private const val SIZE_PX = 320

    /** An eighth of the app's memory, at most 64 MB. */
    private val cache = object : LruCache<String, Bitmap>(
        minOf(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Files known to give no thumbnail (damaged or unsupported), so they are not read again. */
    private val missing = HashSet<String>()

    /** At most four reads at once: a fast fling should not queue hundreds of decodes. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    private fun key(item: MediaItem) = "${item.id}:${item.version}"

    fun cached(item: MediaItem): Bitmap? = cache.get(key(item))

    suspend fun load(context: Context, item: MediaItem): Bitmap? = withContext(io) {
        val key = key(item)
        cache.get(key)?.let { return@withContext it }
        if (synchronized(missing) { key in missing }) return@withContext null
        try {
            context.contentResolver.loadThumbnail(GalleryRepository.uriOf(item), Size(SIZE_PX, SIZE_PX), null)
                .also { cache.put(key, it) }
        } catch (_: IOException) {
            synchronized(missing) { missing += key }
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            synchronized(missing) { missing += key }
            null
        }
    }
}

@Composable
fun Thumbnail(item: MediaItem?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val key = item?.let { "${it.id}:${it.version}" }
    val image by produceState<ImageBitmap?>(item?.let { ThumbnailCache.cached(it) }?.asImageBitmap(), key) {
        // A reused cell keeps the last item's picture in `value`: always start from this item's.
        value = item?.let { ThumbnailCache.cached(it) }?.asImageBitmap()
        if (item != null && value == null) value = ThumbnailCache.load(context, item)?.asImageBitmap()
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (item != null) {
            Icon(
                if (item.isVideo) ViewIcons.Movie else ViewIcons.Photo, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth(0.35f),
            )
        }
    }
}

/** A folder's cover: its newest item, or the next one when a file gives no thumbnail (damaged or unsupported). */
@Composable
fun FolderCover(items: List<MediaItem>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val candidates = items.take(6)
    val shown by produceState(candidates.firstOrNull { ThumbnailCache.cached(it) != null } ?: candidates.firstOrNull(), candidates) {
        for (item in candidates) {
            if (ThumbnailCache.load(context, item) != null) {
                value = item
                return@produceState
            }
        }
    }
    Thumbnail(shown, modifier)
}
