package com.beyondvision.viewme

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves the video frame at a position as a JPEG photo in Pictures/ViewME. The frame is decoded from the file at
 * the video's full size (not copied off the screen), turned upright as the video plays. Apps may add their own
 * files to shared storage without any permission.
 */
object FrameSaver {
    const val FOLDER = "ViewME"

    /** The saved photo's display name, or null when the frame could not be read or written. */
    suspend fun save(context: Context, video: MediaItem, positionMs: Long): String? = withContext(Dispatchers.IO) {
        val frame = grab(context, video, positionMs) ?: return@withContext null
        val name = VideoRules.frameName(video.name, positionMs)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        try {
            val ok = resolver.openOutputStream(uri)?.use { frame.compress(Bitmap.CompressFormat.JPEG, 95, it) } ?: false
            if (!ok) throw IllegalStateException("write failed")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            // MediaStore may have added " (1)" when the name was taken: report the name it kept.
            resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else name
            } ?: name
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        } finally {
            frame.recycle()
        }
    }

    private fun grab(context: Context, video: MediaItem, positionMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, GalleryRepository.uriOf(video))
            // The exact frame shown, not the nearest key frame.
            retriever.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}
