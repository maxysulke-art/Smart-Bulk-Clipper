package com.maxysulke.smartbulkclipper

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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
        }
        require(zip.length() > 22L) { "ZIP is empty or invalid" }
        ZipFile(zip).use { archive ->
            require(archive.size() == files.size) { "ZIP entry count mismatch" }
            require(archive.entries().asSequence().all { it.size > 0L }) { "ZIP contains an empty entry" }
        }
    }

    fun publish(context: Context, zip: File, name: String): String {
        require(zip.isFile && zip.length() > 22L) { "ZIP missing or empty" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KLYRO_Exports/Smartly clipped/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert failed")
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                zip.inputStream().use { input -> input.copyTo(output) }
            } ?: error("MediaStore output stream unavailable")

            // AssetFileDescriptor.length may be -1 for providers that cannot report a size.
            // Count bytes by reading the saved item instead of treating -1 as a write failure.
            val savedBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                }
                total
            } ?: error("MediaStore verification stream unavailable")
            require(savedBytes == zip.length() && savedBytes > 0L) {
                "Saved ZIP byte mismatch: expected ${zip.length()}, got $savedBytes"
            }

            if (Build.VERSION.SDK_INT >= 29) {
                val publishValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                require(context.contentResolver.update(uri, publishValues, null, null) == 1) {
                    "MediaStore could not finalize the exported ZIP"
                }
            }
            return "Download/KLYRO_Exports/Smartly clipped/$name"
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw e
        }
    }
}