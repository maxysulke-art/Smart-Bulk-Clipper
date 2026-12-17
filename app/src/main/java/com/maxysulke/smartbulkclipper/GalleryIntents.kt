package com.maxysulke.smartbulkclipper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

internal fun createGalleryViewIntent(uri: Uri): Intent =
    Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

fun openClipInGallery(context: Context, uriString: String): Boolean = try {
    context.startActivity(createGalleryViewIntent(Uri.parse(uriString)))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
