package com.maxysulke.smartbulkclipper

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class BatchUiState(
    val message: String = "Ready",
    val rendered: Int = 0,
    val total: Int = 0,
    val errors: List<String> = emptyList(),
    val exportPath: String? = null,
    val exportedClips: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val skippedSummary: String? = null,
    val isRunning: Boolean = false,
    val currentClipLabel: String? = null,
    val processed: Int = 0,
    val clipProgressPercent: Int = 0
) {
    val progressPercent: Int get() = if (total <= 0) 0 else ((processed.coerceIn(0, total) * 100 + clipProgressPercent.coerceIn(0, 99)) / total).coerceIn(0, 100)
}

object BatchStateRepository {
    private val mutableState = kotlinx.coroutines.flow.MutableStateFlow(BatchUiState())
    val state = mutableState.asStateFlow()
    fun update(value: BatchUiState) { mutableState.value = value }
}

private class TailLog(private val capacity: Int = 600) {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(value: String?) {
        value.orEmpty().lineSequence().forEach { line ->
            if (line.isNotBlank()) {
                lines.addLast(line)
                while (lines.size > capacity) lines.removeFirst()
            }
        }
    }
    @Synchronized fun snapshot(): List<String> = lines.toList()
}

private class ProgressHeartbeat {
    @Volatile var lastProgressTimestampMs: Long = SystemClock.elapsedRealtime()
}

private class DownloadStartupStallException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal fun buildRenderCommand(
    sourcePath: String,
    outputPath: String,
    start: Long,
    duration: Long,
    audio: AudioMode,
    encoder: String,
    aspectRatio: AspectRatio = AspectRatio.ORIGINAL
): String {
    val audioArgs = if (audio == AudioMode.MUTE) "-an" else "-c:a aac -b:a 192k"
    val videoArgs = when (encoder) {
        "libopenh264" -> "-c:v libopenh264 -b:v 4M -maxrate 5M -bufsize 8M"
        "h264_mediacodec" -> "-c:v h264_mediacodec -b:v 4M"
        "mpeg4" -> "-c:v mpeg4 -q:v 5"
        else -> error("Unsupported render encoder: $encoder")
    }
    val filter = videoFilterFor(aspectRatio)?.let { "-vf $it " }.orEmpty()
    return "-y -ss $start -i '${sourcePath.replace("'", "'\\''")}' -t $duration " +
        "$filter-pix_fmt yuv420p $videoArgs $audioArgs -movflags +faststart " +
        "'${outputPath.replace("'", "'\\''")}'"
}

private fun isEncoderUnavailable(logs: String): Boolean {
    val lower = logs.lowercase(Locale.US)
    return listOf(
        "unknown encoder",
        "encoder not found",
        "encoder .* not found",
        "not supported",
        "mediacodec.*failed",
        "could not find encoder",
        "error initializing output stream"
    ).any { pattern ->
        if (pattern.contains(".*")) Regex(pattern).containsMatchIn(lower) else lower.contains(pattern)
    }
}

internal data class DownloadAttempt(
    val label: String,
    val format: String,
    val extractorArgs: String? = null
)

internal fun buildDownloadAttempts(): List<DownloadAttempt> = listOf(
    DownloadAttempt("default clients", "bestvideo*+bestaudio*/best"),
    DownloadAttempt("android_vr", "bestvideo*+bestaudio*/best", "youtube:player_client=android_vr"),
    DownloadAttempt("tv", "bestvideo*+bestaudio*/best", "youtube:player_client=tv"),
    DownloadAttempt("web_safari HLS fallback", "best[protocol*=m3u8]/best", "youtube:player_client=web_safari")
)

internal fun supportsLatestYtDlpRuntime(major: Int, minor: Int): Boolean =
    major > 3 || (major == 3 && minor >= 11)

