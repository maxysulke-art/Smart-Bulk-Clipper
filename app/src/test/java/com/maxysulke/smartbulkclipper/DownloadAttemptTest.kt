package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadAttemptTest {
    @Test
    fun formatFallbacksUseVideoAndAudioOrSingleFileSelectors() {
        val attempts = buildDownloadAttempts()
        assertEquals(4, attempts.size)
        assertTrue(attempts.take(3).all { it.format == "bestvideo*+bestaudio*/best" })
        assertEquals("best[protocol*=m3u8]/best", attempts.last().format)
        assertFalse(attempts.any { it.label.contains("web_embedded") })
        assertFalse(attempts.any { it.format == "b" || it.format == "best" })
    }

    @Test
    fun playerClientFallbacksAreDistinctAndDocumented() {
        val attempts = buildDownloadAttempts()
        assertEquals(null, attempts[0].extractorArgs)
        assertEquals("youtube:player_client=android_vr", attempts[1].extractorArgs)
        assertEquals("youtube:player_client=tv", attempts[2].extractorArgs)
        assertEquals("youtube:player_client=web_safari", attempts[3].extractorArgs)
    }

    @Test
    fun latestYtDlpUpdateRequiresPython311OrNewer() {
        assertFalse(supportsLatestYtDlpRuntime(3, 8))
        assertFalse(supportsLatestYtDlpRuntime(3, 10))
        assertTrue(supportsLatestYtDlpRuntime(3, 11))
        assertTrue(supportsLatestYtDlpRuntime(3, 13))
        assertTrue(supportsLatestYtDlpRuntime(4, 0))
    }

    @Test
    fun failureSummaryExplainsQuickJsPoTokenAndSabrRoots() {
        val summary = summarizeDownloadFailure(
            "quickjs TypeError: not a function while solving n and sig; HTTP Error 403: Forbidden; GVS PO Token missing; SABR formats; Only images are available for download"
        )
        assertTrue(summary.contains("QuickJS"))
        assertTrue(summary.contains("PO-token"))
        assertTrue(summary.contains("SABR-only"))
    }

    @Test
    fun failureSummaryStaysActionableWhenRootCauseIsUnknown() {
        assertTrue(summarizeDownloadFailure("generic yt-dlp failure").contains("Review the per-client diagnostics"))
    }
}
