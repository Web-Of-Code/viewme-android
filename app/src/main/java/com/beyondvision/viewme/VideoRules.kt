package com.beyondvision.viewme

/** Video player rules, as pure functions. */
object VideoRules {
    /** The back and forward buttons jump this far. */
    const val JUMP_MS = 10_000L

    /** The bars hide by themselves after this long while a video plays. */
    const val HIDE_CONTROLS_MS = 3_000L

    /** A jump stays inside the video; an unknown length (0 or less) only stops at the start. */
    fun jump(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        val target = (positionMs + deltaMs).coerceAtLeast(0)
        return if (durationMs > 0) target.coerceAtMost(durationMs) else target
    }

    /** Seek bar fraction (0..1) for a position. */
    fun fraction(positionMs: Long, durationMs: Long): Float =
        if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    /** Position for a seek bar fraction. */
    fun positionAt(fraction: Float, durationMs: Long): Long =
        if (durationMs <= 0) 0 else (fraction.coerceIn(0f, 1f) * durationMs).toLong()

    /**
     * The file name of a frame saved from a video: the video's name without its extension, then the time in the
     * video. "holiday.mp4" at 1:02.345 gives "holiday_frame_1-02.345.jpg"; past an hour "h-mm-ss.mmm".
     */
    fun frameName(videoName: String, positionMs: Long): String {
        val base = videoName.substringBeforeLast('.').ifBlank { "video" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val ms = positionMs.coerceAtLeast(0)
        val h = ms / 3_600_000
        val m = (ms / 60_000) % 60
        val s = (ms / 1000) % 60
        val milli = ms % 1000
        val time = if (h > 0) "%d-%02d-%02d.%03d".format(h, m, s, milli) else "%d-%02d.%03d".format(m, s, milli)
        return "${base}_frame_$time.jpg"
    }
}
