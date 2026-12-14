package com.beyondvision.viewme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomTest {
    private val eps = 0.001f

    @Test fun fitKeepsShape() {
        // A wide photo in a tall box fills the width.
        assertEquals(1000f to 500f, ZoomMath.fit(4000f, 2000f, 1000f, 2000f))
        // A tall photo in a wide box fills the height.
        assertEquals(500f to 1000f, ZoomMath.fit(1000f, 2000f, 2000f, 1000f))
        // Unknown size: fill the box.
        assertEquals(800f to 600f, ZoomMath.fit(0f, 0f, 800f, 600f))
    }

    @Test fun offsetOnlyAsFarAsThePhotoOverhangs() {
        assertEquals(0f, ZoomMath.maxOffset(1000f, 1000f, 1f), eps)
        assertEquals(500f, ZoomMath.maxOffset(1000f, 1000f, 2f), eps)
        // A short photo zoomed a little still fits: no vertical movement.
        assertEquals(0f, ZoomMath.maxOffset(500f, 2000f, 2f), eps)
        assertEquals(500f, ZoomMath.clampOffset(900f, 1000f, 1000f, 2f), eps)
        assertEquals(-500f, ZoomMath.clampOffset(-900f, 1000f, 1000f, 2f), eps)
        assertEquals(0f, ZoomMath.clampOffset(300f, 1000f, 1000f, 1f), eps)
    }

    @Test fun scaleLimits() {
        assertEquals(1f, ZoomMath.clampScale(0.5f), eps)
        assertEquals(5f, ZoomMath.clampScale(9f), eps)
        assertEquals(2f, ZoomMath.clampScale(2f), eps)
        assertFalse(ZoomMath.isZoomed(1f))
        assertFalse(ZoomMath.isZoomed(1.005f))
        assertTrue(ZoomMath.isZoomed(1.2f))
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        // Zooming 1 -> 2 around a point 100 right of centre moves the photo 100 left.
        assertEquals(-100f, ZoomMath.zoomAround(0f, 100f, 1f, 2f), eps)
        // Around the centre nothing moves.
        assertEquals(0f, ZoomMath.zoomAround(0f, 0f, 1f, 3f), eps)
        // The photo point under the focus stays under it: (focus - offset) / scale is the same before and after.
        val before = (100f - 40f) / 2f
        val after = ZoomMath.zoomAround(40f, 100f, 2f, 4f)
        assertEquals(before, (100f - after) / 4f, eps)
        // Zooming back to 1 around the same point undoes it.
        assertEquals(0f, ZoomMath.zoomAround(-100f, 100f, 2f, 1f), eps)
    }

    @Test fun decodeSizeShrinksOnlyLargePhotos() {
        assertEquals(1600 to 1200, DecodeRules.targetSize(1600, 1200, 4096))
        assertEquals(4096 to 3072, DecodeRules.targetSize(8000, 6000, 4096))
        assertEquals(2048 to 4096, DecodeRules.targetSize(3000, 6000, 4096))
        assertEquals(1 to 4096, DecodeRules.targetSize(1, 100_000, 4096))
        assertEquals(0 to 0, DecodeRules.targetSize(0, 0, 4096))
    }

    @Test fun decodeLimitFromScreen() {
        assertEquals(4096, DecodeRules.maxSide(1600, 2560))
        assertEquals(2400, DecodeRules.maxSide(720, 1200))
    }
}
