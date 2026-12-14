package com.beyondvision.viewme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditRulesTest {
    private val eps = 0.0001f
    private val W = 400
    private val H = 300

    private fun map(s: EditState, x: Float, y: Float) = EditRules.mapPoint(EditRules.orientMatrix(W, H, s.turns, s.mirrored), x, y)

    /** Turning a photo of size (w, h) clockwise: (x, y) goes to (h - y, x). */
    private fun cw(p: Pair<Float, Float>, h: Float) = (h - p.second) to p.first
    private fun ccw(p: Pair<Float, Float>, w: Float) = p.second to (w - p.first)

    private fun outSize(s: EditState) = EditRules.turnedSize(W, H, s.turns)

    private fun assertPoint(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, eps)
        assertEquals(expected.second, actual.second, eps)
    }

    private val points = listOf(0f to 0f, 400f to 0f, 0f to 300f, 123f to 45f, 400f to 300f)

    /** Every step must equal doing that step to the picture already shown, whatever came before. */
    @Test fun stepsComposeWithWhatIsShown() {
        // Each step, and what it does to a point of the picture shown (of size w x h).
        val right: (Pair<Float, Float>, Float, Float) -> Pair<Float, Float> = { p, _, h -> cw(p, h) }
        val left: (Pair<Float, Float>, Float, Float) -> Pair<Float, Float> = { p, w, _ -> ccw(p, w) }
        val flipH: (Pair<Float, Float>, Float, Float) -> Pair<Float, Float> = { p, w, _ -> (w - p.first) to p.second }
        val flipV: (Pair<Float, Float>, Float, Float) -> Pair<Float, Float> = { p, _, h -> p.first to (h - p.second) }
        val steps = listOf(
            EditRules::rotateRight to right, EditRules::flipHorizontal to flipH, EditRules::rotateRight to right,
            EditRules::flipVertical to flipV, EditRules::rotateLeft to left, EditRules::rotateRight to right,
            EditRules::flipHorizontal to flipH, EditRules::rotateLeft to left, EditRules::flipVertical to flipV,
        )
        var s = EditState()
        for ((step, effect) in steps) {
            val before = s
            s = step(s)
            assertTrue(s.turns in 0..3)
            val (bw, bh) = outSize(before)
            for ((x, y) in points) {
                assertPoint(effect(map(before, x, y), bw.toFloat(), bh.toFloat()), map(s, x, y))
            }
        }
    }

    @Test fun fourTurnsAndTwoFlipsGiveTheOriginal() {
        var s = EditState()
        repeat(4) { s = EditRules.rotateRight(s) }
        assertTrue(s.isOriginal)
        s = EditRules.flipVertical(EditRules.flipVertical(s))
        assertTrue(s.isOriginal)
        s = EditRules.rotateLeft(EditRules.rotateRight(EditRules.flipHorizontal(s)))
        assertEquals(EditState(mirrored = true), s)
    }

    @Test fun matrixKeepsPixelsInsideTheResult() {
        for (t in 0..3) for (m in listOf(false, true)) {
            val (ow, oh) = EditRules.turnedSize(W, H, t)
            val mx = EditRules.orientMatrix(W, H, t, m)
            for ((x, y) in points) {
                val (px, py) = EditRules.mapPoint(mx, x, y)
                assertTrue(px in -eps..ow + eps && py in -eps..oh + eps)
            }
        }
    }

    private fun assertCrop(e: CropRect, a: CropRect?) {
        assertEquals(e.left, a!!.left, eps); assertEquals(e.top, a.top, eps)
        assertEquals(e.right, a.right, eps); assertEquals(e.bottom, a.bottom, eps)
    }

    @Test fun cropFollowsTurnsAndFlips() {
        val c = CropRect(0.1f, 0.2f, 0.5f, 0.6f)
        val s = EditState(crop = c, aspect = 2f)
        val r = EditRules.rotateRight(s)
        assertCrop(CropRect(0.4f, 0.1f, 0.8f, 0.5f), r.crop)
        assertEquals(0.5f, r.aspect!!, eps)
        assertCrop(c, EditRules.rotateLeft(r).crop)
        assertCrop(CropRect(0.5f, 0.2f, 0.9f, 0.6f), EditRules.flipHorizontal(s).crop)
        val v = EditRules.flipVertical(s).crop!!
        assertEquals(0.4f, v.top, eps)
        assertEquals(0.8f, v.bottom, eps)
    }

    @Test fun cropPixelsStayInside() {
        assertEquals(listOf(40, 60, 200, 180), EditRules.cropPixels(CropRect(0.1f, 0.2f, 0.5f, 0.6f), 400, 300).toList())
        assertEquals(listOf(0, 0, 400, 300), EditRules.cropPixels(CropRect(-0.1f, -1f, 1.2f, 2f), 400, 300).toList())
        // Never empty.
        assertEquals(listOf(399, 299, 400, 300), EditRules.cropPixels(CropRect(1f, 1f, 1f, 1f), 400, 300).toList())
    }

    @Test fun centredFrames() {
        // 16:9 in a 4:3 photo: full width, centred band.
        val wide = EditRules.centredFrame(16f / 9f, 400, 300)
        assertEquals(0f, wide.left, eps)
        assertEquals(1f, wide.right, eps)
        assertEquals((400f / (16f / 9f)) / 300f, wide.height, eps)
        assertEquals(0.5f, (wide.top + wide.bottom) / 2, eps)
        // 9:16 in a 4:3 photo: full height, centred column.
        val tall = EditRules.centredFrame(9f / 16f, 400, 300)
        assertEquals(1f, tall.height, eps)
        assertEquals((300f * 9f / 16f) / 400f, tall.width, eps)
        // Square in a square photo: all of it.
        assertEquals(CropRect.FULL, EditRules.centredFrame(1f, 500, 500))
    }

    @Test fun moveStaysInside() {
        val c = CropRect(0.2f, 0.2f, 0.6f, 0.5f)
        val m = EditRules.move(c, 0.9f, -0.9f)
        assertEquals(0.6f, m.left, eps)
        assertEquals(1f, m.right, eps)
        assertEquals(0f, m.top, eps)
        assertEquals(0.3f, m.bottom, eps)
    }

    @Test fun freeCornerDrag() {
        val c = CropRect(0.2f, 0.2f, 0.6f, 0.6f)
        // Bottom-right corner to (0.9, 0.7): the top-left stays.
        assertCrop(CropRect(0.2f, 0.2f, 0.9f, 0.7f), EditRules.dragCorner(c, 2, 0.9f, 0.7f, null, 400, 300))
        // Past the edge: stops at the edge.
        assertEquals(1f, EditRules.dragCorner(c, 2, 1.5f, 0.7f, null, 400, 300).right, eps)
        // Past the opposite corner: stops at the smallest size.
        val tiny = EditRules.dragCorner(c, 0, 0.9f, 0.9f, null, 400, 300)
        assertEquals(EditRules.MIN_CROP, tiny.width, eps)
        assertEquals(0.6f, tiny.right, eps)
    }

    @Test fun frameCornerDragKeepsItsShape() {
        val start = EditRules.centredFrame(1f, 400, 300)
        val d = EditRules.dragCorner(start, 2, start.right - 0.1f, 0.2f, 1f, 400, 300)
        assertEquals(1f, (d.width * 400) / (d.height * 300), 0.001f)
        assertEquals(start.left, d.left, eps)
        assertEquals(start.top, d.top, eps)
        // Dragging wide when there is no room below: limited by the height left, still square.
        val e = EditRules.dragCorner(CropRect(0.1f, 0.5f, 0.3f, 0.7f), 2, 1f, 1f, 1f, 400, 300)
        assertEquals(1f, e.bottom, eps)
        assertEquals(1f, (e.width * 400) / (e.height * 300), 0.001f)
    }

    @Test fun copyNamesAndFormats() {
        assertEquals("IMG_1_edited.jpg", EditRules.copyName("IMG_1.jpg", "jpg"))
        assertEquals("shot.v2_edited.png", EditRules.copyName("shot.v2.png", "png"))
        assertEquals("photo_edited.jpg", EditRules.copyName(".heic", "jpg"))
        assertEquals("image/png" to "png", EditRules.outputFormat("image/png"))
        assertEquals("image/jpeg" to "jpg", EditRules.outputFormat("image/heic"))
        assertEquals("image/jpeg" to "jpg", EditRules.outputFormat("image/jpeg"))
    }

    @Test fun saveSizeCapsHugePhotos() {
        assertEquals(4000 to 3000, EditRules.saveDecodeSize(4000, 3000))
        val (w, h) = EditRules.saveDecodeSize(8160, 6144)
        assertTrue(w.toLong() * h <= EditRules.MAX_SAVE_PIXELS)
        assertEquals(8160f / 6144f, w.toFloat() / h, 0.01f)
    }

    @Test fun historyUndoAndDrags() {
        val h = EditHistory()
        assertFalse(h.canUndo)
        h.push(EditRules.rotateRight(h.current))
        h.push(h.current) // same state: no step
        assertTrue(h.canUndo)
        h.beginDrag()
        h.dragTo(h.current.copy(crop = CropRect(0f, 0f, 0.5f, 0.5f)))
        h.dragTo(h.current.copy(crop = CropRect(0f, 0f, 0.6f, 0.6f)))
        h.endDrag()
        assertEquals(CropRect(0f, 0f, 0.6f, 0.6f), h.current.crop)
        h.undo()
        assertEquals(null, h.current.crop)
        assertEquals(1, h.current.turns)
        // A drag that changed nothing leaves no step.
        h.beginDrag()
        h.endDrag()
        h.undo()
        assertFalse(h.changed)
        assertFalse(h.canUndo)
    }
}
