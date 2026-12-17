package com.maxysulke.smartbulkclipper
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
private val accents=listOf(Color(0xFFE5C158),Color(0xFF38BDF8),Color(0xFF10B981),Color(0xFFF43F5E),Color(0xFFA855F7))
class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{Screen()}}
 @Composable private fun Screen(){
  var input by remember{mutableStateOf("")};var accent by remember{mutableIntStateOf(0)};var preview by remember{mutableStateOf<ParsedBatch?>(null)}
  var aspectRatio by remember{mutableStateOf(AspectRatio.ORIGINAL)};var ratioMenuExpanded by remember{mutableStateOf(false)}
  var preRoll by remember{mutableIntStateOf(0)};var postRoll by remember{mutableIntStateOf(0)}
  var playingUri by remember{mutableStateOf<String?>(null)}
  var error by remember{mutableStateOf("")};var showLog by remember{mutableStateOf(false)}
  var localVideoUri by remember{mutableStateOf<Uri?>(null)};var localVideoName by remember{mutableStateOf("")}
  val legacyStoragePermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
   if(!granted) android.widget.Toast.makeText(this@MainActivity,"Storage permission is required to save videos on Android 9 and earlier.",android.widget.Toast.LENGTH_LONG).show()
  }
  val localVideoPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
   if(uri!=null){try{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}catch(_:Exception){}
    localVideoUri=uri
    localVideoName=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->if(c.moveToFirst())c.getString(0)else null}?:uri.lastPathSegment?.substringAfterLast('/')?:"Selected video"
    error=""
   }
  }
  val status by BatchStateRepository.state.collectAsState();val tint=accents[accent]
  DisposableEffect(status.isRunning) {
   if(status.isRunning) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
   else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
   onDispose { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
  }
  MaterialTheme(colorScheme=darkColorScheme(primary=tint,background=Color(0xFF090B10),surface=Color(0xFF141824))){
   Column(Modifier.fillMaxSize().statusBarsPadding().background(Color(0xFF090B10)).verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Column{Text("SMART BULK",style=MaterialTheme.typography.headlineSmall,color=Color.White);Text("CLIPPER / CREATOR TOOLS",color=tint,style=MaterialTheme.typography.labelSmall)};Icon(Icons.Default.Movie,contentDescription=null,modifier=Modifier.size(34.dp),tint=tint)}
    Card(colors=CardDefaults.cardColors(containerColor=Color(0xB3141824)),shape=RoundedCornerShape(24.dp),modifier=Modifier.fillMaxWidth().border(1.dp,Color.White.copy(alpha=.12f),RoundedCornerShape(24.dp))){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
      Text("BATCH PASTE",color=Color.White);Text("One clip per line · timestamps · audio mode",color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
       Column { Text("EXPORT ASPECT RATIO",color=Color.White,style=MaterialTheme.typography.labelMedium);Text("Original keeps source framing",color=Color.LightGray,style=MaterialTheme.typography.labelSmall) }
       Box {
        OutlinedButton(onClick={ratioMenuExpanded=true},shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=tint)){Text(aspectRatio.label);Icon(Icons.Default.ExpandMore,null)}
        DropdownMenu(expanded=ratioMenuExpanded,onDismissRequest={ratioMenuExpanded=false}){
         AspectRatio.values().forEach { ratio -> DropdownMenuItem(text={Text(ratio.label)},onClick={aspectRatio=ratio;ratioMenuExpanded=false}) }
        }
       }
      }
      Text("TRIM BUFFER · PRE-ROLL / POST-ROLL",color=Color.White,style=MaterialTheme.typography.labelMedium)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       Column(Modifier.weight(1f)){Text("Pre-roll",color=Color.LightGray,style=MaterialTheme.typography.labelSmall);Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){(0..2).forEach{v->FilterChip(selected=preRoll==v,onClick={preRoll=v},label={Text("+${v}s")})}}}
       Column(Modifier.weight(1f)){Text("Post-roll",color=Color.LightGray,style=MaterialTheme.typography.labelSmall);Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){(0..2).forEach{v->FilterChip(selected=postRoll==v,onClick={postRoll=v},label={Text("+${v}s")})}}}
      }
      OutlinedTextField(input,{input=it},Modifier.fillMaxWidth().heightIn(min=145.dp),placeholder={Text("https://youtu.be/VIDEO_ID 00:12-00:18 MUTE\nhttps://youtube.com/shorts/VIDEO_ID 01:02-01:08 KEEP\nlocal | 00:12-00:18 | MUTE\nlocal | 01:02-01:08 | KEEP")},minLines=5,colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=tint,unfocusedBorderColor=Color.Gray))
      OutlinedButton(onClick={localVideoPicker.launch(arrayOf("video/*"))},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=tint),border=androidx.compose.foundation.BorderStroke(1.dp,tint.copy(alpha=.55f))){Icon(Icons.Default.VideoLibrary,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Pick Local Video")}
      if(localVideoName.isNotBlank())Text("Selected: $localVideoName",color=tint,style=MaterialTheme.typography.bodySmall,maxLines=1)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
       Button(onClick={val cm=getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;input=cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=8.dp),colors=ButtonDefaults.buttonColors(containerColor=tint)){Icon(Icons.Default.ContentPaste,null,modifier=Modifier.size(16.dp));Text("Paste",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
       OutlinedButton(onClick={input="";preview=null;error="";localVideoUri=null;localVideoName=""},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=8.dp)){Icon(Icons.Default.Delete,null,modifier=Modifier.size(16.dp));Text("Clear",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
       OutlinedButton(onClick={try{preview=BatchParser.parse(input,localVideoUri?.toString(),aspectRatio,preRoll,postRoll);error=""}catch(e:Exception){error=e.message.orEmpty()}},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=8.dp)){Icon(Icons.Default.Visibility,null,modifier=Modifier.size(16.dp));Text("Preview",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
      }
     }
    }
    Card(colors=CardDefaults.cardColors(containerColor=Color(0xB3141824)),shape=RoundedCornerShape(24.dp)){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
      Text("ACCENT THEME",color=Color.White)
      Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){accents.forEachIndexed{i,c->Box(Modifier.size(30.dp).background(c,RoundedCornerShape(50)).clickable{accent=i}.then(if(i==accent)Modifier.border(2.dp,Color.White,RoundedCornerShape(50))else Modifier))}}
      Text("OBSIDIAN · FROSTED GLASS · 1080 × 1920",color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
     }
    }
    preview?.let{parsed->
     Text("Preview: ${parsed.uniqueVideoIds.size} unique videos · ${parsed.clips.size} clips",color=tint)
     analyzeClipBatch(parsed.clips).messages.forEach{Text("⚠ $it",color=Color(0xFFFBBF24),style=MaterialTheme.typography.bodySmall)}
    }
    if(error.isNotBlank())Text(error,color=Color(0xFFF87171))
    Card(colors=CardDefaults.cardColors(containerColor=Color(0xB3141824)),shape=RoundedCornerShape(24.dp)){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
      Text(status.message,color=Color.White)
      LinearProgressIndicator(progress={status.progressPercent/100f},Modifier.fillMaxWidth(),color=tint)
      Text("Processed ${status.processed} / ${status.total} · rendered ${status.rendered}",color=Color.LightGray)
      status.currentClipLabel?.let { Text("Current: $it",color=tint,style=MaterialTheme.typography.bodySmall) }
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
       Button(modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=10.dp),onClick={
        if(Build.VERSION.SDK_INT<29 && ContextCompat.checkSelfPermission(this@MainActivity,Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);return@Button}
        val b=try{BatchParser.parse(input,localVideoUri?.toString(),aspectRatio,preRoll,postRoll)}catch(e:Exception){error=e.message.orEmpty();return@Button}
        BatchStateRepository.update(BatchUiState("Starting service...",0,b.clips.size,isRunning=true))
        try {
         val service=Intent(this@MainActivity,BatchProcessingService::class.java)
          .setAction(BatchProcessingService.ACTION_START)
          .putExtra(BatchProcessingService.EXTRA_INPUT,input)
          .putExtra(BatchProcessingService.EXTRA_LOCAL_URI,localVideoUri?.toString())
          .putExtra(BatchProcessingService.EXTRA_ASPECT_RATIO,aspectRatio.name)
          .putExtra(BatchProcessingService.EXTRA_PRE_ROLL,preRoll)
          .putExtra(BatchProcessingService.EXTRA_POST_ROLL,postRoll)
         ContextCompat.startForegroundService(this@MainActivity,service)
        } catch(e:Exception) {
         val trace=e.stackTraceToString().lineSequence().toList().takeLast(30)
         BatchStateRepository.update(BatchUiState(message="Failed — tap Error Log", rendered=0, total=b.clips.size, errors=trace, exportPath=null, isRunning=false))
        }
       },colors=ButtonDefaults.buttonColors(containerColor=tint),enabled=!status.isRunning&&input.isNotBlank()){Icon(Icons.Default.PlayArrow,null,modifier=Modifier.size(16.dp));Spacer(Modifier.width(3.dp));Text("Start",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
       OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=10.dp),onClick={startService(Intent(this@MainActivity,BatchProcessingService::class.java).setAction(BatchProcessingService.ACTION_SKIP))},enabled=status.isRunning&&status.currentClipLabel!=null){Icon(Icons.Default.SkipNext,null,modifier=Modifier.size(16.dp));Spacer(Modifier.width(3.dp));Text("Skip",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
       OutlinedButton(modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=10.dp),onClick={startService(Intent(this@MainActivity,BatchProcessingService::class.java).setAction(BatchProcessingService.ACTION_CANCEL))},enabled=status.isRunning){Icon(Icons.Default.Cancel,null,modifier=Modifier.size(16.dp));Spacer(Modifier.width(3.dp));Text("Cancel",maxLines=1,softWrap=false,style=MaterialTheme.typography.labelMedium)}
      }
      OutlinedButton(onClick={showLog=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.ReceiptLong,null);Text("Error Log")}
      status.warnings.forEach{Text("⚠ $it",color=Color(0xFFFBBF24),style=MaterialTheme.typography.bodySmall)}
      status.skippedSummary?.let{Text(it,color=Color(0xFFFCA5A5),style=MaterialTheme.typography.bodySmall)}
      status.exportedClips.forEachIndexed { index, uri ->
       Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Text("MP4 clip ${index+1} saved",color=tint,style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
         OutlinedButton(onClick={playingUri=previewUriOrNull(uri)},shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){Icon(Icons.Default.PlayCircle,null);Text("Preview")}
         OutlinedButton(onClick={if(!openClipInGallery(this@MainActivity,uri)) android.widget.Toast.makeText(this@MainActivity,"No gallery or video app can open this clip.",android.widget.Toast.LENGTH_LONG).show()},shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){Icon(Icons.Default.VideoLibrary,null);Text("Gallery")}
        }
       }
      }
      status.exportPath?.let{path->Text("ZIP backup: $path",color=Color.LightGray,style=MaterialTheme.typography.bodySmall);Button(onClick={val send=Intent(Intent.ACTION_SEND).apply{type="application/zip";putExtra(Intent.EXTRA_TEXT,path)};startActivity(Intent.createChooser(send,"Share ZIP"))}){Icon(Icons.Default.Share,null);Text("Share ZIP")}}
     }
    }
   }
   playingUri?.let{uri->
    AlertDialog(onDismissRequest={playingUri=null},confirmButton={TextButton(onClick={playingUri=null}){Text("Close")}},title={Text("Clip Preview")},text={
     val videoView=remember(uri){VideoView(this@MainActivity)}
     var prepared by remember(uri){mutableStateOf(false)}
     DisposableEffect(videoView){
      val observer=LifecycleEventObserver{_,event->
       when(event){Lifecycle.Event.ON_PAUSE->videoView.pause();Lifecycle.Event.ON_RESUME->{if(prepared)videoView.start()};else->Unit}
      }
      this@MainActivity.lifecycle.addObserver(observer)
      onDispose{this@MainActivity.lifecycle.removeObserver(observer);videoView.stopPlayback()}
     }
     AndroidView(factory={videoView},modifier=Modifier.fillMaxWidth().height(230.dp),update={view->
      if(view.tag!=uri){view.tag=uri;view.setVideoURI(Uri.parse(uri));view.setOnPreparedListener{player->prepared=true;player.isLooping=true;if(this@MainActivity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))view.start()}}
     })
    })
   }
   if(showLog)AlertDialog(
    onDismissRequest={showLog=false},
    confirmButton={Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     TextButton(onClick={
      val logText=(status.errors+error).joinToString("\n").ifBlank{status.message}
      (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Smart Bulk Clipper error log",logText))
     }){Text("Copy Log")}
     TextButton(onClick={showLog=false}){Text("Close")}
    }},
    title={Text("Batch Error Log")},
    text={Text((status.errors+error).joinToString("\n").ifBlank{status.message})}
   )
  }
 }
}