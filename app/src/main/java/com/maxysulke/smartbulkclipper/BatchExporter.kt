package com.maxysulke.smartbulkclipper

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Verifies the bytes visible through the published MediaStore item.
 * The reader is invoked only after the item has been finalized (IS_PENDING=0).
 */
internal fun verifyExportedZip(expectedBytes: Long, readActualBytes: () -> Long): Long {
    require(expectedBytes > 0L) { "Source ZIP is missing or empty (expected=$expectedBytes)" }
    val actualBytes = readActualBytes()
    require(actualBytes > 0L) { "Exported ZIP is missing or zero bytes (actual=$actualBytes)" }
    require(actualBytes == expectedBytes) {
        "Exported ZIP size mismatch: expected $expectedBytes bytes, found $actualBytes bytes"
    }
    return actualBytes
}

internal fun verifyExportedMedia(expectedBytes: Long, actualBytes: Long): Long {
    require(expectedBytes > 0L) { "Rendered MP4 is missing or empty (expected=$expectedBytes)" }
    require(actualBytes > 0L) { "Exported MP4 is missing or zero bytes (actual=$actualBytes)" }
    require(actualBytes == expectedBytes) { "Exported MP4 size mismatch: expected $expectedBytes bytes, found $actualBytes bytes" }
    return actualBytes
}

internal fun exportErrorLog(error: Throwable): List<String> =
    listOf("Media export failed: ${error::class.java.simpleName}: ${error.message.orEmpty()}") +
        error.stackTraceToString().lineSequence().toList()

object BatchExporter {
    fun createZip(files: List<File>, zip: File) {
        require(files.isNotEmpty()) { "No rendered clips; refusing empty ZIP" }
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            files.forEach { file ->
                require(file.isFile && file.length() > 0L) { "Invalid clip: ${file.name}" }
                out.putNextEntry(ZipEntry(file.name))
                file.inputStream().buffered().use { it.copyTo(out) }
                out.closeEntry()
            }
            out.finish()
            out.flush()
        }
        require(zip.isFile && zip.length() > 22L) { "ZIP is empty or invalid after close" }
        ZipFile(zip).use { archive ->
            require(archive.size() == files.size) { "ZIP entry count mismatch" }
            require(archive.entries().asSequence().all { it.size > 0L }) { "ZIP contains an empty entry" }
        }
    }

    fun publish(context: Context, zip: File, name: String, folderName: String = "Splix_Batch", log: (String) -> Unit = {}): String {
        require(zip.isFile && zip.length() > 22L) { "ZIP missing or empty before MediaStore publish" }
        val expectedBytes = zip.length()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Splix Exports/Smartly clipped/${sanitizeVideoName(folderName)}/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null URI for $name")
        log("MediaStore inserted pending ZIP: $uri")
        try {
            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: error("MediaStore output stream unavailable for $uri")
            output.use { stream ->
                zip.inputStream().use { input -> input.copyTo(stream) }
                stream.flush()
            }
            log("ZIP bytes copied and ContentResolver output stream closed; expected=$expectedBytes.")

            // Publish first. A pending row is not a user-visible completed export and
            // must never be reported as verified.
            if (Build.VERSION.SDK_INT >= 29) {
                val publishValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                val updated = context.contentResolver.update(uri, publishValues, null, null)
                require(updated == 1) {
                    "MediaStore failed to clear IS_PENDING for $uri (updated rows=$updated)"
                }
            }
            log("MediaStore item finalized (IS_PENDING=0); beginning post-write verification.")

            val querySize = queryPublishedSize(context, uri)
            val actualBytes = verifyExportedZip(expectedBytes) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) total += count
                    }
                    total
                } ?: error("MediaStore verification stream unavailable for $uri")
            }
            if (querySize != null && querySize >= 0L) {
                require(querySize > 0L && querySize == actualBytes) {
                    "MediaStore _size verification failed for $uri: expected $actualBytes bytes, query returned $querySize"
                }
            }
            log("Export verified: $actualBytes bytes; MediaStore _size=${querySize ?: "unavailable"}.")
            return "Download/Splix Exports/Smartly clipped/${sanitizeVideoName(folderName)}/$name"
        } catch (e: Exception) {
            log("Export verification/publish exception for $uri: $e")
            log(e.stackTraceToString())
            try {
                val deleted = context.contentResolver.delete(uri, null, null)
                log("Removed failed MediaStore export row $uri (deleted=$deleted).")
            } catch (deleteError: Exception) {
                log("Failed to remove incomplete MediaStore row $uri: $deleteError")
                log(deleteError.stackTraceToString())
            }
            throw e
        }
    }

    fun publishClip(context: Context, clip: File, name: String, folderName: String = "Splix_Batch", log: (String) -> Unit = {}): String {
        require(clip.isFile && clip.length() > 0L) { "Rendered MP4 missing or empty before export: ${clip.absolutePath}" }
        val expectedBytes = clip.length()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Splix Exports/Smartly clipped/${sanitizeVideoName(folderName)}/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null URI for MP4 $name")
        log("MediaStore inserted pending MP4: $uri")
        try {
            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: error("MediaStore MP4 output stream unavailable for $uri")
            output.use { stream ->
                clip.inputStream().use { input -> input.copyTo(stream) }
                stream.flush()
            }
            if (Build.VERSION.SDK_INT >= 29) {
                val updated = context.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                require(updated == 1) { "MediaStore failed to publish MP4 $uri (updated rows=$updated)" }
            }
            val cursor = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)
                ?: error("MediaStore query returned null cursor for MP4 $uri")
            val querySize = cursor.use {
                require(it.moveToFirst()) { "MediaStore query found no published MP4 row for $uri" }
                val index = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
                if (index >= 0 && !it.isNull(index)) it.getLong(index) else null
            }
            val actualBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) total += count
                }
                total
            } ?: error("MediaStore verification stream unavailable for MP4 $uri")
            verifyExportedMedia(expectedBytes, actualBytes)
            if (querySize != null) require(querySize > 0L && querySize == actualBytes) {
                "MediaStore MP4 _size mismatch for $uri: stream=$actualBytes, row=$querySize"
            }
            log("MP4 export verified: $actualBytes bytes at $uri")
            return uri.toString()
        } catch (e: Exception) {
            log("MP4 export failed for $uri: $e")
            log(e.stackTraceToString())
            try { context.contentResolver.delete(uri, null, null) }
            catch (cleanup: Exception) { log("Failed to remove incomplete MP4 row $uri: $cleanup") }
            throw e
        }
    }

    private fun queryPublishedSize(context: Context, uri: android.net.Uri): Long? {
        val cursor = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)
            ?: error("MediaStore query returned null cursor for $uri")
        cursor.use {
            require(it.moveToFirst()) { "MediaStore query found no published ZIP row for $uri" }
            val index = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
            return if (index >= 0 && !it.isNull(index)) it.getLong(index) else null
        }
    }
}