package com.maxysulke.smartbulkclipper

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BatchExporterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun createsAndVerifiesNonEmptyZip() {
        val clip = temporaryFolder.newFile("clip_1.mp4").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
        }
        val zip = File(temporaryFolder.root, "Smart_Batch_test.zip")

        BatchExporter.createZip(listOf(clip), zip)

        assertTrue(zip.isFile)
        assertTrue(zip.length() > 22L)
        ZipFile(zip).use { archive ->
            assertEquals(1, archive.size())
            assertTrue(archive.entries().nextElement().size > 0L)
        }
    }

    @Test
    fun refusesEmptyBatchZip() {
        val zip = File(temporaryFolder.root, "empty.zip")
        try {
            BatchExporter.createZip(emptyList(), zip)
            throw AssertionError("Expected empty batch to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("No rendered clips"))
        }
    } 
    @Test
    fun verifiesOnlyNonEmptyMatchingExportBytes() {
        assertEquals(128L, verifyExportedZip(128L) { 128L })
    }

    @Test
    fun rejectsMissingExport() {
        val error = runCatching { verifyExportedZip(128L) { -1L } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("missing or zero bytes"))
    }

    @Test
    fun rejectsZeroByteExport() {
        val error = runCatching { verifyExportedZip(128L) { 0L } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("zero bytes"))
    }

    @Test
    fun rejectsExportSizeMismatch() {
        val error = runCatching { verifyExportedZip(128L) { 64L } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("size mismatch"))
    }

    @Test
    fun verifiesDirectMp4ExportIsNonEmptyAndExactSize() {
        assertEquals(4096L, verifyExportedMedia(4096L, 4096L))
    }

    @Test
    fun rejectsMissingZeroByteAndMismatchedMp4Exports() {
        assertTrue(runCatching { verifyExportedMedia(100L, 0L) }.exceptionOrNull()?.message.orEmpty().contains("zero bytes"))
        assertTrue(runCatching { verifyExportedMedia(100L, -1L) }.isFailure)
        assertTrue(runCatching { verifyExportedMedia(100L, 50L) }.exceptionOrNull()?.message.orEmpty().contains("size mismatch"))
    }

    @Test
    fun capturesUnderlyingIoExceptionInExportLog() {
        val failure = java.io.IOException("simulated MediaStore read failure")
        val details = exportErrorLog(failure)
        assertTrue(details.first().contains("IOException"))
        assertTrue(details.first().contains("simulated MediaStore read failure"))
        assertTrue(details.any { it.contains("BatchExporterTest") })
    }

    @Test
    fun verificationPropagatesReadExceptions() {
        val failure = java.io.IOException("descriptor read failed")
        val actual = runCatching { verifyExportedZip(128L) { throw failure } }.exceptionOrNull()
        assertTrue(actual === failure)
    }

}
