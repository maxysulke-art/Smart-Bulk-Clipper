package com.maxysulke.smartbulkclipper
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
object BatchExporter{
 fun createZip(files:List<File>,zip:File){
  require(files.isNotEmpty()){ "No rendered clips; refusing empty ZIP" }
  ZipOutputStream(zip.outputStream().buffered()).use{out->files.forEach{f->require(f.isFile&&f.length()>0){"Invalid clip: ${f.name}"};out.putNextEntry(ZipEntry(f.name));f.inputStream().buffered().use{it.copyTo(out)};out.closeEntry()}}
  require(zip.length()>22){"ZIP is empty or invalid"}
  ZipFile(zip).use{z->require(z.size()==files.size){"ZIP entry count mismatch"};require(z.entries().asSequence().all{it.size>0L}){"ZIP contains an empty entry"}}
 }
 fun publish(context:Context,zip:File,name:String):String{
  require(zip.isFile&&zip.length()>22){"ZIP missing or empty"}
  val values=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,"application/zip");if(Build.VERSION.SDK_INT>=29)put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS + "/KLYRO_Exports/Smartly clipped/")}
  val uri=context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)?:error("MediaStore insert failed")
  try{
   context.contentResolver.openOutputStream(uri,"w")?.use{out->zip.inputStream().use{it.copyTo(out)}}?:error("MediaStore output stream unavailable")
   val bytes=context.contentResolver.openAssetFileDescriptor(uri,"r")?.use{it.length}?:-1L
   require(bytes==zip.length()&&bytes>0){"Saved ZIP byte mismatch: expected ${zip.length()}, got $bytes"}
   return "Download/KLYRO_Exports/Smartly clipped/$name"
  }catch(e:Exception){context.contentResolver.delete(uri,null,null);throw e}
 }
}