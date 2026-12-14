package com.beyondvision.viewme

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRulesTest {
    @Test fun jumpsStayInsideTheVideo() {
        assertEquals(15_000L, VideoRules.jump(5_000, 10_000, 60_000))
        assertEquals(0L, VideoRules.jump(5_000, -10_000, 60_000))
        assertEquals(60_000L, VideoRules.jump(55_000, 10_000, 60_000))
        // Unknown length: forward is not capped, back still stops at 0.
        assertEquals(70_000L, VideoRules.jump(60_000, 10_000, 0))
        assertEquals(0L, VideoRules.jump(3_000, -10_000, -1))
    }

    @Test fun seekBarFractions() {
        assertEquals(0.5f, VideoRules.fraction(30_000, 60_000), 0.0001f)
        assertEquals(1f, VideoRules.fraction(90_000, 60_000), 0.0001f)
        assertEquals(0f, VideoRules.fraction(-5, 60_000), 0.0001f)
        assertEquals(0f, VideoRules.fraction(1_000, 0), 0.0001f)
        assertEquals(15_000L, VideoRules.positionAt(0.25f, 60_000))
        assertEquals(60_000L, VideoRules.positionAt(2f, 60_000))
        assertEquals(0L, VideoRules.positionAt(0.5f, 0))
    }

    @Test fun frameNames() {
        assertEquals("holiday_frame_1-02.345.jpg", VideoRules.frameName("holiday.mp4", 62_345))
        assertEquals("holiday_frame_0-00.000.jpg", VideoRules.frameName("holiday.mp4", -4))
        assertEquals("clip.v2_frame_1-00-05.007.jpg", VideoRules.frameName("clip.v2.mkv", 3_605_007))
        assertEquals("video_frame_0-01.000.jpg", VideoRules.frameName(".mp4", 1_000))
        assertEquals("a_b_frame_0-01.000.jpg", VideoRules.frameName("a:b.mp4", 1_000))
        assertEquals("noext_frame_0-01.000.jpg", VideoRules.frameName("noext", 1_000))
    }
}
