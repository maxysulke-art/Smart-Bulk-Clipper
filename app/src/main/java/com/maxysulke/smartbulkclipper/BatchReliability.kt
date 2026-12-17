package com.maxysulke.smartbulkclipper

internal data class BatchProgressSnapshot(val completed:Int,val total:Int,val currentLabel:String,val phase:String,val clipPercent:Int=0) {
 val safeTotal:Int get()=total.coerceAtLeast(0)
 val safeCompleted:Int get()=completed.coerceIn(0,safeTotal)
 val percent:Int get()=if(safeTotal==0) 0 else ((safeCompleted*100+clipPercent.coerceIn(0,99))/safeTotal).coerceIn(0,100)
 fun notificationText():String=if(safeTotal==0) phase else "$safeCompleted/$safeTotal clips · $percent% · $phase · $currentLabel"
}
internal fun shouldPreservePartialExports(exportedUris:List<String>):Boolean=exportedUris.isNotEmpty()
internal fun batchProgressAfterSkip(completed:Int,total:Int,skipped:Int):Int=(completed+skipped).coerceIn(0,total.coerceAtLeast(0))
