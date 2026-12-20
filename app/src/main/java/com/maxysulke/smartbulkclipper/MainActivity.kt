package com.maxysulke.smartbulkclipper

import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private val accents = listOf(Color(0xFFCCFF00), Color(0xFF00E5FF), Color(0xFFA3E635), Color(0xFFFFB020), Color(0xFFFF5D73))
private val black = Color(0xFF000000)
private val surface = Color(0xFF0D1114)
private val elevatedSurface = Color(0xFF13181C)
private val hairline = Color(0xFF1E252B)
private val muted = Color(0xFF8A949E)
private val tertiary = Color(0xFF555E67)
private val selectedSurface = Color(0xFF141A07)
private enum class Page { CLIP, QUEUE, SETTINGS }

class MainActivity : ComponentActivity() {
    private var incomingShare by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingShare = intent
        setContent { SplixRoot() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingShare = intent
    }

    @Composable
    private fun SplixRoot() {
        var page by remember { mutableStateOf(Page.CLIP) }
        var queue by remember { mutableStateOf("") }
        var sourceUri by remember { mutableStateOf<Uri?>(null) }
        var sourceLabel by remember { mutableStateOf("") }
        var sourceName by remember { mutableStateOf("") }
        var accentIndex by remember { mutableIntStateOf(0) }
        var settings by remember { mutableStateOf(SplixSettingsStore.read(this@MainActivity)) }
        var message by remember { mutableStateOf("") }
        var showLog by remember { mutableStateOf(false) }
        var previewClip by remember { mutableStateOf<ClipSpec?>(null) }
        var askDelete by remember { mutableStateOf(false) }
        val status by BatchStateRepository.state.collectAsState()
        val tint = accents[accentIndex]
        val parsed = remember(queue, sourceUri, settings) {
            runCatching { BatchParser.parse(queue, sourceUri?.toString(), settings.aspectRatio, settings.preRollSeconds, settings.postRollSeconds) }
        }
        val clips = parsed.getOrNull()?.clips.orEmpty()
        var localDurationMillis by remember { mutableLongStateOf(0L) }
        LaunchedEffect(sourceUri) {
            localDurationMillis = withContext(Dispatchers.IO) {
                val uri = sourceUri ?: return@withContext 0L
                val retriever = MediaMetadataRetriever()
                try { retriever.setDataSource(this@MainActivity, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L }
                catch (_: Exception) { 0L } finally { retriever.release() }
            }
        }
        val warnings = analyzeClipBatch(clips).messages
        val estimate = estimateOutputMegabytes(clips, settings.aspectRatio)

        fun saveSettings(value: SplixSettings) {
            settings = value
            SplixSettingsStore.write(this@MainActivity, value)
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                sourceUri = uri
                sourceLabel = displayName(uri)
                if (sourceName.isBlank()) sourceName = sourceLabel.substringBeforeLast('.', sourceLabel)
            }
        }
        val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val old = BatchStateRepository.state.value
            BatchStateRepository.update(old.copy(
                message = if (result.resultCode == RESULT_OK) "Original deleted after verified export" else "Export verified; original kept",
                sourceDeleteUri = null
            ))
        }

