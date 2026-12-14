package com.beyondvision.viewme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A crop rectangle in fractions (0..1) of the turned and flipped photo. */
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        val FULL = CropRect(0f, 0f, 1f, 1f)
    }
}

/** The crop shapes offered: free, or the Windows ViewME frames (width:height in pixels). */
enum class CropShape(val aspect: Float?) {
    Free(null), Wide(16f / 9f), Tall(9f / 16f), Square(1f)
}

/**
 * One state of an edit. The photo is turned [turns] quarter turns clockwise, then mirrored left to right when
 * [mirrored]; every mix of turns and flips comes down to these two. [crop] is in the result's fractions;
 * [aspect] is the locked width:height in pixels of a frame, or null for a free crop.
 */
data class EditState(
    val turns: Int = 0,
    val mirrored: Boolean = false,
    val crop: CropRect? = null,
    val aspect: Float? = null,
) {
    val isOriginal: Boolean get() = turns == 0 && !mirrored && crop == null
}

/** Edit rules as pure functions: turning, flipping, cropping, and the pixel maths for saving. */
object EditRules {
    /** Crops never get smaller than this fraction of a side. */
    const val MIN_CROP = 0.05f

    fun rotateRight(s: EditState): EditState = s.copy(
        // Turning a mirrored photo clockwise is the same as mirroring a photo turned counter-clockwise.
        turns = Math.floorMod(s.turns + if (s.mirrored) -1 else 1, 4),
        crop = s.crop?.let(::cropTurnedRight),
        aspect = s.aspect?.let { 1f / it },
    )

    fun rotateLeft(s: EditState): EditState = s.copy(
        turns = Math.floorMod(s.turns + if (s.mirrored) 1 else -1, 4),
        crop = s.crop?.let(::cropTurnedLeft),
        aspect = s.aspect?.let { 1f / it },
    )

    fun flipHorizontal(s: EditState): EditState = s.copy(
        mirrored = !s.mirrored,
        crop = s.crop?.let { CropRect(1f - it.right, it.top, 1f - it.left, it.bottom) },
    )

    /** Top to bottom: the same as mirroring and a half turn. */
    fun flipVertical(s: EditState): EditState = s.copy(
        turns = Math.floorMod(s.turns + 2, 4),
        mirrored = !s.mirrored,
        crop = s.crop?.let { CropRect(it.left, 1f - it.bottom, it.right, 1f - it.top) },
    )

    private fun cropTurnedRight(c: CropRect) = CropRect(1f - c.bottom, c.left, 1f - c.top, c.right)
    private fun cropTurnedLeft(c: CropRect) = CropRect(c.top, 1f - c.right, c.bottom, 1f - c.left)

    /** The size of the turned photo: sides swap after an odd number of quarter turns. */
    fun turnedSize(w: Int, h: Int, turns: Int): Pair<Int, Int> = if (turns % 2 == 1) h to w else w to h

