package com.beyondvision.viewme

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** One MediaStore row as read, before cleaning. Nullable where MediaStore may leave a column empty. */
data class RawMedia(
    val id: Long,
    val isVideo: Boolean,
    val displayName: String?,
    val relativePath: String?,
    val bucketId: Long,
    val bucketName: String?,
    val dateTakenMs: Long,
    val dateModifiedSec: Long,
    val dateAddedSec: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val mimeType: String?,
    val orientation: Int,
)

/** A photo or video, cleaned. [width] and [height] are as shown, after the photo's rotation. */
data class MediaItem(
    val id: Long,
    val isVideo: Boolean,
    val name: String,
    val folderId: Long,
    val folderName: String,
    val folderPath: String,
    /** When it was taken, else when the file was last changed, else when it was added (ms since 1970). */
    val dateMs: Long,
    /** Changes when the file is edited, so a new thumbnail is read. */
    val version: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val mimeType: String,
    val orientation: Int,
    /** Set for a file another app asked ViewME to open that is not in the library: its link. */
    val contentUri: String? = null,
) {
    /** Opened from another app and not in the library: no date, folder, thumbnail or trash. */
    val isExternal: Boolean get() = contentUri != null
}

/** A device folder (MediaStore bucket) with its items, newest first. */
data class Folder(val id: Long, val name: String, val path: String, val items: List<MediaItem>) {
    val cover: MediaItem get() = items.first()
    val photoCount: Int get() = items.count { !it.isVideo }
    val videoCount: Int get() = items.count { it.isVideo }
}

enum class MediaFilter { All, Photos, Videos;
    fun accepts(item: MediaItem): Boolean = when (this) {
        All -> true
        Photos -> !item.isVideo
        Videos -> item.isVideo
    }
}

/** A row of the date-grouped grid: a month heading, a day heading, or one item. */
sealed interface GridEntry {
    val key: String
    data class Month(val month: YearMonth) : GridEntry { override val key = "m$month" }
    data class Day(val date: LocalDate, val count: Int) : GridEntry { override val key = "d$date" }
    data class Item(val item: MediaItem) : GridEntry { override val key = "i${item.id}" }
}

/** How a day heading reads: Today, Yesterday, a weekday and date this year, or a full date. */
enum class DayLabel { Today, Yesterday, ThisYear, OtherYear }

data class GalleryContents(val items: List<MediaItem>, val folders: List<Folder>) {
    val byId: Map<Long, MediaItem> by lazy { items.associateBy { it.id } }

    companion object {
        val EMPTY = GalleryContents(emptyList(), emptyList())
    }
}

object Gallery {
    /** The root of shared storage has no folder name; it is shown as this. */
    const val ROOT_NAME = ""

    fun toItem(raw: RawMedia): MediaItem {
        val path = raw.relativePath.orEmpty().trimEnd('/')
        val folderName = raw.bucketName?.takeIf { it.isNotBlank() }
            ?: path.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: ROOT_NAME
        val dateMs = when {
            raw.dateTakenMs > 0 -> raw.dateTakenMs
            raw.dateModifiedSec > 0 -> raw.dateModifiedSec * 1000
            else -> raw.dateAddedSec * 1000
        }
        // A photo stored sideways (EXIF 90 or 270) shows with its sides swapped.
        val turned = !raw.isVideo && (raw.orientation == 90 || raw.orientation == 270)
        return MediaItem(
            id = raw.id,
            isVideo = raw.isVideo,
            name = raw.displayName?.takeIf { it.isNotBlank() } ?: raw.id.toString(),
            folderId = raw.bucketId,
            folderName = folderName,
            folderPath = path,
            dateMs = dateMs,
            version = raw.dateModifiedSec,
            sizeBytes = raw.sizeBytes,
            width = if (turned) raw.height else raw.width,
            height = if (turned) raw.width else raw.height,
            durationMs = if (raw.isVideo) raw.durationMs.coerceAtLeast(0) else 0,
            mimeType = raw.mimeType.orEmpty(),
            orientation = raw.orientation,
        )
    }

    /** Newest first; same time falls back to the higher id (added later). */
    val newestFirst: Comparator<MediaItem> = compareByDescending<MediaItem> { it.dateMs }.thenByDescending { it.id }

    fun build(items: List<MediaItem>): GalleryContents {
        val sorted = items.sortedWith(newestFirst)
        return GalleryContents(sorted, folders(sorted))
    }

    /** Folders with their items newest first; the folder with the newest item comes first, ties by name. */
    fun folders(sorted: List<MediaItem>): List<Folder> =
        sorted.groupBy { it.folderId }.map { (id, list) ->
            Folder(id, list.first().folderName, list.first().folderPath, list)
        }.sortedWith(
            compareByDescending<Folder> { it.cover.dateMs }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
        )

    /** Items (already newest first) as grid rows: a month heading, then each day's heading and items. */
    fun entries(items: List<MediaItem>, zone: ZoneId): List<GridEntry> {
        val out = ArrayList<GridEntry>(items.size + 32)
        var month: YearMonth? = null
        var day: LocalDate? = null
        var dayHeading = -1
        var dayCount = 0
        fun closeDay() {
            if (dayHeading >= 0) out[dayHeading] = GridEntry.Day(day!!, dayCount)
        }
        for (item in items) {
            val date = localDate(item.dateMs, zone)
            if (date != day) {
                closeDay()
                val m = YearMonth.from(date)
                if (m != month) {
                    out += GridEntry.Month(m)
                    month = m
                }
                day = date
                dayHeading = out.size
                dayCount = 0
                out += GridEntry.Day(date, 0)
            }
            dayCount++
            out += GridEntry.Item(item)
        }
        closeDay()
        return out
    }

    fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun dayLabel(date: LocalDate, today: LocalDate): DayLabel = when {
        date == today -> DayLabel.Today
        date == today.minusDays(1) -> DayLabel.Yesterday
        date.year == today.year -> DayLabel.ThisYear
        else -> DayLabel.OtherYear
    }
}

object TimeFormat {
    /** m:ss under an hour, else h:mm:ss. */
    fun duration(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 500) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

object LayoutRules {
    /** Thumbnail columns: about 110 dp a cell on a phone, at least three. */
    fun mediaColumns(widthDp: Int): Int = maxOf(3, widthDp / 110)

    /** Folder cards: about 170 dp each, at least two. */
    fun folderColumns(widthDp: Int): Int = maxOf(2, widthDp / 170)
}