internal fun summarizeDownloadFailure(logs: String): String {
    val lower = logs.lowercase(Locale.US)
    val causes = mutableListOf<String>()
    if (lower.contains("quickjs") && (lower.contains("typeerror: not a function") || lower.contains("error solving"))) {
        causes += "JavaScript challenge failure: bundled QuickJS could not solve YouTube's n/sig challenge (TypeError: not a function)."
    }
    if (lower.contains("http error 403") || lower.contains("403: forbidden") || lower.contains("po token")) {
        causes += "YouTube stream access was rejected (HTTP 403 / PO-token restriction); changing format selectors cannot supply the required video-bound token."
    }
    if (lower.contains("sabr") || lower.contains("only images are available") || lower.contains("requested format is not available")) {
        causes += "YouTube returned SABR-only, image-only, or no matching downloadable media formats for one or more player clients."
    }
    return if (causes.isEmpty()) {
        "yt-dlp could not obtain a downloadable video stream. Review the per-client diagnostics below."
    } else {
        causes.joinToString(" ")
    }
}


private class SkipCurrentClipException : CancellationException("Current clip skipped by user")

class BatchPipeline(private val context: Context) {
    @Volatile private var cancelled = false
    @Volatile private var activeDownloadProcessId: String? = null
    @Volatile private var activeFfmpegSessionId: Long? = null
    @Volatile private var skipRequested = false
    @Volatile private var currentClipInProgress = false
    fun skipCurrentClip(): Boolean {
        if (!currentClipInProgress) return false
        skipRequested = true
        activeFfmpegSessionId?.let { FFmpegKit.cancel(it) }
        return true
    }
    fun cancel() {
        cancelled = true
        activeDownloadProcessId?.let { YoutubeDL.destroyProcessById(it) }
        activeFfmpegSessionId?.let { FFmpegKit.cancel(it) }
    }

