package com.beyondvision.viewme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class GalleryTest {
    private val utc = ZoneOffset.UTC

    private fun ms(y: Int, mo: Int, d: Int, h: Int = 12, zone: ZoneId = utc) =
        LocalDateTime.of(y, mo, d, h, 0).atZone(zone).toInstant().toEpochMilli()

    private fun raw(
        id: Long,
        video: Boolean = false,
        name: String? = "IMG_$id.jpg",
        path: String? = "DCIM/Camera/",
        bucket: Long = 1,
        bucketName: String? = "Camera",
        taken: Long = 0,
        modified: Long = 0,
        added: Long = 0,
        w: Int = 4000,
        h: Int = 3000,
        duration: Long = 0,
        orientation: Int = 0,
    ) = RawMedia(id, video, name, path, bucket, bucketName, taken, modified, added, 1234, w, h, duration, "image/jpeg", orientation)

    private fun item(id: Long, dateMs: Long, folder: Long = 1, folderName: String = "Camera", video: Boolean = false) =
        Gallery.toItem(raw(id, video = video, bucket = folder, bucketName = folderName, taken = dateMs))

    @Test fun dateFallsBackFromTakenToModifiedToAdded() {
        assertEquals(5000L, Gallery.toItem(raw(1, taken = 5000, modified = 7, added = 9)).dateMs)
        assertEquals(7000L, Gallery.toItem(raw(1, taken = 0, modified = 7, added = 9)).dateMs)
        assertEquals(9000L, Gallery.toItem(raw(1, taken = 0, modified = 0, added = 9)).dateMs)
    }

    @Test fun folderNameFallsBackToPathThenRoot() {
        assertEquals("Camera", Gallery.toItem(raw(1)).folderName)
        assertEquals("Screenshots", Gallery.toItem(raw(1, path = "Pictures/Screenshots/", bucketName = " ")).folderName)
        assertEquals(Gallery.ROOT_NAME, Gallery.toItem(raw(1, path = "", bucketName = null)).folderName)
        assertEquals("Pictures/Screenshots", Gallery.toItem(raw(1, path = "Pictures/Screenshots/")).folderPath)
    }

    @Test fun blankNameUsesId() {
        assertEquals("42", Gallery.toItem(raw(42, name = "")).name)
    }

    @Test fun sidewaysPhotoSwapsSidesButVideoDoesNot() {
        val photo = Gallery.toItem(raw(1, w = 4000, h = 3000, orientation = 90))
        assertEquals(3000, photo.width)
        assertEquals(4000, photo.height)
        val upright = Gallery.toItem(raw(2, w = 4000, h = 3000, orientation = 180))
        assertEquals(4000, upright.width)
        val video = Gallery.toItem(raw(3, video = true, w = 1920, h = 1080, orientation = 90))
        assertEquals(1920, video.width)
    }

    @Test fun durationOnlyForVideos() {
        assertEquals(0L, Gallery.toItem(raw(1, duration = 5000)).durationMs)
        assertEquals(5000L, Gallery.toItem(raw(2, video = true, duration = 5000)).durationMs)
        assertEquals(0L, Gallery.toItem(raw(3, video = true, duration = -1)).durationMs)
    }

    @Test fun buildSortsNewestFirstWithIdTieBreak() {
        val c = Gallery.build(listOf(item(1, 100), item(2, 300), item(3, 300), item(4, 200)))
        assertEquals(listOf(3L, 2L, 4L, 1L), c.items.map { it.id })
        assertEquals(c.items[0], c.byId[3])
    }

    @Test fun foldersGroupByBucketNewestFolderFirst() {
        val c = Gallery.build(
            listOf(
                item(1, 100, folder = 1, folderName = "Camera"),
                item(2, 500, folder = 2, folderName = "Screenshots"),
                item(3, 300, folder = 1, folderName = "Camera", video = true),
                item(4, 50, folder = 3, folderName = "b"),
                item(5, 50, folder = 4, folderName = "A"),
            ),
        )
        assertEquals(listOf("Screenshots", "Camera", "A", "b"), c.folders.map { it.name })
        val camera = c.folders[1]
        assertEquals(listOf(3L, 1L), camera.items.map { it.id })
        assertEquals(3L, camera.cover.id)
        assertEquals(1, camera.photoCount)
        assertEquals(1, camera.videoCount)
    }

    @Test fun filterAcceptsByKind() {
        val photo = item(1, 1)
        val video = item(2, 1, video = true)
        assertTrue(MediaFilter.All.accepts(photo) && MediaFilter.All.accepts(video))
        assertTrue(MediaFilter.Photos.accepts(photo))
        assertFalse(MediaFilter.Photos.accepts(video))
        assertTrue(MediaFilter.Videos.accepts(video))
        assertFalse(MediaFilter.Videos.accepts(photo))
    }

    @Test fun entriesGroupByMonthThenDayWithCounts() {
        val items = listOf(
            item(1, ms(2026, 12, 14, 18)),
            item(2, ms(2026, 12, 14, 9)),
            item(3, ms(2026, 12, 2)),
            item(4, ms(2026, 11, 30)),
        )
        val e = Gallery.entries(items, utc)
        assertEquals(
            listOf(
                GridEntry.Month(YearMonth.of(2026, 12)),
                GridEntry.Day(LocalDate.of(2026, 12, 14), 2),
                GridEntry.Item(items[0]),
                GridEntry.Item(items[1]),
                GridEntry.Day(LocalDate.of(2026, 12, 2), 1),
                GridEntry.Item(items[2]),
                GridEntry.Month(YearMonth.of(2026, 11)),
                GridEntry.Day(LocalDate.of(2026, 11, 30), 1),
                GridEntry.Item(items[3]),
            ),
            e,
        )
        assertEquals(e.size, e.map { it.key }.toSet().size)
    }

    @Test fun entriesUseTheDeviceTimeZone() {
        // 23:30 UTC on the 1st is already the 2nd in Paris.
        val t = ms(2026, 12, 1, 23) + 30 * 60_000
        val paris = ZoneId.of("Europe/Paris")
        assertEquals(LocalDate.of(2026, 12, 1), (Gallery.entries(listOf(item(1, t)), utc)[1] as GridEntry.Day).date)
        assertEquals(LocalDate.of(2026, 12, 2), (Gallery.entries(listOf(item(1, t)), paris)[1] as GridEntry.Day).date)
    }

    @Test fun entriesOfNothingIsEmpty() {
        assertTrue(Gallery.entries(emptyList(), utc).isEmpty())
    }

    @Test fun dayLabels() {
        val today = LocalDate.of(2026, 12, 14)
        assertEquals(DayLabel.Today, Gallery.dayLabel(today, today))
        assertEquals(DayLabel.Yesterday, Gallery.dayLabel(LocalDate.of(2026, 12, 13), today))
        assertEquals(DayLabel.ThisYear, Gallery.dayLabel(LocalDate.of(2026, 1, 1), today))
        assertEquals(DayLabel.OtherYear, Gallery.dayLabel(LocalDate.of(2025, 12, 31), today))
        // Yesterday across a new year.
        assertEquals(DayLabel.Yesterday, Gallery.dayLabel(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1)))
    }

    @Test fun durationFormat() {
        assertEquals("0:00", TimeFormat.duration(0))
        assertEquals("0:05", TimeFormat.duration(4600))
        assertEquals("1:05", TimeFormat.duration(65_000))
        assertEquals("1:00:01", TimeFormat.duration(3_601_000))
        assertEquals("0:00", TimeFormat.duration(-5))
    }

    @Test fun layoutColumns() {
        assertEquals(3, LayoutRules.mediaColumns(300))
        assertEquals(3, LayoutRules.mediaColumns(411))
        assertEquals(11, LayoutRules.mediaColumns(1280))
        assertEquals(2, LayoutRules.folderColumns(300))
        assertEquals(7, LayoutRules.folderColumns(1280))
    }
}
