package com.maxysulke.smartbulkclipper
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class BatchProcessingService : Service() {
 private val serviceJob=SupervisorJob()
 private val serviceScope=CoroutineScope(serviceJob+Dispatchers.IO)
 private var batchJob:Job?=null
 private var notificationJob:Job?=null
 private lateinit var pipeline:BatchPipeline
 private var wakeLock:PowerManager.WakeLock?=null
 private var lastNotificationAt=0L
 private var lastNotificationPercent=-1
 private var lastNotificationMessage=""

 override fun onCreate() {
  super.onCreate()
  pipeline=BatchPipeline(applicationContext)
  getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL_ID,"Batch processing",NotificationManager.IMPORTANCE_LOW))
  notificationJob=serviceScope.launch {
   BatchStateRepository.state.collect { state ->
    if(state.isRunning) {
     val now=SystemClock.elapsedRealtime()
     if(BatchNotificationThrottle.shouldPost(now,lastNotificationAt,lastNotificationPercent,lastNotificationMessage,state.progressPercent,state.message)) {
      getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,buildNotification(state))
      lastNotificationAt=now
      lastNotificationPercent=state.progressPercent
      lastNotificationMessage=state.message
     }
    }
   }
  }
 }

 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  when(intent?.action) {
   ACTION_CANCEL -> {
    val current=BatchStateRepository.state.value
    BatchStateRepository.update(current.copy(message="Cancelling batch…",isRunning=true))
    pipeline.cancel()
    batchJob?.cancel(CancellationException("Cancelled by user"))
    if(batchJob?.isActive!=true) finishService(startId)
    return START_NOT_STICKY
   }
   ACTION_SKIP -> {
    val current=BatchStateRepository.state.value
    if(pipeline.skipCurrentClip()) BatchStateRepository.update(current.copy(message="Skipping current clip…"))
    else BatchStateRepository.update(current.copy(message=if(current.isRunning) "Skip is available while a clip is rendering." else current.message,errors=(current.errors+"Skip requested when no render was active.").takeLast(120)))
    return START_NOT_STICKY
   }
   ACTION_START,null -> {
    if(batchJob?.isActive==true) return START_NOT_STICKY
    startForeground(NOTIFICATION_ID,buildNotification(BatchUiState(message="Starting batch",isRunning=true)))
    acquireWakeLock()
    val input=intent?.getStringExtra(EXTRA_INPUT).orEmpty()
    BatchStateRepository.update(BatchUiState("Starting batch…",0,0,isRunning=true))
    batchJob=serviceScope.launch {
     try {
      val localUri=intent?.getStringExtra(EXTRA_LOCAL_URI)
      val parsed=BatchParser.parse(input,localUri,AspectRatio.fromWire(intent?.getStringExtra(EXTRA_ASPECT_RATIO)),intent?.getIntExtra(EXTRA_PRE_ROLL,0)?:0,intent?.getIntExtra(EXTRA_POST_ROLL,0)?:0).copy(sourceName=sanitizeVideoName(intent?.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()),exportMode=ExportMode.fromWire(intent?.getStringExtra(EXTRA_EXPORT_MODE)),deleteOriginal=intent?.getBooleanExtra(EXTRA_DELETE_ORIGINAL,false)?:false)
      BatchStateRepository.update(BatchUiState("Preparing "+parsed.clips.size+" clips…",0,parsed.clips.size,isRunning=true))
      pipeline.run(parsed)
     } catch(e:CancellationException) {
      val current=BatchStateRepository.state.value
      BatchStateRepository.update(current.copy(message="Batch cancelled — completed clips preserved",errors=(current.errors+"Batch cancelled by user. Previously exported MP4 clips remain available.").takeLast(120),isRunning=false))
     } catch(e:Exception) {
      val current=BatchStateRepository.state.value
      val details=generateSequence(e as Throwable?){it.cause}.map{"${it::class.java.simpleName}: ${it.message.orEmpty()}"}.toList()
      val trace=e.stackTraceToString().lineSequence().toList().takeLast(80)
      BatchStateRepository.update(current.copy(message=if(current.exportedClips.isNotEmpty()) "Partial success — ${current.exportedClips.size} clip(s) saved; tap Error Log" else "Failed — tap Error Log",errors=(current.errors+details+trace).takeLast(120),isRunning=false))
     } finally { finishService(startId) }
    }
    return START_REDELIVER_INTENT
   }
   else -> return START_NOT_STICKY
  }
 }

 private fun buildNotification(state:BatchUiState):android.app.Notification {
  val total=state.total.coerceAtLeast(0)
  val completed=state.processed.coerceIn(0,total)
  val percent=state.progressPercent
  val progress=if(total==0) state.message else "${completed}/${total} clips · ${percent}%"
  val detail=state.currentClipLabel?.takeIf{it.isNotBlank()}?.let{"$progress · $it · ${state.message}"}?:"$progress · ${state.message}"
  val flags=PendingIntent.FLAG_UPDATE_CURRENT or if(Build.VERSION.SDK_INT>=23) PendingIntent.FLAG_IMMUTABLE else 0
  return NotificationCompat.Builder(this,CHANNEL_ID)
   .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Splix")
   .setContentText(detail.take(180)).setStyle(NotificationCompat.BigTextStyle().bigText(detail))
   .setProgress(100,percent,total==0)
   .setCategory(NotificationCompat.CATEGORY_PROGRESS)
   .setOngoing(true)
   .setOnlyAlertOnce(true)
   .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
   .addAction(android.R.drawable.ic_media_pause,"Skip clip",PendingIntent.getService(this,14,Intent(this,BatchProcessingService::class.java).setAction(ACTION_SKIP),flags))
   .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Cancel",PendingIntent.getService(this,13,Intent(this,BatchProcessingService::class.java).setAction(ACTION_CANCEL),flags)).build()
 }

 private fun acquireWakeLock() {
  if(wakeLock?.isHeld!=true) wakeLock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"$packageName:SmartBulkBatch").apply{setReferenceCounted(false);acquire()}
 }
 private fun releaseWakeLock(){wakeLock?.let{if(it.isHeld)it.release()};wakeLock=null}
 private fun finishService(startId:Int){releaseWakeLock();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId)}
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onDestroy(){pipeline.cancel();batchJob?.cancel();notificationJob?.cancel();releaseWakeLock();serviceScope.cancel();super.onDestroy()}
 companion object {
  const val ACTION_START="com.maxysulke.smartbulkclipper.action.START"
  const val ACTION_CANCEL="com.maxysulke.smartbulkclipper.action.CANCEL"
  const val ACTION_SKIP="com.maxysulke.smartbulkclipper.action.SKIP"
  const val EXTRA_INPUT="batch_input"
  const val EXTRA_LOCAL_URI="batch_local_video_uri"
  const val EXTRA_ASPECT_RATIO="batch_aspect_ratio"
  const val EXTRA_PRE_ROLL="batch_pre_roll_seconds"
  const val EXTRA_POST_ROLL="batch_post_roll_seconds"
  const val EXTRA_SOURCE_NAME="batch_source_name"
  const val EXTRA_EXPORT_MODE="batch_export_mode"
  const val EXTRA_DELETE_ORIGINAL="batch_delete_original"
  private const val CHANNEL_ID="smart_batch_processing"
  private const val NOTIFICATION_ID=12
 }
}
