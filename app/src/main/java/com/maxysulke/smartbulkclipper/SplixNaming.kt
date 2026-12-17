package com.maxysulke.smartbulkclipper

import java.util.Locale

internal fun sanitizeVideoName(value: String, fallback: String = "Splix_Batch"): String {
    val cleaned = value.trim()
        .replace(Regex("""[\\\\/:*?"<>|\u0000-\u001F]"""), "_")
        .replace(Regex("\\s+"), "_")
        .replace(Regex("_+"), "_")
        .trim('_', '.', ' ')
        .take(80)
    return cleaned.ifBlank { fallback }
}

internal fun clipFileName(
    sourceName: String,
    index: Int,
    startSeconds: Long,
    endSeconds: Long
): String {
    require(index > 0)
    require(startSeconds >= 0L && endSeconds > startSeconds)
    fun stamp(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return if (hours > 0) String.format(Locale.US, "%02dh%02dm%02ds", hours, minutes, remainder)
        else String.format(Locale.US, "%02dm%02ds", minutes, remainder)
    }
    return "${sanitizeVideoName(sourceName)}_${index.toString().padStart(2, '0')}_${stamp(startSeconds)}-${stamp(endSeconds)}.mp4"
}

internal fun exportFolderPath(videoName: String): String =
    "Download/Splix Exports/Smartly clipped/${sanitizeVideoName(videoName)}/"

internal fun videoExportRelativePath(videoName: String): String =
    "Movies/Splix Exports/Smartly clipped/${sanitizeVideoName(videoName)}/"

internal fun estimateOutputMegabytes(
    clips: List<ClipSpec>,
    aspectRatio: AspectRatio = AspectRatio.ORIGINAL,
    videoMegabitsPerSecond: Double? = null
): Double {
    if (clips.isEmpty()) return 0.0
    val bitrate = videoMegabitsPerSecond ?: when (aspectRatio) {
        AspectRatio.PORTRAIT_9_16, AspectRatio.LANDSCAPE_16_9 -> 4.0
        AspectRatio.SQUARE_1_1 -> 2.8
        AspectRatio.ORIGINAL -> 3.2
    }
    val audioBitrate = if (clips.any { it.audio == AudioMode.KEEP }) 0.192 else 0.0
    val seconds = clips.sumOf { (it.endSeconds - it.startSeconds).coerceAtLeast(0L) }
    return ((seconds * (bitrate + audioBitrate) * 1_000_000.0) / 8.0 / 1_048_576.0)
        .coerceAtLeast(0.0)
}
