package com.maxysulke.smartbulkclipper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

internal data class GalleryViewIntentSpec(
    val action: String,
    val mimeType: String,
    val uri: String,
    val grantReadPermission: Boolean
)

internal fun galleryViewIntentSpec(uriString: String): GalleryViewIntentSpec =
    GalleryViewIntentSpec(
        action = Intent.ACTION_VIEW,
        mimeType = "video/mp4",
        uri = uriString,
        grantReadPermission = true
    )

internal fun createGalleryViewIntent(uri: Uri): Intent =
    galleryViewIntentSpec(uri.toString()).let { spec ->
        Intent(spec.action).apply {
            setDataAndType(Uri.parse(spec.uri), spec.mimeType)
            if (spec.grantReadPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

fun openClipInGallery(context: Context, uriString: String): Boolean = try {
    context.startActivity(createGalleryViewIntent(Uri.parse(uriString)))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
