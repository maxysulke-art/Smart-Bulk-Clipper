package com.maxysulke.smartbulkclipper
import java.net.URI
enum class AudioMode { MUTE, KEEP }
data class ClipSpec(val videoId:String,val sourceUrl:String,val startSeconds:Long,val endSeconds:Long,val audio:AudioMode,val lineNumber:Int)
data class ParsedBatch(val clips:List<ClipSpec>,val uniqueVideoIds:List<String>,val localVideoUri:String?=null)
object BatchParser {
 const val LOCAL_SOURCE_KEY = "local"
 private val range=Regex("""(\d{1,2}:\d{2}(?::\d{2})?)[-–](\d{1,2}:\d{2}(?::\d{2})?)""")
 private val validId=Regex("^[A-Za-z0-9_-]{11}$")
 fun parse(input:String, localVideoUri:String?=null):ParsedBatch {
  val clips=input.lineSequence().mapIndexedNotNull { ix, raw ->
   val line=raw.trim(); if(line.isEmpty()||line.startsWith("#")) return@mapIndexedNotNull null
   val r=range.find(line) ?: error("Line ${ix+1}: timestamp range missing")
   val prefix=line.substring(0,r.range.first).trim().trimEnd('|').trim()
   val isLocal=prefix.equals(LOCAL_SOURCE_KEY,ignoreCase=true)
   val id:String
   val sourceUrl:String
   if(isLocal) {
    require(!localVideoUri.isNullOrBlank()) { "Line ${ix+1}: pick a local video before using 'local' lines" }
    id=LOCAL_SOURCE_KEY
    sourceUrl=localVideoUri
   } else {
    val url=Regex("""https?://\S+""",RegexOption.IGNORE_CASE).find(prefix)?.value
      ?: error("Line ${ix+1}: URL missing (or use 'local | Start-End | MUTE/KEEP')")
    id=extractVideoId(url) ?: error("Line ${ix+1}: invalid YouTube URL/video ID")
    sourceUrl="https://www.youtube.com/watch?v=$id"
   }
   val start=parseTime(r.groupValues[1]); val end=parseTime(r.groupValues[2])
   require(end>start) { "Line ${ix+1}: end must be after start" }
   val flag=line.substring(r.range.last+1).trim().trimStart('|').trim().uppercase().split(Regex("\\s+")).lastOrNull()
   val audio=when(flag) { "KEEP"->AudioMode.KEEP; "MUTE","",null->AudioMode.MUTE; else->error("Line ${ix+1}: audio flag must be MUTE or KEEP") }
   ClipSpec(id,sourceUrl,start,end,audio,ix+1)
  }.toList()
  require(clips.isNotEmpty()) { "No valid clips" }
  return ParsedBatch(clips,clips.map{it.videoId}.distinct(),localVideoUri)
 }
 fun extractVideoId(raw:String):String?=try {
  val u=URI(raw.trim()); val host=(u.host?:return null).lowercase().removePrefix("www.")
  val p=u.path.trim('/')
  val id=when { host=="youtu.be"->p.substringBefore('/'); host.endsWith("youtube.com")&&p=="watch"->u.rawQuery.orEmpty().split("&").firstOrNull{it.startsWith("v=")}?.substringAfter("="); host.endsWith("youtube.com")&&p.startsWith("shorts/")->p.removePrefix("shorts/").substringBefore('/'); else->null }
  id?.takeIf{validId.matches(it)}
 } catch(_:Exception){null}
 fun parseTime(v:String):Long { val p=v.split(":").map{it.toLongOrNull()?:error("Bad timestamp: $v")}; require(p.all{it>=0}); require(p.size==2||p.size==3){"Use MM:SS or HH:MM:SS"}; require(p.last()<60){"Seconds must be below 60"}; if(p.size==3)require(p[1]<60){"Minutes must be below 60"}; return if(p.size==2)p[0]*60+p[1] else p[0]*3600+p[1]*60+p[2] }
}