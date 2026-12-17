package com.maxysulke.smartbulkclipper

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryIntentsTest {
    @Test
    fun galleryIntentSpecUsesViewVideoMimeAndReadGrant() {
        val uri = "content://media/external/video/media/42"
        val spec = galleryViewIntentSpec(uri)
        assertEquals(Intent.ACTION_VIEW, spec.action)
        assertEquals("video/mp4", spec.mimeType)
        assertEquals(uri, spec.uri)
        assertTrue(spec.grantReadPermission)
    }
}
