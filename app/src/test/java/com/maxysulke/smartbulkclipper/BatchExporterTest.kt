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
}
