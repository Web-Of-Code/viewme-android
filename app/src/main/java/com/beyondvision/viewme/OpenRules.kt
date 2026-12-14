package com.beyondvision.viewme

/** A MediaStore row named by a link another app sent: its id, and whether it is a video (null when unknown). */
data class MediaRef(val id: Long, val isVideo: Boolean?)

/** Rules for files other apps ask ViewME to open, as pure functions over a link's parts. */
object OpenRules {
    private const val MEDIA = "media"
    private const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"

    /**
     * The MediaStore row a link points at, when it is one:
     * - MediaStore's own links: `content://media/external/images/media/123`, `.../video/media/5`, `.../file/7`
     *   (any volume name);
     * - the Files app's Images and Videos sections: `content://com.android.providers.media.documents/document/image:123`.
     * The system photo picker's links (`content://media/picker/...`) carry no library id: null, opened on their own.
     */
    fun mediaRef(authority: String?, segments: List<String>): MediaRef? = when (authority) {
        MEDIA -> {
            if (segments.firstOrNull() == "picker" || segments.firstOrNull() == "picker_get_content") null
            else {
                val id = segments.lastOrNull()?.toLongOrNull()
                val kind = segments.getOrNull(1)
                when {
                    id == null || segments.size < 3 -> null
                    kind == "images" -> MediaRef(id, false)
                    kind == "video" -> MediaRef(id, true)
                    kind == "file" -> MediaRef(id, null)
                    else -> null
                }
            }
        }
        MEDIA_DOCUMENTS -> {
            // document/image:123 (the colon may arrive encoded; Uri segments come decoded).
            val doc = segments.getOrNull(1)?.takeIf { segments.firstOrNull() == "document" }
            val type = doc?.substringBefore(':')
            val id = doc?.substringAfter(':', "")?.toLongOrNull()
            when {
                id == null -> null
                type == "image" -> MediaRef(id, false)
                type == "video" -> MediaRef(id, true)
                else -> null
            }
        }
        else -> null
    }

    /** Whether a MIME type is one ViewME opens. */
    fun isVideo(mime: String?): Boolean = mime?.startsWith("video/") == true

    /** A file name for a link that has none: the last part of its path, else a generic name. */
    fun fallbackName(lastSegment: String?, isVideo: Boolean): String =
        lastSegment?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
            ?: if (isVideo) "video" else "photo"
}
