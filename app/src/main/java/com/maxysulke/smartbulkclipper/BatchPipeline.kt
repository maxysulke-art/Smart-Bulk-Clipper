package com.maxysulke.smartbulkclipper
import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
data class BatchStatus(val message:String="Ready",val rendered:Int=0,val total:Int=0,val errors:List<String> = emptyList(),val exportPath:String?=null)
class BatchPipeline(private val context:Context){
 private val state=MutableStateFlow(BatchStatus());val status=state.asStateFlow()
 @Volatile private var cancelled=false
 fun cancel(){cancelled=true}
 suspend fun run(batch:ParsedBatch)=withContext(Dispatchers.IO){
  cancelled=false
  val root=File(context.cacheDir,"batches/${UUID.randomUUID()}").apply{mkdirs()}
  val sources=File(root,"sources").apply{mkdirs()};val renders=File(root,"renders").apply{mkdirs()}
  val log=mutableListOf<String>();val rendered=mutableListOf<File>()
  state.value=BatchStatus("Starting",0,batch.clips.size)
  try{
   val sourceMap=mutableMapOf<String,File>()
   batch.uniqueVideoIds.forEachIndexed{index,id->
    check(!cancelled){"Batch cancelled"}
    val source=File(sources,"$id.mp4")
    val args=listOf("--no-playlist","--concurrent-fragments","4","-f","bv*[height<=1080][vcodec^=avc1]+ba[ext=m4a]/b[height<=1080][ext=mp4]/best","--merge-output-format","mp4","-o",source.absolutePath,"https://www.youtube.com/watch?v=$id")
    withTimeout(20*60*1000L){downloadViaMaintainedLibrary(args,log)}
    require(source.exists()&&source.length()>0){"Downloader did not create source for $id"}
    sourceMap[id]=source;state.value=BatchStatus("Fetched ${index+1}/${batch.uniqueVideoIds.size}",0,batch.clips.size,log.takeLast(30))
   }
   batch.clips.forEachIndexed{index,clip->
    check(!cancelled){"Batch cancelled"}
    val out=File(renders,"clip_${index+1}.mp4")
    val audio=if(clip.audio==AudioMode.MUTE)"-an" else "-c:a aac -b:a 192k"
    val command="-y -ss ${clip.startSeconds} -i '${sourceMap.getValue(clip.videoId).absolutePath}' -t ${clip.endSeconds-clip.startSeconds} -vf scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920 -c:v libx264 -preset veryfast -crf 20 $audio -movflags +faststart '${out.absolutePath}'"
    withTimeout(10*60*1000L){
     val session=withContext(Dispatchers.IO){FFmpegKit.execute(command)}
     val output=session.allLogsAsString
     log.addAll(output.lines().takeLast(30))
     check(ReturnCode.isSuccess(session.returnCode)){"FFmpeg failed: ${session.returnCode} $output"}
    }
    require(out.exists()&&out.length()>0){"Render produced no file for input line ${clip.lineNumber}"}
    rendered+=out;state.value=BatchStatus("Rendered ${rendered.size} / ${batch.clips.size}",rendered.size,batch.clips.size,log.takeLast(30))
   }
   require(rendered.isNotEmpty()){"No clips rendered"}
   val stamp=SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(Date());val zip=File(root,"Smart_Batch_$stamp.zip")
   BatchExporter.createZip(rendered,zip);val path=BatchExporter.publish(context,zip,zip.name)
   state.value=BatchStatus("Export verified",rendered.size,batch.clips.size,log.takeLast(30),path)
  }catch(e:Exception){
   val detail="${e::class.java.name}: ${e.message}\n${Log.getStackTraceString(e)}"
   log+=detail;state.value=BatchStatus("Batch failed: ${e.message}",rendered.size,batch.clips.size,log.takeLast(30));throw e
  }finally{root.deleteRecursively()}
 }
 private suspend fun downloadViaMaintainedLibrary(args:List<String>,log:MutableList<String>)=withContext(Dispatchers.IO){
  // Invoke the maintained fork's compatible YoutubeDL Java facade reflectively so
  // the host app remains source-compatible across the fork's minor API revisions.
  val type=Class.forName("com.yausername.youtubedl_android.YoutubeDL")
  val requestType=Class.forName("com.yausername.youtubedl_android.YoutubeDLRequest")
  val init=type.methods.firstOrNull{it.name=="init"&&it.parameterCount==1}
  init?.invoke(null,context)
  val request=requestType.getConstructor(String::class.java).newInstance(args.last())
  val add=requestType.methods.firstOrNull{it.name=="addOption"&&it.parameterCount==2}?:error("YoutubeDLRequest.addOption API unavailable")
  args.dropLast(1).chunked(2).forEach{if(it.size==2)add.invoke(request,it[0],it[1])}
  val instance=type.getMethod("getInstance").invoke(null)
  val execute=type.methods.firstOrNull{it.name=="execute"&&it.parameterCount==1}?:error("YoutubeDL.execute(request) API unavailable")
  try{execute.invoke(instance,request)}catch(e:java.lang.reflect.InvocationTargetException){throw e.targetException}
  log+="yt-dlp download finished"
 }
}