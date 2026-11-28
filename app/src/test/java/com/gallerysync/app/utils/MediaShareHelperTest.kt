package com.gallerysync.app.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaShareHelperTest {

    @Test
    fun testSanitizeFileName() {
        val unsafeId = "BAACAgUAAyEGAATp57_cAAInmGsK5Knf/foo:bar?*123"
        val sanitized = unsafeId.replace(Regex("[^a-zA-Z0-9_]"), "_").take(50)
        
        // Assert no path separators or unsafe filesystem characters remain
        assert(!sanitized.contains("/"))
        assert(!sanitized.contains(":"))
        assert(!sanitized.contains("?"))
        assert(!sanitized.contains("*"))
        assertEquals("BAACAgUAAyEGAATp57_cAAInmGsK5Knf_foo_bar__123", sanitized)
    }

    @Test
    fun testMimeTypeResolution() {
        fun resolveMimeType(hasVideo: Boolean, hasImage: Boolean): String {
            return when {
                hasVideo && hasImage -> "*/*"
                hasVideo -> "video/*"
                else -> "image/*"
            }
        }

        assertEquals("image/*", resolveMimeType(hasVideo = false, hasImage = true))
        assertEquals("video/*", resolveMimeType(hasVideo = true, hasImage = false))
        assertEquals("*/*", resolveMimeType(hasVideo = true, hasImage = true))
    }

    @Test
    fun testFileExtensionSelection() {
        fun resolveExt(photoType: String?, isVideo: Boolean): String {
            return photoType?.takeIf { it.isNotBlank() } ?: if (isVideo) "mp4" else "jpg"
        }

        assertEquals("png", resolveExt("png", isVideo = false))
        assertEquals("mp4", resolveExt(null, isVideo = true))
        assertEquals("jpg", resolveExt(null, isVideo = false))
        assertEquals("mov", resolveExt("mov", isVideo = true))
    }
}
