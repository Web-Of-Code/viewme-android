package com.beyondvision.viewme

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Draws edits: one pass turns, mirrors and crops into a new bitmap of the result's size. */
object EditRender {
    fun render(src: Bitmap, s: EditState): Bitmap {
        val (ow, oh) = EditRules.turnedSize(src.width, src.height, s.turns)
        val (l, t, r, b) = (s.crop?.let { EditRules.cropPixels(it, ow, oh) } ?: intArrayOf(0, 0, ow, oh)).toList()
        val out = Bitmap.createBitmap(
            r - l, b - t, Bitmap.Config.ARGB_8888, src.hasAlpha(),
            src.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB),
        )
        val m = EditRules.orientMatrix(src.width, src.height, s.turns, s.mirrored)
        val matrix = Matrix().apply { setValues(floatArrayOf(m[0], m[1], m[2] - l, m[3], m[4], m[5] - t, 0f, 0f, 1f)) }
        Canvas(out).drawBitmap(src, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Decodes a photo upright, in app memory so it can be drawn into another bitmap. */
    fun decode(context: Context, item: MediaItem, sizeFor: (Int, Int) -> Pair<Int, Int>): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, GalleryRepository.uriOf(item))) { d, info, _ ->
            val (w, h) = sizeFor(info.size.width, info.size.height)
            if (w != info.size.width || h != info.size.height) d.setTargetSize(w, h)
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
}

/**
 * Saves an edit as a new photo next to the original (or in Pictures/ViewME when the original's folder can't
 * hold photos, or the file came from another app). The original is never changed. A JPEG keeps the original's
 * EXIF details (date, camera, exposure, location), marked upright and with its new size.
 */
object EditSaver {
    suspend fun save(context: Context, item: MediaItem, state: EditState): String? = withContext(Dispatchers.IO) {
        val result = try {
            val src = EditRender.decode(context, item, EditRules::saveDecodeSize)
            EditRender.render(src, state).also { if (it !== src) src.recycle() }
        } catch (_: Exception) {
            return@withContext null
        } catch (_: OutOfMemoryError) {
            return@withContext null
        }
        val (mime, ext) = EditRules.outputFormat(item.mimeType)
        val resolver = context.contentResolver
        val folder = item.folderPath.takeIf {
            !item.isExternal && (it.startsWith(Environment.DIRECTORY_DCIM) || it.startsWith(Environment.DIRECTORY_PICTURES))
        } ?: "${Environment.DIRECTORY_PICTURES}/${FrameSaver.FOLDER}"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, EditRules.copyName(item.name, ext))
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "$folder/")
            // The original's date, so the copy sits beside it in Dates.
            put(MediaStore.Images.Media.DATE_TAKEN, if (item.dateMs > 0) item.dateMs else System.currentTimeMillis())
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        } catch (_: Exception) {
            null
        }
        if (uri == null) {
            result.recycle()
            return@withContext null
        }
        try {
            val format = if (mime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val ok = resolver.openOutputStream(uri)?.use { result.compress(format, 95, it) } ?: false
            if (!ok) throw IllegalStateException("write failed")
            if (mime == "image/jpeg") copyExif(context, item, uri, result.width, result.height)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: EditRules.copyName(item.name, ext)
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        } finally {
            result.recycle()
        }
    }

    /** The details worth keeping; size and orientation are set fresh, thumbnails are not copied. */
    private val KEPT_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
    )

    private fun copyExif(context: Context, item: MediaItem, target: android.net.Uri, w: Int, h: Int) {
        // Android blanks the location of library photos unless the original is asked for, which needs the
        // media-location permission; without it the copy has no location rather than a false one at 0,0.
        val original = !item.isExternal && GalleryRepository.hasLocation(context)
        val uri = GalleryRepository.uriOf(item).let { if (original) MediaStore.setRequireOriginal(it) else it }
        val source = try {
            context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
        } catch (_: Exception) {
            null
        }
        context.contentResolver.openFileDescriptor(target, "rw")?.use { pfd ->
            val out = ExifInterface(pfd.fileDescriptor)
            if (source != null) {
                for (tag in KEPT_TAGS) {
                    if (!original && tag.startsWith("GPS")) continue
                    source.getAttribute(tag)?.let { out.setAttribute(tag, it) }
                }
            }
            out.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            out.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, w.toString())
            out.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, h.toString())
            out.setAttribute(ExifInterface.TAG_SOFTWARE, "ViewME")
            out.saveAttributes()
        }
    }
}
