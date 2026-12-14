package com.beyondvision.viewme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRulesTest {
    private fun ref(authority: String?, path: String) = OpenRules.mediaRef(authority, path.split('/').filter { it.isNotEmpty() })

    @Test fun mediaStoreLinks() {
        assertEquals(MediaRef(123, false), ref("media", "external/images/media/123"))
        assertEquals(MediaRef(5, true), ref("media", "external_primary/video/media/5"))
        assertEquals(MediaRef(7, null), ref("media", "external/file/7"))
        assertNull(ref("media", "external/audio/media/9"))
        assertNull(ref("media", "external/images/media"))
        assertNull(ref("media", "external/images/media/abc"))
    }

    @Test fun photoPickerLinksAreNotLibraryIds() {
        assertNull(ref("media", "picker/0/com.android.providers.media.photopicker/media/1000"))
        assertNull(ref("media", "picker_get_content/0/com.android.providers.media.photopicker/media/1000"))
    }

    @Test fun filesAppMediaDocuments() {
        assertEquals(MediaRef(42, false), ref("com.android.providers.media.documents", "document/image:42"))
        assertEquals(MediaRef(43, true), ref("com.android.providers.media.documents", "document/video:43"))
        assertNull(ref("com.android.providers.media.documents", "document/audio:44"))
        assertNull(ref("com.android.providers.media.documents", "root/images_root"))
    }

    @Test fun otherAppsLinksAreNotLibraryIds() {
        assertNull(ref("com.android.externalstorage.documents", "document/primary:DCIM/a.jpg"))
        assertNull(ref("com.example.mail.provider", "attachments/1/2"))
        assertNull(ref(null, "sdcard/DCIM/a.jpg"))
    }

    @Test fun videoMime() {
        assertTrue(OpenRules.isVideo("video/mp4"))
        assertFalse(OpenRules.isVideo("image/jpeg"))
        assertFalse(OpenRules.isVideo(null))
    }

    @Test fun fallbackNames() {
        assertEquals("a.jpg", OpenRules.fallbackName("primary:DCIM/a.jpg", false))
        assertEquals("b.mp4", OpenRules.fallbackName("b.mp4", true))
        assertEquals("video", OpenRules.fallbackName(null, true))
        assertEquals("photo", OpenRules.fallbackName("", false))
    }
}