        LaunchedEffect(incomingShare) {
            val share = incomingShare ?: return@LaunchedEffect
            if (share.action == Intent.ACTION_SEND) {
                val uri = if (Build.VERSION.SDK_INT >= 33) share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else share.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null && (share.type?.startsWith("video/") == true || share.type == null)) {
                    try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                    sourceUri = uri
                    sourceLabel = displayName(uri)
                    if (sourceName.isBlank()) sourceName = sourceLabel.substringBeforeLast('.', sourceLabel)
                    page = Page.CLIP
                }
                val text = share.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
                if (text.isNotBlank()) {
                    queue = listOf(queue.trim(), text).filter { it.isNotBlank() }.joinToString("\n")
                    page = Page.QUEUE
                }
            }
            incomingShare = null
        }
        LaunchedEffect(status.sourceDeleteUri) {
            if (!status.sourceDeleteUri.isNullOrBlank() && !status.isRunning) askDelete = true
        }
        DisposableEffect(status.isRunning, settings.keepScreenAwake) {
            if (status.isRunning && settings.keepScreenAwake) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }

        MaterialTheme(colorScheme = darkColorScheme(primary = tint, onPrimary = black, secondary = Color(0xFF00E5FF), background = black, onBackground = Color.White, surface = surface, onSurface = Color.White, surfaceVariant = elevatedSurface, outline = hairline)) {
            Scaffold(
                containerColor = black,
                bottomBar = {
                    NavigationBar(modifier = Modifier.border(width = 1.dp, color = hairline), containerColor = black, tonalElevation = 0.dp) {
                        listOf(Page.CLIP to Icons.Default.ContentCut, Page.QUEUE to Icons.Default.Queue, Page.SETTINGS to Icons.Default.Tune).forEach { item ->
                            NavigationBarItem(
                                selected = page == item.first, onClick = { page = item.first },
                                icon = { Icon(item.second, null) }, label = { Text(item.first.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                colors = NavigationBarItemDefaults.colors(selectedIconColor = tint, selectedTextColor = tint, indicatorColor = selectedSurface, unselectedIconColor = muted, unselectedTextColor = muted)
                            )
                        }
                    }
                }
            ) { inset ->
                Column(Modifier.fillMaxSize().padding(inset).background(black).statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("SPLIX", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text(page.name, color = tint, fontSize = 11.sp, letterSpacing = 2.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            accents.forEachIndexed { index, color -> Box(Modifier.size(10.dp).background(color, RoundedCornerShape(50)).clickable { accentIndex = index }) }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    when (page) {
                        Page.CLIP -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("LOCAL SOURCE", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(16.dp)).border(1.dp, hairline, RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { picker.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, hairline), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                                Icon(Icons.Default.VideoFile, null, tint = tint)
                                Spacer(Modifier.width(8.dp))
                                Text(if (sourceLabel.isBlank()) "Choose video" else "Change video", maxLines = 1)
                            }
                            Text(sourceLabel.ifBlank { "No source selected" }, color = if (sourceLabel.isBlank()) muted else Color.White, fontSize = 13.sp, maxLines = 2)
                            }
                            Text("SMART FILE NAME", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                            OutlinedTextField(
                                value = sourceName, onValueChange = { sourceName = it }, modifier = Modifier.fillMaxWidth().background(surface, RoundedCornerShape(14.dp)), shape = RoundedCornerShape(14.dp),
                                placeholder = { Text("Name every exported clip") }, singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = tint, unfocusedBorderColor = hairline, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                            )
                            Spacer(Modifier.weight(1f))
                            if (status.isRunning || status.message != "Ready") {
                                Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(16.dp)).border(1.dp, hairline, RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(status.message, modifier = Modifier.weight(1f), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${status.progressPercent}%", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                                }
                                LinearProgressIndicator(progress = { status.progressPercent / 100f }, modifier = Modifier.fillMaxWidth().height(7.dp), color = tint, trackColor = hairline)
                                Text("${status.processed}/${status.total} processed · ${status.rendered} rendered", color = muted, fontSize = 12.sp, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                                status.currentClipLabel?.let { Text(it, color = tint, fontSize = 11.sp) }
                                if (status.errors.isNotEmpty()) TextButton(onClick = { showLog = true }) { Text("View batch log") }
                                status.exportPath?.let { Text("Saved: $it", color = tint, fontSize = 10.sp) }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("ESTIMATED OUTPUT", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                                    Text(if (clips.isEmpty()) "— MB" else String.format(Locale.US, "~ %.1f MB", estimate), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                                }
                                Button(
                                    onClick = {
                                        val batch = parsed.getOrNull()
                                        if (batch == null) message = parsed.exceptionOrNull()?.message.orEmpty()
                                        else {
                                            message = ""
                                            val service = Intent(this@MainActivity, BatchProcessingService::class.java)
                                                .setAction(BatchProcessingService.ACTION_START)
                                                .putExtra(BatchProcessingService.EXTRA_INPUT, queue)
                                                .putExtra(BatchProcessingService.EXTRA_LOCAL_URI, sourceUri?.toString())
                                                .putExtra(BatchProcessingService.EXTRA_ASPECT_RATIO, settings.aspectRatio.name)
                                                .putExtra(BatchProcessingService.EXTRA_PRE_ROLL, settings.preRollSeconds)
                                                .putExtra(BatchProcessingService.EXTRA_POST_ROLL, settings.postRollSeconds)
                                                .putExtra(BatchProcessingService.EXTRA_SOURCE_NAME, sanitizeVideoName(sourceName))
                                                .putExtra(BatchProcessingService.EXTRA_EXPORT_MODE, settings.exportMode.name)
                                                .putExtra(BatchProcessingService.EXTRA_DELETE_ORIGINAL, settings.deleteOriginalAfterExport)
                                            BatchStateRepository.update(BatchUiState("Starting batch…", 0, batch.clips.size, isRunning = true))
                                            try { ContextCompat.startForegroundService(this@MainActivity, service) }
                                            catch (failure: Exception) {
                                                message = failure.stackTraceToString()
                                                BatchStateRepository.update(BatchUiState("Could not start batch", total = batch.clips.size, errors = message.lines().takeLast(80)))
                                            }
                                        }
                                    },
                                    enabled = parsed.isSuccess && clips.isNotEmpty() && !status.isRunning,
                                    modifier = Modifier.weight(1.2f).height(52.dp),
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = black, disabledContainerColor = hairline, disabledContentColor = tertiary)
                                ) { Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Start Batch", maxLines = 1) }
                            }
                            if (message.isNotBlank()) Text(message, color = Color(0xFFF87171), fontSize = 11.sp)
                            TextButton(onClick = { page = Page.QUEUE }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Text("Review ${clips.size} queued clips", color = tint)
                                Icon(Icons.Default.ArrowForward, null, tint = tint)
                            }
                        }
                        Page.QUEUE -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("CLIP QUEUE", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                            OutlinedTextField(
                                value = queue, onValueChange = { queue = it }, modifier = Modifier.fillMaxWidth().weight(1f).background(surface, RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp),
                                placeholder = { Text("local | 00:12-00:18 | MUTE\nlocal | 01:02-01:08 | KEEP") },
                                minLines = 5,
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = tint, unfocusedBorderColor = hairline, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    queue = cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                                }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.ContentPaste, null); Text("Paste") }
                                OutlinedButton(onClick = { picker.launch(arrayOf("video/*")) }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.VideoFile, null); Text("Pick source") }
                            }
                            parsed.exceptionOrNull()?.message?.let { Text(it, color = Color(0xFFF87171), fontSize = 11.sp) }
                            warnings.forEach { Text("! $it", color = Color(0xFFFBBF24), fontSize = 11.sp) }
                            if (localDurationMillis > 0L) {
                                val localClips = clips.filter { it.videoId == BatchParser.LOCAL_SOURCE_KEY }
                                validateClipsAgainstDuration(localClips, mapOf(BatchParser.LOCAL_SOURCE_KEY to localDurationMillis)).skipped.forEach {
                                    Text("! Line ${it.lineNumber}: ${it.reason}", color = Color(0xFFFBBF24), fontSize = 11.sp)
                                }
                            }
                            status.warnings.forEach { Text("! $it", color = Color(0xFFFBBF24), fontSize = 11.sp) }
                            status.skippedSummary?.let { Text(it, color = Color(0xFFF87171), fontSize = 11.sp) }
                            Text("${clips.size} clips · tap a row to preview and adjust", color = tint, fontSize = 12.sp)
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(clips, key = { it.lineNumber }) { clip ->
                                    Row(
                                        Modifier.fillMaxWidth().background(surface, RoundedCornerShape(14.dp)).border(1.dp, hairline, RoundedCornerShape(14.dp)).clickable { previewClip = clip }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("LINE ${clip.lineNumber}", color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                                            Text("${clock(clip.startSeconds)} – ${clock(clip.endSeconds)}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                                            Text("${clip.audio.name} · ${clip.endSeconds - clip.startSeconds}s", color = muted, fontSize = 12.sp)
                                        }
                                        Icon(Icons.Default.ChevronRight, null, tint = tint)
                                    }
                                }
                            }
                        }
                        Page.SETTINGS -> Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("OUTPUT & STORAGE", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                            ExportMode.entries.forEach { mode ->
                                Row(Modifier.fillMaxWidth().border(1.dp, if (settings.exportMode == mode) tint else hairline, RoundedCornerShape(12.dp)).clickable { saveSettings(settings.copy(exportMode = mode)) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(settings.exportMode == mode, onClick = { saveSettings(settings.copy(exportMode = mode)) }, colors = RadioButtonDefaults.colors(selectedColor = tint))
                                    Text(mode.label, color = Color.White, fontSize = 13.sp)
                                }
                            }
                            HorizontalDivider(color = hairline)
                            SettingSwitch("Auto-delete original", "Ask only after all exports are verified", settings.deleteOriginalAfterExport, tint) { saveSettings(settings.copy(deleteOriginalAfterExport = it)) }
                            HorizontalDivider(color = hairline)
                            Text("APPEARANCE", color = muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                            AspectRatio.values().forEach { ratio ->
                                Row(Modifier.fillMaxWidth().clickable { saveSettings(settings.copy(aspectRatio = ratio)) }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(settings.aspectRatio == ratio, onClick = { saveSettings(settings.copy(aspectRatio = ratio)) }, colors = RadioButtonDefaults.colors(selectedColor = tint))
                                    Text(ratio.label, color = Color.White, fontSize = 13.sp)
                                }
                            }
                            HorizontalDivider(color = hairline)
                            Text("PRE-ROLL", color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            BufferOptions(settings.preRollSeconds, tint) { saveSettings(settings.copy(preRollSeconds = it)) }
                            Text("POST-ROLL", color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            BufferOptions(settings.postRollSeconds, tint) { saveSettings(settings.copy(postRollSeconds = it)) }
                            HorizontalDivider(color = hairline)
                            SettingSwitch("Keep screen awake", "Only while a batch is running", settings.keepScreenAwake, tint) { saveSettings(settings.copy(keepScreenAwake = it)) }
                        }
                    }
                }
            }
        }

        previewClip?.let { clip ->
            FramePreviewDialog(clip, sourceUri, tint, onClose = { previewClip = null }) { start, end ->
                queue = updateQueueRange(queue, clip.lineNumber, start, end)
                previewClip = null
            }
        }
        if (showLog) AlertDialog(
            onDismissRequest = { showLog = false }, title = { Text("Batch log") },
            text = { Text((status.errors + message.lines()).filter { it.isNotBlank() }.takeLast(100).joinToString("\n").ifBlank { status.message }) },
            confirmButton = { TextButton(onClick = { showLog = false }) { Text("Close") } },
            dismissButton = { TextButton(onClick = {
                val text = (status.errors + message.lines()).joinToString("\n")
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Splix log", text))
            }) { Text("Copy") } }
        )
        if (askDelete) AlertDialog(
            onDismissRequest = { askDelete = false; BatchStateRepository.update(status.copy(sourceDeleteUri = null, message = "Export verified; original kept")) },
            title = { Text("Delete original video?") },
            text = { Text("All clips have been exported and verified. Delete the selected source video? This cannot be undone.") },
            confirmButton = { TextButton(onClick = {
                askDelete = false
                val uri = status.sourceDeleteUri?.let(Uri::parse) ?: return@TextButton
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        val request = MediaStore.createDeleteRequest(contentResolver, listOf(uri))
                        deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    } else {
                        contentResolver.delete(uri, null, null)
                        BatchStateRepository.update(status.copy(sourceDeleteUri = null, message = "Original video deleted"))
                    }
                } catch (recoverable: RecoverableSecurityException) {
                    if (Build.VERSION.SDK_INT >= 29) deleteLauncher.launch(IntentSenderRequest.Builder(recoverable.userAction.actionIntent.intentSender).build())
                    else BatchStateRepository.update(status.copy(sourceDeleteUri = null, message = "Export verified; original kept"))
                } catch (failure: Exception) {
                    BatchStateRepository.update(status.copy(sourceDeleteUri = null, message = "Export verified; original kept", errors = (status.errors + failure.stackTraceToString().lines()).takeLast(120)))
                }
            }) { Text("Delete original") } },
            dismissButton = { TextButton(onClick = { askDelete = false; BatchStateRepository.update(status.copy(sourceDeleteUri = null, message = "Export verified; original kept")) }) { Text("Keep original") } }
        )
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0).orEmpty() else ""
        }.orEmpty().ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "Selected video" }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, tint: Color, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp)
            Text(detail, color = muted, fontSize = 10.sp)
        }
        Switch(checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = tint, checkedThumbColor = black, uncheckedTrackColor = Color(0xFF252C33), uncheckedThumbColor = muted, uncheckedBorderColor = hairline))
    }
}