    /**
     * Where a source pixel lands in the turned and mirrored photo, as an affine map x' = a·x + b·y + tx,
     * y' = c·x + d·y + ty. Returned as (a, b, tx, c, d, ty).
     */
    fun orientMatrix(w: Int, h: Int, turns: Int, mirrored: Boolean): FloatArray {
        val W = w.toFloat()
        val H = h.toFloat()
        val m = when (Math.floorMod(turns, 4)) {
            1 -> floatArrayOf(0f, -1f, H, 1f, 0f, 0f)
            2 -> floatArrayOf(-1f, 0f, W, 0f, -1f, H)
            3 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, W)
            else -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
        }
        if (mirrored) {
            val outW = turnedSize(w, h, turns).first.toFloat()
            m[0] = -m[0]; m[1] = -m[1]; m[2] = outW - m[2]
        }
        return m
    }

    fun mapPoint(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        (m[0] * x + m[1] * y + m[2]) to (m[3] * x + m[4] * y + m[5])

    /** The crop in whole pixels of a photo [w] x [h] (already turned), inside the photo and at least 1 px. */
    fun cropPixels(c: CropRect, w: Int, h: Int): IntArray {
        val l = (c.left * w).roundToInt().coerceIn(0, w - 1)
        val t = (c.top * h).roundToInt().coerceIn(0, h - 1)
        val r = (c.right * w).roundToInt().coerceIn(l + 1, w)
        val b = (c.bottom * h).roundToInt().coerceIn(t + 1, h)
        return intArrayOf(l, t, r, b)
    }

    /** The largest centred crop of [aspect] (width:height in pixels) in a photo [w] x [h]. */
    fun centredFrame(aspect: Float, w: Int, h: Int): CropRect {
        if (w <= 0 || h <= 0) return CropRect.FULL
        val photoAspect = w.toFloat() / h
        return if (aspect >= photoAspect) {
            val hf = photoAspect / aspect
            CropRect(0f, (1f - hf) / 2f, 1f, (1f + hf) / 2f)
        } else {
            val wf = aspect / photoAspect
            CropRect((1f - wf) / 2f, 0f, (1f + wf) / 2f, 1f)
        }
    }

    /** Moves the crop by a fraction of the photo, keeping it inside. */
    fun move(c: CropRect, dx: Float, dy: Float): CropRect {
        val x = (c.left + dx).coerceIn(0f, 1f - c.width)
        val y = (c.top + dy).coerceIn(0f, 1f - c.height)
        return CropRect(x, y, x + c.width, y + c.height)
    }

    /**
     * Drags one corner (0 top-left, 1 top-right, 2 bottom-right, 3 bottom-left) to (x, y), in fractions; the
     * opposite corner stays put. With an [aspect] (pixels) the shape is kept, sized by the drag's width.
     */
    fun dragCorner(c: CropRect, corner: Int, x: Float, y: Float, aspect: Float?, w: Int, h: Int): CropRect {
        val fixedX = if (corner == 0 || corner == 3) c.right else c.left
        val fixedY = if (corner == 0 || corner == 1) c.bottom else c.top
        val leftward = corner == 0 || corner == 3
        val upward = corner == 0 || corner == 1
        // The room there is from the fixed corner to the photo's edge, in the drag's direction.
        val roomX = if (leftward) fixedX else 1f - fixedX
        val roomY = if (upward) fixedY else 1f - fixedY
        var cw = (if (leftward) fixedX - x else x - fixedX).coerceIn(MIN_CROP, roomX)
        var ch = (if (upward) fixedY - y else y - fixedY).coerceIn(MIN_CROP, roomY)
        if (aspect != null && w > 0 && h > 0) {
            // Height in fractions for this width at this pixel shape: ch = cw * w / (h * aspect).
            val k = w.toFloat() / (h * aspect)
            ch = cw * k
            if (ch > roomY) { ch = roomY; cw = ch / k }
            if (ch < MIN_CROP) { ch = MIN_CROP; cw = min(roomX, ch / k) }
        }
        val l = if (leftward) fixedX - cw else fixedX
        val t = if (upward) fixedY - ch else fixedY
        return CropRect(l, t, l + cw, t + ch)
    }

    /** "IMG_1.jpg" with ".jpg" gives "IMG_1_edited.jpg"; MediaStore adds " (1)" if that name is taken. */
    fun copyName(name: String, extension: String): String {
        val base = name.substringBeforeLast('.').ifBlank { "photo" }
        return "${base}_edited.$extension"
    }

    /** What to save as: PNG stays PNG (no quality loss); everything else becomes JPEG. */
    fun outputFormat(mime: String): Pair<String, String> =
        if (mime.equals("image/png", ignoreCase = true)) "image/png" to "png" else "image/jpeg" to "jpg"

    /** Largest photo decoded for saving, in pixels: a 24 MP photo (with its copy) fits in memory. */
    const val MAX_SAVE_PIXELS = 24_000_000L

    /** Size to decode at for saving: the full size, or scaled down to [MAX_SAVE_PIXELS]. */
    fun saveDecodeSize(w: Int, h: Int): Pair<Int, Int> {
        val px = w.toLong() * h
        if (px <= MAX_SAVE_PIXELS || px <= 0) return w to h
        val s = Math.sqrt(MAX_SAVE_PIXELS.toDouble() / px)
        return max(1, (w * s).toInt()) to max(1, (h * s).toInt())
    }
}

/** Undo for the editor: every change is a new state; undo steps back. */
class EditHistory(start: EditState = EditState()) {
    private val states = ArrayList<EditState>().apply { add(start) }

    val current: EditState get() = states.last()
    val canUndo: Boolean get() = states.size > 1
    val changed: Boolean get() = current != states.first()

    fun push(s: EditState) {
        if (s != current) states += s
    }

    /** Starts a drag: one undo step for the whole drag, however many moves it has. */
    fun beginDrag() {
        states += current
    }

    /** A move during a drag: replaces the drag's state. */
    fun dragTo(s: EditState) {
        states[states.size - 1] = s
    }

    /** Ends a drag; a drag that changed nothing leaves no undo step. */
    fun endDrag() {
        if (states.size > 1 && states[states.size - 1] == states[states.size - 2]) states.removeAt(states.size - 1)
    }

    fun undo() {
        if (canUndo) states.removeAt(states.size - 1)
    }
}
