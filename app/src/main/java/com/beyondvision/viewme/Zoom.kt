package com.beyondvision.viewme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zoom and pan rules for the photo viewer, as pure functions. Positions and offsets are measured from the centre
 * of the screen box; the photo is first fitted inside the box, then scaled around its centre and moved by the offset.
 */
object ZoomMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f

    /** The photo's size when fitted inside the box, keeping its shape. */
    fun fit(contentW: Float, contentH: Float, boxW: Float, boxH: Float): Pair<Float, Float> {
        if (contentW <= 0f || contentH <= 0f) return boxW to boxH
        val s = min(boxW / contentW, boxH / contentH)
        return contentW * s to contentH * s
    }

    /** How far the photo may move each way along one side: only as far as it overhangs the box. */
    fun maxOffset(fitted: Float, box: Float, scale: Float): Float = max(0f, (fitted * scale - box) / 2f)

    fun clampOffset(offset: Float, fitted: Float, box: Float, scale: Float): Float {
        val m = maxOffset(fitted, box, scale)
        return offset.coerceIn(-m, m)
    }

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    /** The offset that keeps the photo point under [focus] in place when the scale goes from [old] to [new]. */
    fun zoomAround(offset: Float, focus: Float, old: Float, new: Float): Float = focus - (focus - offset) * (new / old)

    fun isZoomed(scale: Float): Boolean = scale > MIN_SCALE + 0.01f
}

object DecodeRules {
    /**
     * The size to decode a photo at: its own size, or smaller so its longer side is at most [maxSide].
     * Never larger than the file.
     */
    fun targetSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val s = maxSide.toDouble() / longest
        return max(1, (width * s).roundToInt()) to max(1, (height * s).roundToInt())
    }

    /** Twice the screen's longer side, so a zoomed photo stays sharp, but at most 4096 px (memory). */
    fun maxSide(screenW: Int, screenH: Int): Int = min(4096, 2 * max(screenW, screenH))
}
