package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderCommandTest {
    @Test
    fun openH264MuteCommandUsesSupportedPortraitOptions() {
        val command = buildRenderCommand("/tmp/source.mp4", "/tmp/output.mp4", 12L, 8L, AudioMode.MUTE, "libopenh264")
        assertTrue(command.contains("-ss 12 -i '/tmp/source.mp4' -t 8"))
        assertTrue(command.contains("-vf scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920"))
        assertTrue(command.contains("-c:v libopenh264 -b:v 4M"))
        assertTrue(command.contains("-an"))
        assertTrue(command.contains("-pix_fmt yuv420p"))
        assertTrue(command.contains("-movflags +faststart"))
        assertFalse(command.contains("-preset"))
        assertFalse(command.contains("-c:a"))
    }

    @Test
    fun keepAudioCommandPreservesAudioAsAac() {
        val command = buildRenderCommand("/tmp/source.mp4", "/tmp/output.mp4", 0L, 15L, AudioMode.KEEP, "libopenh264")
        assertTrue(command.contains("-c:a aac -b:a 192k"))
        assertFalse(command.contains("-an"))
        assertFalse(command.contains("-preset"))
    }

    @Test
    fun fallbackEncodersHaveNoX264PresetDependency() {
        val mediacodec = buildRenderCommand("in.mp4", "out.mp4", 0L, 5L, AudioMode.MUTE, "h264_mediacodec")
        val mpeg4 = buildRenderCommand("in.mp4", "out.mp4", 0L, 5L, AudioMode.KEEP, "mpeg4")
        assertTrue(mediacodec.contains("-c:v h264_mediacodec"))
        assertTrue(mpeg4.contains("-c:v mpeg4 -q:v 5"))
        assertFalse(mediacodec.contains("-preset"))
        assertFalse(mpeg4.contains("-preset"))
    }
}
