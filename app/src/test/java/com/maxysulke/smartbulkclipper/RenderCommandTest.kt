package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderCommandTest {
    @Test
    fun originalKeepsSourceFramingWithoutVideoFilter() {
        val command = buildRenderCommand("/tmp/source.mp4", "/tmp/output.mp4", 12L, 8L, AudioMode.MUTE, "libopenh264")
        assertTrue(command.contains("-ss 12 -i '/tmp/source.mp4' -t 8"))
        assertFalse(command.contains("-vf"))
        assertTrue(command.contains("-an"))
    }

    @Test
    fun targetRatiosUseFitAndPadWithoutCroppingOrTrimmingDuration() {
        val cases = listOf(
            AspectRatio.PORTRAIT_9_16 to "scale=1080:1920:force_original_aspect_ratio=decrease,pad=1080:1920",
            AspectRatio.LANDSCAPE_16_9 to "scale=1920:1080:force_original_aspect_ratio=decrease,pad=1920:1080",
            AspectRatio.SQUARE_1_1 to "scale=1080:1080:force_original_aspect_ratio=decrease,pad=1080:1080"
        )
        cases.forEach { (ratio, filter) ->
            val command = buildRenderCommand("in.mp4", "out.mp4", 4L, 17L, AudioMode.KEEP, "libopenh264", ratio)
            assertTrue(command.contains(filter))
            assertTrue(command.contains("-t 17"))
            assertTrue(command.contains("-c:a aac -b:a 192k"))
            assertFalse(command.contains("crop="))
        }
    }

    @Test
    fun originalMuteAndKeepRespectAudioSelection() {
        val mute = buildRenderCommand("in.mp4", "out.mp4", 0L, 15L, AudioMode.MUTE, "libopenh264")
        val keep = buildRenderCommand("in.mp4", "out.mp4", 0L, 15L, AudioMode.KEEP, "libopenh264")
        assertTrue(mute.contains("-an"))
        assertTrue(keep.contains("-c:a aac -b:a 192k"))
    }
}