@Composable
private fun BufferOptions(value: Int, tint: Color, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (0..2).forEach { n ->
            FilterChip(selected = value == n, onClick = { onChange(n) }, label = { Text("+${n}s") }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = tint, selectedLabelColor = black, labelColor = Color.White, selectedLeadingIconContentColor = black))
        }
    }
}

@Composable
private fun FramePreviewDialog(clip: ClipSpec, uri: Uri?, tint: Color, onClose: () -> Unit, onApply: (Long, Long) -> Unit) {
    val context = LocalContext.current
    var start by remember(clip.lineNumber) { mutableFloatStateOf(clip.startSeconds.toFloat()) }
    var end by remember(clip.lineNumber) { mutableFloatStateOf(clip.endSeconds.toFloat()) }
    var seek by remember(clip.lineNumber) { mutableFloatStateOf(clip.startSeconds.toFloat()) }
    var duration by remember(clip.lineNumber) { mutableFloatStateOf(maxOf(clip.endSeconds.toFloat(), 1f)) }
    var frame by remember(clip.lineNumber) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri, seek) {
        val source = uri ?: return@LaunchedEffect
        val result = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, source)
                val millis = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                Pair(millis, retriever.getFrameAtTime((seek * 1_000_000L).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
            } catch (_: Exception) { Pair(0L, null) } finally { retriever.release() }
        }
        if (result.first > 0L) duration = (result.first / 1000L).toFloat()
        frame = result.second
    }
    AlertDialog(
        onDismissRequest = onClose, title = { Text("Line ${clip.lineNumber} frame preview") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (frame != null) Image(frame!!.asImageBitmap(), null, Modifier.fillMaxWidth().height(170.dp))
                else Box(Modifier.fillMaxWidth().height(120.dp).background(surface), contentAlignment = Alignment.Center) { Text("Local source frame unavailable", color = muted) }
                Text("Scrub · ${clock(seek.toLong())}", color = muted, fontSize = 11.sp)
                Slider(seek.coerceIn(0f, duration), { seek = it }, valueRange = 0f..duration.coerceAtLeast(1f))
                Text("Start · ${clock(start.toLong())}", color = Color.White)
                Slider(start.coerceIn(0f, (duration - 1f).coerceAtLeast(0f)), { start = it; seek = it }, valueRange = 0f..(duration - 1f).coerceAtLeast(0f))
                Text("End · ${clock(end.toLong())}", color = Color.White)
                val low = (start + 1f).coerceAtMost(duration)
                Slider(end.coerceIn(low, duration.coerceAtLeast(low)), { end = it; seek = it }, valueRange = low..duration.coerceAtLeast(low))
            }
        },
        confirmButton = { TextButton(onClick = { onApply(start.toLong().coerceAtLeast(0), end.toLong().coerceAtLeast(start.toLong() + 1)) }) { Text("Apply range", color = tint) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

private fun clock(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun updateQueueRange(text: String, lineNumber: Int, start: Long, end: Long): String {
    val lines = text.lines().toMutableList()
    val index = lineNumber - 1
    if (index !in lines.indices) return text
    val range = Regex("(\\d{1,2}:\\d{2}(?::\\d{2})?)[-–](\\d{1,2}:\\d{2}(?::\\d{2})?)")
    lines[index] = range.replaceFirst(lines[index], "${clock(start)}-${clock(end)}")
    return lines.joinToString("\n")
}
