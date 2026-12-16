package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadAttemptTest {
    @Test
    fun formatFallbacksAvoidDeprecatedBestSelector() {
        val attempts = buildDownloadAttempts()
        assertEquals(4, attempts.size)
        assertTrue(attempts.all { !it.format.contains("best", ignoreCase = true) })
        assertEquals("bv*+ba/b", attempts.first().format)
        assertEquals("b", attempts.last().format)
    }

    @Test
    fun clientFallbacksAreLimitedToNoTokenClients() {
        val attempts = buildDownloadAttempts()
        assertEquals("youtube:player_client=android_vr", attempts[1].extractorArgs)
        assertEquals("youtube:player_client=web_embedded", attempts[2].extractorArgs)
        assertEquals(null, attempts[0].extractorArgs)
    }

    @Test
    fun latestYtDlpUpdateRequiresPython311OrNewer() {
        assertFalse(supportsLatestYtDlpRuntime(3, 8))
        assertFalse(supportsLatestYtDlpRuntime(3, 10))
        assertTrue(supportsLatestYtDlpRuntime(3, 11))
        assertTrue(supportsLatestYtDlpRuntime(3, 13))
        assertTrue(supportsLatestYtDlpRuntime(4, 0))
    }
}
