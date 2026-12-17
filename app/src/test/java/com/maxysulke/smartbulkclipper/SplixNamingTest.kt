package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplixNamingTest {
    @Test fun sanitizesInvalidFilenameCharactersAndWhitespace() {
        assertEquals("Dream_Car_Final", sanitizeVideoName("  Dream: Car/Final?  "))
    }

    @Test fun emptyNameUsesSafeFallback() {
        assertEquals("Splix_Batch", sanitizeVideoName("   "))
    }

    @Test fun createsTimestampedClipNames() {
        assertEquals("Dream_Car_01_00m14s-00m28s.mp4", clipFileName("Dream Car", 1, 14, 28))
    }

    @Test fun createsStableFolderName() {
        assertEquals("Download/Splix Exports/Smartly clipped/Dream_Car/", exportFolderPath("Dream Car"))
    }

    @Test fun individualVideoExportUsesAllowedMoviesDirectoryAndSanitizedAutoFolder() {
        assertEquals("Movies/Splix Exports/Smartly clipped/Dream_Car/", videoExportRelativePath("Dream Car"))
    }

    @Test fun estimatesSizeFromTotalDurationAndAudioMode() {
        val clips = listOf(
            ClipSpec("local", "local", 0, 10, AudioMode.MUTE, 1),
            ClipSpec("local", "local", 20, 30, AudioMode.KEEP, 2)
        )
        val estimate = estimateOutputMegabytes(clips)
        assertTrue(estimate > 0.0)
        assertTrue(estimate > estimateOutputMegabytes(clips.map { it.copy(audio = AudioMode.MUTE) }))
    }

    @Test fun emptyQueueEstimatesZero() {
        assertEquals(0.0, estimateOutputMegabytes(emptyList()), 0.0)
    }
}
