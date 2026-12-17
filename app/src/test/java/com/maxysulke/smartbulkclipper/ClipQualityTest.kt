package com.maxysulke.smartbulkclipper
import org.junit.Assert.*
import org.junit.Test
class ClipQualityTest {
 private fun clip(line:Int,start:Long,end:Long,id:String="video",audio:AudioMode=AudioMode.MUTE)=ClipSpec(id,id,start,end,audio,line)
 @Test fun trimBuffersClampStartAndExtendEnd(){assertEquals(0L to 8L,applyTrimBuffer(1,6,2,2));assertEquals(9L to 22L,applyTrimBuffer(10,20,1,2))}
 @Test fun invalidOrderingAndOutOfRangeAreSkippedButValidClipsContinue(){val r=validateClipsAgainstDuration(listOf(clip(1,10,8),clip(2,5,10),clip(3,29,31)),mapOf("video" to 30000L));assertEquals(listOf(2),r.accepted.map{it.lineNumber});assertEquals(listOf(1,3),r.skipped.map{it.lineNumber})}
 @Test fun endPastDurationIsSkipped(){val r=validateClipsAgainstDuration(listOf(clip(4,10,12)),mapOf("video" to 11500L));assertTrue(r.accepted.isEmpty());assertTrue(r.skipped.single().reason.contains("exceeds"))}
 @Test fun duplicateAndOverlapWarningsAreReported(){val r=analyzeClipBatch(listOf(clip(1,0,10),clip(2,0,10),clip(3,8,14)));assertEquals(listOf(1,2),r.duplicateLines);assertEquals(listOf(1 to 2,1 to 3,2 to 3),r.overlappingPairs);assertTrue(r.messages.any{it.contains("Duplicate")});assertTrue(r.messages.any{it.contains("Overlapping")})}
 @Test fun previewUriRejectsBlankAndPreservesContentUri(){assertNull(previewUriOrNull("  "));assertEquals("content://media/external/video/media/42",previewUriOrNull(" content://media/external/video/media/42 "))}
}