    suspend fun run(batch: ParsedBatch) = withContext(Dispatchers.IO) {
        cancelled = false
        skipRequested = false
        cleanStaleBatchCache()
        val root = File(context.cacheDir, "batches/${UUID.randomUUID()}").apply { mkdirs() }
        val sources = File(root, "sources").apply { mkdirs() }
        val renders = File(root, "renders").apply { mkdirs() }
        val rendered = mutableListOf<File>()
        val exportedUris = mutableListOf<String>()
        var activeLog = TailLog()
        BatchStateRepository.update(BatchUiState("Starting service...", 0, batch.clips.size, isRunning = true))
        try {
            val hasYoutubeSources = batch.uniqueVideoIds.any { it != BatchParser.LOCAL_SOURCE_KEY }
            BatchStateRepository.update(BatchUiState(
                if (hasYoutubeSources) "Initializing media engines…" else "Initializing local video renderer…",
                0, batch.clips.size, isRunning = true
            ))
            activeLog.add("Stage: initializing FFmpeg; yt-dlp is only initialized when the batch contains YouTube URLs.")
            val initStartedAt = SystemClock.elapsedRealtime()
            try {
                withContext(Dispatchers.IO) {
                    kotlinx.coroutines.withTimeout(120_000L) {
                        runInterruptible {
                            FFmpeg.getInstance().init(context.applicationContext)
                            if (hasYoutubeSources) YoutubeDL.getInstance().init(context.applicationContext)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw IllegalStateException("Media engine initialization timed out after 120s", e)
            }
            activeLog.add("Media engine initialized in ${(SystemClock.elapsedRealtime() - initStartedAt) / 1000}s.")
            if (hasYoutubeSources) maybeUpdateYtDlp(activeLog)
            val sourceMap = mutableMapOf<String, File>()
            if (batch.uniqueVideoIds.contains(BatchParser.LOCAL_SOURCE_KEY)) {
                val localUri = batch.localVideoUri ?: error("Local video URI missing from batch input")
                val localCopy = File(sources, "local_source.mp4")
                BatchStateRepository.update(BatchUiState("Copying selected local video…", 0, batch.clips.size, isRunning = true))
                activeLog.add("Stage: stream-copying local source URI into the private batch cache.")
                copyLocalSource(localUri, localCopy)
                require(localCopy.isFile && localCopy.length() > 0L) { "Selected local video could not be copied or is empty" }
                sourceMap[BatchParser.LOCAL_SOURCE_KEY] = localCopy
                activeLog.add("Local source cached: ${localCopy.length()} bytes.")
            }
            batch.uniqueVideoIds.filter { it != BatchParser.LOCAL_SOURCE_KEY }.forEachIndexed { index, id ->
                BatchStateRepository.update(BatchUiState("Resolving stream ${index + 1}/${batch.uniqueVideoIds.size}…", rendered.size, batch.clips.size, isRunning = true))
                activeLog.add("Stage: fetching metadata/formats for video $id.")
                ensureNotCancelled()
                activeLog = TailLog()
                try {
                    val source = downloadWithWatchdog(id, sources, activeLog)
                    sourceMap[id] = source
                    BatchStateRepository.update(BatchUiState("Downloaded ${index + 1}/${batch.uniqueVideoIds.size}", rendered.size, batch.clips.size, isRunning = true))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    activeLog.add(e.message)
                    throw IllegalStateException("Download failed for $id: ${e.message}", e)
                }
            }

            val durationByVideoId = sourceMap.mapValues { (_, file) -> readVideoDurationMillis(file) }
            val warnings = analyzeClipBatch(batch.clips).messages
            val validation = validateClipsAgainstDuration(batch.clips, durationByVideoId)
            val skippedSummary = validation.skipped.takeIf { it.isNotEmpty() }?.joinToString(
                prefix = "Skipped ${validation.skipped.size} clip(s): ", separator = "; "
            ) { "line ${it.lineNumber} — ${it.reason}" }
            warnings.forEach { activeLog.add("Warning: $it") }
            validation.skipped.forEach { activeLog.add("Skipped line ${it.lineNumber}: ${it.reason}") }
            if (validation.skipped.isNotEmpty()) {
                BatchStateRepository.update(BatchStateRepository.state.value.copy(
                    message = "Skipped ${validation.skipped.size} invalid/out-of-range clip(s); continuing with ${validation.accepted.size}.",
                    warnings = warnings, skippedSummary = skippedSummary, rendered = 0,
                    total = batch.clips.size, isRunning = true
                ))
            } else if (warnings.isNotEmpty()) {
                BatchStateRepository.update(BatchStateRepository.state.value.copy(warnings = warnings))
            }
            require(validation.accepted.isNotEmpty()) { skippedSummary ?: "No clips remain after timestamp and source-duration validation." }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            var skippedDuringRender = 0
            validation.accepted.forEachIndexed { index, clip ->
                ensureNotCancelled()
                val output = File(renders, "clip_${index + 1}.mp4")
                val label = "Line ${clip.lineNumber}"
                BatchStateRepository.update(BatchStateRepository.state.value.copy(
                    message = "Rendering clip ${index + 1}/${validation.accepted.size}…",
                    rendered = rendered.size, total = validation.accepted.size, currentClipLabel = label, processed = index, clipProgressPercent = 0, isRunning = true
                ))
                activeLog.add("Stage: rendering clip ${index + 1}/${validation.accepted.size} (input line ${clip.lineNumber}).")
                currentClipInProgress = true
                var renderedSuccessfully = false
                try {
                    kotlinx.coroutines.withTimeout(10 * 60 * 1000L) {
                        renderWithWatchdog(sourceMap.getValue(clip.videoId), output, clip.startSeconds, clip.endSeconds - clip.startSeconds, clip.audio, batch.aspectRatio, activeLog)
                    }
                    currentClipInProgress = false
                    require(output.isFile && output.length() > 0L) { "Renderer produced no output for input line ${clip.lineNumber}" }
                    renderedSuccessfully = true
                    rendered += output
                    val clipName = "Smart_Clip_${stamp}_${rendered.size.toString().padStart(2, '0')}.mp4"
                    BatchStateRepository.update(BatchStateRepository.state.value.copy(
                        message = "Saving completed clip ${rendered.size}/${validation.accepted.size}…",
                        rendered = rendered.size, total = validation.accepted.size, currentClipLabel = label, processed = index + 1, clipProgressPercent = 0, isRunning = true
                    ))
                    val uri = BatchExporter.publishClip(context, output, clipName) { activeLog.add(it) }
                    exportedUris += uri
                    BatchStateRepository.update(BatchStateRepository.state.value.copy(
                        message = "Saved ${exportedUris.size}/${validation.accepted.size} clips",
                        rendered = rendered.size, total = validation.accepted.size, exportedClips = exportedUris.toList(),
                        currentClipLabel = label, processed = index + 1, isRunning = true
                    ))
                } catch (e: SkipCurrentClipException) {
                    output.delete()
                    skippedDuringRender++
                    val note = "Skipped input line ${clip.lineNumber} at user request; completed MP4s were preserved."
                    activeLog.add(note)
                    val current = BatchStateRepository.state.value
                    BatchStateRepository.update(current.copy(
                        message = "Skipped clip ${index + 1}/${validation.accepted.size} · ${exportedUris.size} saved",
                        rendered = rendered.size, total = validation.accepted.size, exportedClips = exportedUris.toList(),
                        errors = (current.errors + note).takeLast(120), currentClipLabel = label, processed = index + 1, clipProgressPercent = 0, isRunning = true
                    ))
                } catch (e: CancellationException) {
                    if (renderedSuccessfully) preserveRenderedClip(output, stamp, clip.lineNumber, activeLog) else output.delete()
                    throw e
                } catch (e: Exception) {
                    if (renderedSuccessfully) preserveRenderedClip(output, stamp, clip.lineNumber, activeLog) else output.delete()
                    activeLog.add("Render/export failed for input line ${clip.lineNumber}: ${e.message}")
                    throw IllegalStateException("Clip failed on input line ${clip.lineNumber}; ${exportedUris.size} earlier MP4 clip(s) remain saved. ${e.message}", e)
                } finally {
                    currentClipInProgress = false
                    skipRequested = false
                }
            }

            require(exportedUris.isNotEmpty()) { "No clips were rendered and exported." }
            if (skippedDuringRender > 0) activeLog.add("User skipped ${skippedDuringRender} clip(s) during rendering; ${exportedUris.size} completed clip(s) preserved.")
            val zip = File(root, "Smart_Batch_$stamp.zip")
            BatchStateRepository.update(BatchStateRepository.state.value.copy(message = "Creating ZIP backup…", isRunning = true))
            activeLog.add("Stage: creating ZIP backup after individual MP4s were published and verified.")
            BatchExporter.createZip(rendered, zip)
            val path = try {
                BatchExporter.publish(context, zip, zip.name) { activeLog.add(it) }
            } catch (exportError: Exception) {
                activeLog.add("Individual MP4 exports verified; ZIP backup export FAILED.")
                exportErrorLog(exportError).forEach { activeLog.add(it) }
                BatchStateRepository.update(BatchUiState(
                    "MP4 clips saved; ZIP backup failed — tap Error Log",
                    rendered.size, validation.accepted.size, exportedClips = exportedUris.toList(), processed = validation.accepted.size,
                    warnings = warnings, skippedSummary = skippedSummary,
                    errors = activeLog.snapshot(), isRunning = false
                ))
                throw IllegalStateException("MP4 clips were saved, but ZIP backup export failed: ${exportError.message}", exportError)
            }
            BatchStateRepository.update(BatchUiState(
                "Saved ${exportedUris.size} / ${validation.accepted.size} clips — MP4 exports verified",
                rendered.size, validation.accepted.size, exportPath = path,
                exportedClips = exportedUris.toList(), warnings = warnings, skippedSummary = skippedSummary, processed = validation.accepted.size, isRunning = false
            ))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            activeLog.add("Batch operation timed out: ${e.message}")
            activeLog.add(e.stackTraceToString())
            BatchStateRepository.update(BatchUiState(
                "Failed — operation timed out; tap Error Log",
                rendered.size,
                batch.clips.size,
                errors = (BatchStateRepository.state.value.errors + activeLog.snapshot()).takeLast(120),
                exportedClips = exportedUris.toList(), isRunning = false
            ))
            throw IllegalStateException("Batch timed out. Check Error Log for downloader/renderer diagnostics.", e)
        } catch (e: CancellationException) {
            val current = BatchStateRepository.state.value
            BatchStateRepository.update(current.copy(message = "Batch cancelled — ${exportedUris.size} completed clip(s) preserved", rendered = rendered.size, total = batch.clips.size, exportedClips = exportedUris.toList(), errors = (current.errors + activeLog.snapshot() + "Batch cancelled; previously exported MP4 clips were preserved.").takeLast(120), isRunning = false))
            throw e
        } catch (e: Exception) {
            activeLog.add(e.toString())
            activeLog.add(e.stackTraceToString())
            val failureMessage = if (e.message.orEmpty().contains("export failed", ignoreCase = true)) "Rendered ${rendered.size} / ${batch.clips.size} — export failed; tap Error Log" else "Failed — tap Error Log"
            val current = BatchStateRepository.state.value
            BatchStateRepository.update(current.copy(
                message = if (shouldPreservePartialExports(exportedUris)) "Partial success — ${exportedUris.size} clip(s) saved; tap Error Log" else failureMessage,
                rendered = rendered.size, total = batch.clips.size, exportedClips = exportedUris.toList(),
                errors = (current.errors + activeLog.snapshot()).takeLast(120), isRunning = false
            ))
            throw e
        } finally {
            root.deleteRecursively()
        }
    }

    private fun preserveRenderedClip(output: File, stamp: String, lineNumber: Int, log: TailLog) {
        if (!output.isFile || output.length() <= 0L) return
        try {
            val parent = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES) ?: context.filesDir
            val destinationDir = File(parent, "SmartBulkPartial/$stamp").apply { mkdirs() }
            val destination = File(destinationDir, "Smart_Clip_partial_line_$lineNumber.mp4")
            output.copyTo(destination, overwrite = true)
            log.add("Rendered clip was not published; preserved local copy at ${destination.absolutePath}")
        } catch (copyError: Exception) {
            log.add("Could not preserve rendered clip for input line $lineNumber: ${copyError.message}")
        }
    }

    private fun cleanStaleBatchCache() {
        val batches = File(context.cacheDir, "batches")
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        batches.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }

    private fun readVideoDurationMillis(file: File): Long {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun copyLocalSource(uriValue: String, destination: File) {
        val uri = Uri.parse(uriValue)
        val input = when (uri.scheme?.lowercase(Locale.US)) {
            "file" -> uri.path?.let { File(it).inputStream() }
                ?: error("Invalid local file URI")
            "content" -> context.contentResolver.openInputStream(uri)
                ?: error("Cannot open selected local video URI")
            else -> error("Unsupported local video URI scheme: ${uri.scheme}")
        }
        input.buffered().use { source -> destination.outputStream().buffered().use { source.copyTo(it) } }
    }

    private fun maybeUpdateYtDlp(log: TailLog) {
        val preferences = context.getSharedPreferences("downloader_maintenance", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCheck = preferences.getLong("last_compatibility_check_ms", 0L)
        if (now - lastCheck < 7L * 24L * 60L * 60L * 1000L) {
            log.add("yt-dlp update check skipped: compatibility was checked within the last 7 days.")
            return
        }

        try {
            // --list-extractors + --verbose reports the Python interpreter actually running yt-dlp.
            val probe = YoutubeDLRequest(emptyList()).apply {
                addOption("--verbose")
                addOption("--list-extractors")
            }
            val response = YoutubeDL.execute(probe, null, true)
            val diagnostic = response.out + "\n" + response.err
            val python = Regex("""Python\s+(\d+)\.(\d+)""").find(diagnostic)
            if (python == null) {
                log.add("yt-dlp auto-update skipped: could not verify the embedded Python version safely.")
                log.add("Runtime probe output: ${diagnostic.takeLast(2500)}")
                return
            }

            val major = python.groupValues[1].toInt()
            val minor = python.groupValues[2].toInt()
            log.add("Embedded yt-dlp Python runtime: $major.$minor")
            if (!supportsLatestYtDlpRuntime(major, minor)) {
                log.add("yt-dlp stable update skipped: releases from 2026.10.26 require Python 3.11+, while this app bundles Python $major.$minor. Updating would make the downloader incompatible.")
                preferences.edit().putLong("last_compatibility_check_ms", now).apply()
                return
            }

            val status = YoutubeDL.getInstance().updateYoutubeDL(
                context.applicationContext,
                YoutubeDL.UpdateChannel.STABLE
            )
            log.add("yt-dlp stable update result: $status; installed version=${YoutubeDL.versionName(context.applicationContext) ?: YoutubeDL.version(context.applicationContext) ?: "bundled"}")
            preferences.edit().putLong("last_compatibility_check_ms", now).apply()
        } catch (e: Exception) {
            // A failed update check must never prevent a download using the bundled version.
            log.add("yt-dlp stable update check failed; continuing with the installed version: ${e.message}")
        }
    }

    private fun ensureNotCancelled() {
        if (cancelled) throw CancellationException("Batch cancelled")
    }

    private suspend fun downloadWithWatchdog(id: String, outputDir: File, log: TailLog): File = coroutineScope {
        val attempts = buildDownloadAttempts()
        val mediaExtensions = setOf("mp4", "m4v", "mkv", "webm", "mov", "flv", "ts", "3gp")
        val processId = "smart-batch-$id-${UUID.randomUUID()}"
        activeDownloadProcessId = processId
        val diagnostics = mutableListOf<String>()
        try {
            attempts.forEachIndexed { index, attempt ->
                val format = attempt.format
                ensureNotCancelled()
                val attemptDir = File(outputDir, "attempt_${index + 1}").apply { mkdirs() }
                val outputTemplate = File(attemptDir, "%(id)s.%(ext)s").absolutePath
                val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$id").apply {
                    addOption("--no-playlist")
                    addOption("--newline")
                    addOption("--socket-timeout", "20")
                    addOption("--retries", "2")
                    addOption("--extractor-retries", "2")
                    addOption("--fragment-retries", "2")
                    addOption("--concurrent-fragments", "4")
                    addOption("--remote-components", "ejs:github")
                    attempt.extractorArgs?.let { addOption("--extractor-args", it) }
                    addOption("-f", format)
                    addOption("--merge-output-format", "mp4")
                    addOption("--print", "after_move:filepath")
                    addOption("-o", outputTemplate)
                }
                log.add("Download attempt ${index + 1}/${attempts.size}: ${attempt.label}")
                log.add("Format selector: $format")
                log.add("EJS solver source: remote GitHub components enabled")
                attempt.extractorArgs?.let { log.add("YouTube extractor fallback: $it") }
                log.add("URL: https://www.youtube.com/watch?v=$id")
                log.add("Resolved output directory: ${attemptDir.absolutePath}")
                val capturedOutput = java.util.Collections.synchronizedList(mutableListOf<String>())
                val startedAt = SystemClock.elapsedRealtime()
                val activity = ProgressHeartbeat()
                val startupStalled = AtomicBoolean(false)
                val startupWatchdog = launch {
                    delay(60_000L)
                    val outputBytes = attemptDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    if (capturedOutput.isEmpty() && outputBytes == 0L) {
                        val detail = "yt-dlp startup stalled: no output lines or file bytes after 60s; socket timeout is 20s."
                        log.add(detail)
                        startupStalled.set(true)
                        YoutubeDL.destroyProcessById(processId)
                    }
                }
                val executionHeartbeat = launch {
                    while (true) {
                        delay(30_000L)
                        val elapsedSeconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L
                        val inactiveSeconds = (SystemClock.elapsedRealtime() - activity.lastProgressTimestampMs) / 1000L
                        val files = attemptDir.listFiles()?.filter { it.isFile }?.joinToString { "${it.name}:${it.length()}B" }.orEmpty()
                        log.add("yt-dlp still executing for $id: elapsed=${elapsedSeconds}s, since last output=${inactiveSeconds}s, files=${files.ifBlank { "<none>" }}")
                    }
                }
                try {
                    val response = kotlinx.coroutines.withTimeout(15 * 60 * 1000L) {
                        runInterruptible(Dispatchers.IO) {
                        YoutubeDL.execute(request, processId, true) { progress, _, line ->
                            activity.lastProgressTimestampMs = SystemClock.elapsedRealtime()
                            if (!line.isNullOrBlank()) {
                                capturedOutput.add(line)
                                log.add("yt-dlp: $line")
                                if (line.contains("[download]", ignoreCase = true) || line.contains("Destination:", ignoreCase = true)) {
                                    BatchStateRepository.update(BatchStateRepository.state.value.copy(message = "Downloading video…", isRunning = true))
                                }
                            } else if (progress != null) {
                                log.add("yt-dlp progress callback received")
                            }
                        }
                        }
                    }
                    if (startupStalled.get()) throw DownloadStartupStallException("yt-dlp startup stalled: no output lines or file bytes after 60s; socket timeout is 20s.")
                    log.add("Effective yt-dlp command: ${request.buildCommand().joinToString(" ")}")
                    log.add("yt-dlp exit code: ${response.exitCode}")
                    log.add("response.out:\n${response.out}")
                    log.add("response.stderr:\n${response.err}")
                    val matchingFiles = attemptDir.walkTopDown()
                        .filter { it.isFile && it.extension.lowercase(Locale.US) in mediaExtensions && it.length() > 0L }
                        .sortedByDescending { it.lastModified() }
                        .toList()
                    log.add("Matching media files: ${matchingFiles.joinToString { "${it.name} (${it.length()} bytes)" }.ifBlank { "<none>" }}")
                    val attemptText = listOf(response.out, response.err, capturedOutput.joinToString("\n")).joinToString("\n")
                    diagnostics += "Attempt ${index + 1} client='${attempt.label}' format='$format', extractorArgs=${attempt.extractorArgs}, exit=${response.exitCode}, dir=${attemptDir.absolutePath}, files=${matchingFiles.map { "${it.name}:${it.length()}" }}, stdout=${response.out}, stderr=${response.err}"
                    if (response.exitCode == 0 && matchingFiles.isNotEmpty()) {
                        return@coroutineScope matchingFiles.first()
                    }
                    if (attemptText.contains("Only images are available for download", ignoreCase = true)) {
                        log.add("Skipping remaining format retries for client '${attempt.label}': yt-dlp exposed thumbnails/images only, not a video stream.")
                    } else if (attemptText.contains("Requested format is not available", ignoreCase = true)) {
                        log.add("Client '${attempt.label}' has no matching video format; moving to a different player client.")
                    } else {
                        log.add("Client '${attempt.label}' did not produce a usable media file; moving to a different player client.")
                    }
                    diagnostics += "Attempt ${index + 1} did not produce a usable media file. Captured output: ${capturedOutput.joinToString("\n")}"
                } catch (e: DownloadStartupStallException) {
                    throw e
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    YoutubeDL.destroyProcessById(processId)
                    throw IllegalStateException("yt-dlp attempt timed out after 15 minutes.", e)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (startupStalled.get()) throw DownloadStartupStallException("yt-dlp startup stalled: no output lines or file bytes after 60s; socket timeout is 20s.", e)
                    log.add("Effective yt-dlp command: ${request.buildCommand().joinToString(" ")}")
                    log.add("Captured yt-dlp output before exception:\n${capturedOutput.joinToString("\n")}")
                    log.add("yt-dlp stderr / exception message:\n${e.message}")
                    log.add("Attempt ${index + 1} exception: $e")
                    log.add(e.stackTraceToString())
                    diagnostics += "Attempt ${index + 1} format='$format', extractorArgs=${attempt.extractorArgs}, dir=${attemptDir.absolutePath}, stdout=${capturedOutput.joinToString("\n")}, stderr/exception=${e.message}, exception=$e"
                } finally {
                    startupWatchdog.cancel()
                    executionHeartbeat.cancel()
                }
            }
            val details = diagnostics.joinToString("\n---\n")
            val summary = summarizeDownloadFailure(details)
            log.add("Download failure summary: $summary")
            log.add("All downloader client attempts failed for $id; full per-attempt diagnostics follow.")
            log.add(details)
            throw IllegalStateException("Download failed for $id. $summary Full per-attempt diagnostics are available in Error Log.")
        } finally {
            YoutubeDL.destroyProcessById(processId)
            if (activeDownloadProcessId == processId) activeDownloadProcessId = null
            // The enclosing batch directory is deleted by run() on success, failure, and cancellation.
        }
    }

    private suspend fun renderWithWatchdog(
        source: File, output: File, start: Long, duration: Long, audio: AudioMode, aspectRatio: AspectRatio, log: TailLog
    ) = coroutineScope {
        val startedAt = SystemClock.elapsedRealtime()
        val lastActivity = ProgressHeartbeat()
        var sessionId: Long? = null
        var completedNormally = false
        val executionHeartbeat = launch {
            while (true) {
                delay(30_000L)
                val elapsed = (SystemClock.elapsedRealtime() - startedAt) / 1000L
                val quiet = (SystemClock.elapsedRealtime() - lastActivity.lastProgressTimestampMs) / 1000L
                log.add("FFmpeg still executing: elapsed=${elapsed}s, since last callback/log=${quiet}s, outputExists=${output.exists()}, outputBytes=${output.length()}")
            }
        }
        val encoders = listOf("libopenh264", "h264_mediacodec", "mpeg4")
        try {
            var lastFailure: String? = null
            for ((index, encoder) in encoders.withIndex()) {
                ensureNotCancelled()
                output.delete()
                val command = buildRenderCommand(source.absolutePath, output.absolutePath, start, duration, audio, encoder, aspectRatio)
                log.add("FFmpeg render attempt ${index + 1}/${encoders.size}; encoder=$encoder")
                log.add("FFmpeg command: $command")
                BatchStateRepository.update(BatchStateRepository.state.value.copy(
                    message = if (index == 0) "Rendering…" else "Retrying render with $encoder…",
                    isRunning = true
                ))
                val session = suspendCancellableCoroutine { continuation ->
                    val created = FFmpegKit.executeAsync(
                        command,
                        { completed -> if (continuation.isActive) continuation.resume(completed) },
                        { entry ->
                            lastActivity.lastProgressTimestampMs = SystemClock.elapsedRealtime()
                            log.add(entry.message)
                        },
                        { stats ->
                            lastActivity.lastProgressTimestampMs = SystemClock.elapsedRealtime()
                            val clipPercent = if (duration <= 0L) 0 else ((stats.time * 100L) / (duration * 1000L)).toInt().coerceIn(0, 99)
                            BatchStateRepository.update(BatchStateRepository.state.value.copy(clipProgressPercent = clipPercent))
                            log.add("FFmpeg stats: time=${stats.time}, size=${stats.size}, bitrate=${stats.bitrate}, speed=${stats.speed}")
                        }
                    )
                    sessionId = created.sessionId
                    activeFfmpegSessionId = created.sessionId
                    if (skipRequested) FFmpegKit.cancel(created.sessionId)
                    continuation.invokeOnCancellation { FFmpegKit.cancel(created.sessionId) }
                }
                if (skipRequested) {
                    skipRequested = false
                    output.delete()
                    throw SkipCurrentClipException()
                }
                completedNormally = true
                log.add("FFmpeg encoder=$encoder return code: ${session.returnCode}")
                val sessionLogs = session.allLogsAsString.orEmpty()
                log.add(sessionLogs)
                if (ReturnCode.isSuccess(session.returnCode) && output.isFile && output.length() > 0L) {
                    return@coroutineScope
                }
                output.delete()
                val failure = "encoder=$encoder, returnCode=${session.returnCode}, logs=$sessionLogs"
                lastFailure = failure
                log.add("Render attempt failed: $failure")
                if (!isEncoderUnavailable(sessionLogs)) {
                    error("FFmpeg render failed using $encoder: $sessionLogs")
                }
                log.add("Encoder $encoder is unavailable on this FFmpeg build/device; trying the next compatible encoder.")
                completedNormally = false
            }
            error("No compatible video encoder could render this clip. Last failure: ${lastFailure.orEmpty()}")
        } catch (e: SkipCurrentClipException) {
            throw e
        } catch (e: Exception) {
            log.add(e.toString())
            log.add(e.stackTraceToString())
            throw e
        } finally {
            executionHeartbeat.cancel()
            if (!completedNormally) sessionId?.let { FFmpegKit.cancel(it) }
            activeFfmpegSessionId = null
        }
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}
