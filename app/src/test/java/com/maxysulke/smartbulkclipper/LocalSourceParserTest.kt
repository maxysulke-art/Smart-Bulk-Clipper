package com.maxysulke.smartbulkclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSourceParserTest {
    @Test
    fun parsesMultipleLocalLinesAndKeepsAudioModes() {
        val parsed = BatchParser.parse(
            "local | 00:12-00:18 | MUTE\\nlocal | 01:02-01:08 | KEEP",
            "content://media/external/video/media/42"
        )
        assertEquals(2, parsed.clips.size)
        assertEquals(listOf("local"), parsed.uniqueVideoIds)
        assertEquals(12L, parsed.clips[0].startSeconds)
        assertEquals(18L, parsed.clips[0].endSeconds)
        assertEquals(AudioMode.MUTE, parsed.clips[0].audio)
        assertEquals(AudioMode.KEEP, parsed.clips[1].audio)
        assertEquals("content://media/external/video/media/42", parsed.localVideoUri)
    }

    @Test
    fun acceptsLocalLinesWithoutPipeAfterKeyword() {
        val parsed = BatchParser.parse("local 00:05-00:09 KEEP", "file:///storage/emulated/0/Movies/source.mp4")
        assertEquals(AudioMode.KEEP, parsed.clips.single().audio)
    }

    @Test
    fun rejectsLocalLinesWhenNoPickerSelectionExists() {
        val error = runCatching { BatchParser.parse("local | 00:01-00:03 | MUTE") }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("pick a local video"))
    }

    @Test
    fun localAndYoutubeSourcesCanShareOneBatch() {
        val parsed = BatchParser.parse(
            "local | 00:01-00:03 | MUTE\\nhttps://youtu.be/abcdefghijk 00:04-00:08 KEEP",
            "content://media/external/video/media/42"
        )
        assertEquals(listOf("local", "abcdefghijk"), parsed.uniqueVideoIds)
        assertFalse(parsed.clips[1].sourceUrl.contains("content://"))
        assertEquals(AudioMode.KEEP, parsed.clips[1].audio)
    }
}
