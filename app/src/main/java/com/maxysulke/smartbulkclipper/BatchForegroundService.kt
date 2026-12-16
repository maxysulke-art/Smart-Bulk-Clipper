package com.maxysulke.smartbulkclipper
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
class BatchForegroundService:Service(){
 override fun onCreate(){super.onCreate();getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("batch","Batch processing",NotificationManager.IMPORTANCE_LOW))}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  val n=NotificationCompat.Builder(this,"batch").setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Smart Bulk Clipper").setContentText("Processing batch").setOngoing(true).build()
  startForeground(12,n);return START_NOT_STICKY
 }
 override fun onBind(intent:Intent?):IBinder?=null
}