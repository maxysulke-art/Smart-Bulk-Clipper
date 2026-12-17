package com.maxysulke.smartbulkclipper
import org.junit.Assert.*
import org.junit.Test
class BatchParserTest {
 private val id="dQw4w9WgXcQ"
 @Test fun handlesWatchShortsQueryAndDedup() { val p=BatchParser.parse("https://youtube.com/watch?v=$id&si=abc 00:10-00:15 KEEP\nhttps://youtu.be/$id?si=x 01:00-01:05"); assertEquals(2,p.clips.size); assertEquals(1,p.uniqueVideoIds.size); assertEquals(AudioMode.MUTE,p.clips[1].audio) }
 @Test fun parsesHours() { assertEquals(3723L,BatchParser.parseTime("01:02:03")) }
 @Test fun acceptsInvalidOrderingForPipelineToSkip() { val p=BatchParser.parse("https://youtu.be/$id 00:20-00:10"); assertEquals(20L,p.clips.single().startSeconds); assertEquals(10L,p.clips.single().endSeconds) }
 @Test fun rejectsInvalidAudio() { assertTrue(runCatching{BatchParser.parse("https://youtu.be/$id 00:10-00:20 MAYBE")}.isFailure) }
 @Test fun preRollClampsAtZeroAndPostRollAddsBuffer() { val p=BatchParser.parse("https://youtu.be/$id 00:01-00:05",preRollSeconds=2,postRollSeconds=1); assertEquals(0L,p.clips.single().startSeconds); assertEquals(6L,p.clips.single().endSeconds) }
 @Test fun trimBufferDoesNotRepairInvalidOrdering() { assertEquals(10L to 9L,applyTrimBuffer(10,9,2,2)) }
}
