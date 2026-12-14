package com.beyondvision.viewme

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the app may read: everything, only the photos and videos the user picked (Android 14+), or nothing. */
enum class Access { Full, Partial, None }

/**
 * The photos and videos on the device, read from MediaStore: one query over images and videos, rerun whenever
 * MediaStore reports a change. Android already indexes the files, their folders and dates.
 */
object GalleryRepository {
    var contents by mutableStateOf(GalleryContents.EMPTY)
        private set

    /** False until the first scan finished, so the UI shows no empty state before it knows. */
    var loaded by mutableStateOf(false)
        private set

    var scanning by mutableStateOf(false)
        private set

    var access by mutableStateOf(Access.None)
        private set

    /** Counts finished scans, so a screen can wait for one that started after it opened. */
    var scans by mutableStateOf(0)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var app: Context
    private var observer: ContentObserver? = null
    private var pending: Job? = null

    /** Asked for together. On Android 14+ the system offers "Allow all" or "Select photos and videos". */
    val permissions: Array<String>
        get() = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
        }

    fun accessOf(context: Context): Access {
        fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 33 &&
                has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO) -> Access.Full
            Build.VERSION.SDK_INT < 33 && has(Manifest.permission.READ_EXTERNAL_STORAGE) -> Access.Full
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
            else -> Access.None
        }
    }

    /** Whether photos can be read with their location (for copies that keep it). */
    fun hasLocation(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun init(context: Context) {
        app = context.applicationContext
        access = accessOf(app)
    }

    /**
     * Rechecks access (it may have changed in system settings or the photo picker), scans now, and from then on
     * scans again (debounced) whenever MediaStore reports a change.
     */
    fun start() {
        access = accessOf(app)
        if (access == Access.None) {
            contents = GalleryContents.EMPTY
            return
        }
        if (observer == null) {
            observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = scheduleScan()
            }.also {
                app.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, it)
                app.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, it)
            }
        }
        refresh()
    }

    private fun scheduleScan() {
        pending?.cancel()
        pending = scope.launch {
            delay(1500) // a copy of many files sends many changes: scan once they settle
            refresh()
        }
    }

    private var again = false

    fun refresh() {
        if (access == Access.None) return
        if (scanning) {
            again = true // a change arrived mid-scan: scan once more when this one ends
            return
        }
        scanning = true
        scope.launch {
            try {
                val built = withContext(Dispatchers.IO) { Gallery.build(query(app).map(Gallery::toItem)) }
                // Nothing changed: keep the shown lists, so nothing jumps.
                if (built.items != contents.items) contents = built
            } catch (_: SecurityException) {
                // Access taken away while scanning; the UI asks again.
                access = accessOf(app)
            } finally {
                scanning = false
                loaded = true
                scans++
                if (again) {
                    again = false
                    refresh()
                }
            }
        }
    }

    fun uriOf(item: MediaItem): Uri = item.contentUri?.let(Uri::parse) ?: ContentUris.withAppendedId(
        if (item.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        item.id,
    )

    private fun query(context: Context): List<RawMedia> {
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.ORIENTATION,
        )
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val out = ArrayList<RawMedia>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns,
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN ($image, $video)", null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                out += RawMedia(
                    id = c.getLong(0),
                    isVideo = c.getInt(1) == video,
                    displayName = c.getString(2),
                    relativePath = c.getString(3),
                    bucketId = c.getLong(4),
                    bucketName = c.getString(5),
                    dateTakenMs = c.getLong(6),
                    dateModifiedSec = c.getLong(7),
                    dateAddedSec = c.getLong(8),
                    sizeBytes = c.getLong(9),
                    width = c.getInt(10),
                    height = c.getInt(11),
                    durationMs = c.getLong(12),
                    mimeType = c.getString(13),
                    orientation = c.getInt(14),
                )
            }
        }
        return out
    }
}
