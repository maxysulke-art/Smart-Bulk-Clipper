package com.maxysulke.smartbulkclipper

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BatchProcessingService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)
    private var batchJob: Job? = null
    private lateinit var pipeline: BatchPipeline
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        pipeline = BatchPipeline(applicationContext)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Batch processing", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                pipeline.cancel()
                batchJob?.cancel(CancellationException("Cancelled by user"))
                BatchStateRepository.update(BatchUiState("Cancelling batch…", isRunning = true))
                if (batchJob?.isActive != true) {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                // Ignore duplicate starts before touching the notification or active job.
                if (batchJob?.isActive == true) return START_NOT_STICKY
                startForeground(NOTIFICATION_ID, buildNotification("Starting batch"))
                acquireWakeLock()
                val input = intent?.getStringExtra(EXTRA_INPUT).orEmpty()
                BatchStateRepository.update(BatchUiState("Starting service...", 0, 0, isRunning = true))
                batchJob = serviceScope.launch {
                    try {
                        val localUri = intent?.getStringExtra(EXTRA_LOCAL_URI)
                        val parsed = BatchParser.parse(input, localUri, AspectRatio.fromWire(intent?.getStringExtra(EXTRA_ASPECT_RATIO)), intent?.getIntExtra(EXTRA_PRE_ROLL, 0) ?: 0, intent?.getIntExtra(EXTRA_POST_ROLL, 0) ?: 0)
                        BatchStateRepository.update(BatchUiState("Starting service...", 0, parsed.clips.size, isRunning = true))
                        pipeline.run(parsed)
                    } catch (e: CancellationException) {
                        val current = BatchStateRepository.state.value
                        BatchStateRepository.update(current.copy(message = "Batch cancelled", isRunning = false))
                    } catch (e: Exception) {
                        val current = BatchStateRepository.state.value
                        val causeDetails = generateSequence(e as Throwable?) { it.cause }
                            .map { cause -> "${cause::class.java.simpleName}: ${cause.message.orEmpty()}" }
                            .toList()
                        val trace = e.stackTraceToString().lineSequence().toList().takeLast(80)
                        // Keep the pipeline's yt-dlp diagnostics intact; append the service-level cause chain.
                        BatchStateRepository.update(current.copy(
                            message = if (current.message.contains("export failed", ignoreCase = true)) current.message else "Failed — tap Error Log",
                            errors = (current.errors + causeDetails + trace).takeLast(120),
                            isRunning = false
                        ))
                    } finally {
                        releaseWakeLock()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(message: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("Smart Bulk Clipper")
        .setContentText(message)
        .setOngoing(true)
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Cancel",
            PendingIntent.getService(
                this,
                13,
                Intent(this, BatchProcessingService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
            )
        )
        .build()

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:SmartBulkBatch")
                .apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        batchJob?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.maxysulke.smartbulkclipper.action.START"
        const val ACTION_CANCEL = "com.maxysulke.smartbulkclipper.action.CANCEL"
        const val EXTRA_INPUT = "batch_input"
        const val EXTRA_LOCAL_URI = "batch_local_video_uri"
        const val EXTRA_ASPECT_RATIO = "batch_aspect_ratio"
        const val EXTRA_PRE_ROLL = "batch_pre_roll_seconds"
        const val EXTRA_POST_ROLL = "batch_post_roll_seconds"
        private const val CHANNEL_ID = "smart_batch_processing"
        private const val NOTIFICATION_ID = 12
    }
}
