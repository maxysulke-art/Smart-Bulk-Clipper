package com.maxysulke.smartbulkclipper

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryIntentsTest {
    @Test
    fun galleryIntentSpecUsesViewVideoMimeAndReadGrant() {
        val uri = Uri.parse("content://media/external/video/media/42")
        val spec = galleryViewIntentSpec(uri)
        assertEquals(Intent.ACTION_VIEW, spec.action)
        assertEquals("video/mp4", spec.mimeType)
        assertEquals(uri.toString(), spec.uri)
        assertTrue(spec.grantReadPermission)
    }
}
