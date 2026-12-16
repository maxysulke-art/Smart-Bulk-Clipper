package com.maxysulke.smartbulkclipper
import java.net.URI
enum class AudioMode { MUTE, KEEP }
data class ClipSpec(val videoId:String,val sourceUrl:String,val startSeconds:Long,val endSeconds:Long,val audio:AudioMode,val lineNumber:Int)
data class ParsedBatch(val clips:List<ClipSpec>,val uniqueVideoIds:List<String>)
object BatchParser {
 private val range=Regex("""(\d{1,2}:\d{2}(?::\d{2})?)[-–](\d{1,2}:\d{2}(?::\d{2})?)""")
 private val validId=Regex("^[A-Za-z0-9_-]{11}$")
 fun parse(input:String):ParsedBatch {
  val clips=input.lineSequence().mapIndexedNotNull { ix, raw ->
   val line=raw.trim(); if(line.isEmpty()||line.startsWith("#")) return@mapIndexedNotNull null
   val url=Regex("""https?://\S+""",RegexOption.IGNORE_CASE).find(line)?.value ?: error("Line ${ix+1}: URL missing")
   val id=extractVideoId(url) ?: error("Line ${ix+1}: invalid YouTube URL/video ID")
   val r=range.find(line) ?: error("Line ${ix+1}: timestamp range missing")
   val start=parseTime(r.groupValues[1]); val end=parseTime(r.groupValues[2])
   require(end>start) { "Line ${ix+1}: end must be after start" }
   val flag=line.substring(r.range.last+1).trim().uppercase().split(Regex("\\s+")).lastOrNull()
   val audio=when(flag) { "KEEP"->AudioMode.KEEP; "MUTE","",null->AudioMode.MUTE; else->error("Line ${ix+1}: audio flag must be MUTE or KEEP") }
   ClipSpec(id,"https://www.youtube.com/watch?v=$id",start,end,audio,ix+1)
  }.toList()
  require(clips.isNotEmpty()) { "No valid clips" }
  return ParsedBatch(clips,clips.map{it.videoId}.distinct())
 }
 fun extractVideoId(raw:String):String?=try {
  val u=URI(raw.trim()); val host=(u.host?:return null).lowercase().removePrefix("www.")
  val p=u.path.trim('/')
  val id=when { host=="youtu.be"->p.substringBefore('/'); host.endsWith("youtube.com")&&p=="watch"->u.rawQuery.orEmpty().split("&").firstOrNull{it.startsWith("v=")}?.substringAfter("="); host.endsWith("youtube.com")&&p.startsWith("shorts/")->p.removePrefix("shorts/").substringBefore('/'); else->null }
  id?.takeIf{validId.matches(it)}
 } catch(_:Exception){null}
 fun parseTime(v:String):Long { val p=v.split(":").map{it.toLongOrNull()?:error("Bad timestamp: $v")}; require(p.all{it>=0}); require(p.size==2||p.size==3){"Use MM:SS or HH:MM:SS"}; require(p.last()<60){"Seconds must be below 60"}; if(p.size==3)require(p[1]<60){"Minutes must be below 60"}; return if(p.size==2)p[0]*60+p[1] else p[0]*3600+p[1]*60+p[2] }
}