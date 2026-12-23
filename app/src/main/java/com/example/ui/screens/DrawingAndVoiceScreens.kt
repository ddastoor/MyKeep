@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui.screens

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.FlowRow
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Paint
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

data class DrawStroke(
    val points: List<Offset>,
    val color: Color,
    val widthPx: Float,
)

private val InkPalette = listOf(
    Color(0xFF1F1D1A), // Editorial Ink
    Color(0xFFC2593F), // Terracotta
    Color(0xFF3E6B5C), // Forest Sage
    Color(0xFFB5852A), // Warm Ochre
    Color(0xFF3A5A8C), // Ink Blue
    Color(0xFFFFFDF9), // Eraser Paper
)

/** What a screen reader says for each [InkPalette] swatch. */
private val InkNames = listOf("Black ink", "Terracotta ink", "Green ink", "Ochre ink", "Blue ink", "Eraser")

@Composable
fun DrawingCanvasScreen(
    noteId: String,
    viewModel: MyKeepViewModel,
    onDone: () -> Unit,
    /** Leaving without saving (back arrow or system back). Defaults to [onDone]. */
    onCancel: () -> Unit = onDone,
    /** Optional secondary action (from Home in New-note mode) to attach this sketch to an existing note instead. */
    onSaveToExisting: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strokes = remember { mutableStateListOf<DrawStroke>() }
    var currentPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var selectedColor by remember { mutableStateOf(InkPalette.first()) }
    var strokeWidth by remember { mutableFloatStateOf(8f) }
    var canvasSize by remember { mutableStateOf(IntSize(900, 900)) }

    suspend fun saveSketchAttachment() {
        val file = renderStrokesToPng(
            context = context,
            width = canvasSize.width.coerceAtLeast(600),
            height = canvasSize.height.coerceAtLeast(600),
            strokes = strokes.toList(),
        )
        viewModel.repository.addAttachment(
            AttachmentEntity(
                noteId = noteId,
                type = AttachmentType.DRAWING,
                localPath = file.absolutePath,
                caption = "Sketch (${strokes.size} strokes)",
                mimeType = "image/png",
            ),
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onCancel, modifier = Modifier.testTag("drawing_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel drawing")
                }
                Text(
                    "Sketch",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.testTag("drawing_undo_button"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo stroke")
                }
                IconButton(
                    onClick = { strokes.clear() },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.testTag("drawing_clear_button"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Clear canvas")
                }
                Button(
                    onClick = {
                        scope.launch {
                            saveSketchAttachment()
                            viewModel.emitMessage("Sketch attached to note")
                            onDone()
                        }
                    },
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .testTag("drawing_save_button"),
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save")
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onSaveToExisting != null) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    saveSketchAttachment()
                                    onSaveToExisting()
                                }
                            },
                            enabled = strokes.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().testTag("drawing_save_existing_button"),
                        ) {
                            Text("Add to existing note…")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InkPalette.forEachIndexed { idx, color ->
                            val isSelected = selectedColor == color
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(
                                        width = if (isSelected) 3.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        shape = CircleShape,
                                    )
                                    .selectable(selected = isSelected, role = androidx.compose.ui.semantics.Role.RadioButton) { selectedColor = color }
                                    .semantics { contentDescription = InkNames.getOrElse(idx) { "Ink ${idx + 1}" } }
                                    .testTag("ink_color_$idx"),
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Brush: ${strokeWidth.toInt()}px", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = strokeWidth,
                            onValueChange = { strokeWidth = it },
                            valueRange = 3f..28f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFFFFFDF9))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
                .onSizeChanged { canvasSize = it }
                .testTag("drawing_canvas_area")
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(selectedColor, strokeWidth) {
                        detectDragGestures(
                            onDragStart = { start ->
                                currentPoints = listOf(start)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                currentPoints = currentPoints + change.position
                            },
                            onDragEnd = {
                                if (currentPoints.isNotEmpty()) {
                                    strokes.add(DrawStroke(currentPoints, selectedColor, strokeWidth))
                                    currentPoints = emptyList()
                                }
                            },
                            onDragCancel = {
                                currentPoints = emptyList()
                            }
                        )
                    }
            ) {
                strokes.forEach { stroke ->
                    drawStrokePath(stroke)
                }
                if (currentPoints.isNotEmpty()) {
                    drawStrokePath(DrawStroke(currentPoints, selectedColor, strokeWidth))
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStrokePath(stroke: DrawStroke) {
    if (stroke.points.size == 1) {
        drawCircle(color = stroke.color, radius = stroke.widthPx / 2f, center = stroke.points.first())
        return
    }
    val path = Path().apply {
        moveTo(stroke.points.first().x, stroke.points.first().y)
        for (i in 1 until stroke.points.size) {
            lineTo(stroke.points[i].x, stroke.points[i].y)
        }
    }
    drawPath(
        path = path,
        color = stroke.color,
        style = Stroke(width = stroke.widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

private suspend fun renderStrokesToPng(
    context: android.content.Context,
    width: Int,
    height: Int,
    strokes: List<DrawStroke>,
): File = withContext(Dispatchers.IO) {
    val srcW = width.coerceAtLeast(300)
    val srcH = height.coerceAtLeast(300)
    val scale = minOf(1f, 800f / maxOf(srcW, srcH).toFloat())
    val outW = (srcW * scale).toInt().coerceAtLeast(1)
    val outH = (srcH * scale).toInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(0xFFFFFDF9.toInt())
    canvas.scale(scale, scale)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    strokes.forEach { stroke ->
        paint.color = stroke.color.toArgb()
        paint.strokeWidth = stroke.widthPx
        if (stroke.points.size == 1) {
            canvas.drawPoint(stroke.points.first().x, stroke.points.first().y, paint)
        } else if (stroke.points.size > 1) {
            val path = android.graphics.Path()
            path.moveTo(stroke.points.first().x, stroke.points.first().y)
            for (i in 1 until stroke.points.size) {
                path.lineTo(stroke.points[i].x, stroke.points[i].y)
            }
            canvas.drawPath(path, paint)
        }
    }
    val dir = File(context.filesDir, "attachments").apply { mkdirs() }
    val outFile = File(dir, "drawing_${UUID.randomUUID().toString().take(8)}.png")
    outFile.outputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
    }
    bitmap.recycle()
    outFile
}

@Composable
fun VoiceNoteScreen(
    noteId: String,
    viewModel: MyKeepViewModel,
    onDone: () -> Unit,
    /** Leaving without attaching anything (back arrow or system back). Defaults to [onDone]. */
    onCancel: () -> Unit = onDone,
    /** Optional secondary action (from Home in New-note mode) to attach this voice note to an existing note instead. */
    onSaveToExisting: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var transcript by remember { mutableStateOf("") }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    var recordedReadyFile by remember { mutableStateOf<File?>(null) }
    var statusMessage by remember { mutableStateOf("Tap Record to capture audio or dictate speech into this note.") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        statusMessage = if (granted) "Microphone ready." else "Microphone permission is required to record voice notes."
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            val start = System.currentTimeMillis()
            while (isRecording) {
                elapsedMs = System.currentTimeMillis() - start
                delay(200L)
            }
        }
    }

    fun stopRecording(discardIfTooShort: Boolean = true): Boolean {
        val activeRecorder = recorder
        var stoppedOk = true
        if (activeRecorder != null) {
            stoppedOk = runCatching { activeRecorder.stop() }.isSuccess
            runCatching { activeRecorder.release() }
            recorder = null
        }
        runCatching { speechRecognizer?.stopListening() }
        isRecording = false
        val f = recordedFile
        if (activeRecorder != null && f != null) {
            if (!stoppedOk || !f.isFile || f.length() == 0L) {
                if (discardIfTooShort) runCatching { f.delete() }
                recordedFile = null
                recordedReadyFile = null
                return false
            }
            recordedReadyFile = f
        }
        return true
    }

    DisposableEffect(Unit) {
        onDispose {
            com.example.ui.components.VoicePlaybackCoordinator.stopAll()
            stopRecording(discardIfTooShort = false)
            runCatching { speechRecognizer?.destroy() }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    com.example.ui.components.VoicePlaybackCoordinator.stopAll()
                    stopRecording()
                    onCancel()
                }, modifier = Modifier.testTag("voice_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Voice note and dictation", style = MaterialTheme.typography.headlineSmall)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        if (isRecording) Icons.Default.GraphicEq else Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = if (isRecording) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = String.format(Locale.US, "%02d:%02d", (elapsedMs / 1000) / 60, (elapsedMs / 1000) % 60),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    return@Button
                                }
                                if (isRecording) {
                                    val saved = stopRecording()
                                    statusMessage = if (saved) {
                                        "Recording stopped. Listen back below, then attach."
                                    } else {
                                        "Recording was too short. Try recording for at least a second."
                                    }
                                } else {
                                    com.example.ui.components.VoicePlaybackCoordinator.stopAll()
                                    recordedReadyFile?.let { runCatching { it.delete() } }
                                    recordedReadyFile = null
                                    val dir = File(context.filesDir, "attachments").apply { mkdirs() }
                                    val outFile = File(dir, "voice_${UUID.randomUUID().toString().take(8)}.m4a")
                                    recordedFile = outFile
                                    runCatching {
                                        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                            MediaRecorder(context)
                                        } else {
                                            @Suppress("DEPRECATION")
                                            MediaRecorder()
                                        }
                                        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
                                        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                                        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                                        mr.setAudioChannels(1)
                                        mr.setAudioSamplingRate(44100)
                                        mr.setAudioEncodingBitRate(128000)
                                        mr.setOutputFile(outFile.absolutePath)
                                        mr.prepare()
                                        mr.start()
                                        recorder = mr
                                        elapsedMs = 0L
                                        isRecording = true
                                        statusMessage = "Recording audio…"
                                    }.onFailure { err ->
                                        runCatching { outFile.delete() }
                                        recordedFile = null
                                        statusMessage = "Audio hardware unavailable (${err.localizedMessage}); you can still type or dictate below."
                                    }
                                }
                            },
                            modifier = Modifier.testTag("voice_record_toggle_button"),
                        ) {
                            Icon(if (isRecording) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isRecording) "Stop Recording" else "Record Audio")
                        }

                        OutlinedButton(
                            onClick = {
                                if (!hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    return@OutlinedButton
                                }
                                if (SpeechRecognizer.isRecognitionAvailable(context)) {
                                    val sr = SpeechRecognizer.createSpeechRecognizer(context)
                                    speechRecognizer = sr
                                    sr.setRecognitionListener(object : RecognitionListener {
                                        override fun onResults(results: Bundle?) {
                                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                            val spoken = matches?.firstOrNull().orEmpty()
                                            if (spoken.isNotBlank()) {
                                                transcript = if (transcript.isBlank()) spoken else "$transcript $spoken"
                                            }
                                            statusMessage = "Speech transcribed."
                                        }
                                        override fun onError(error: Int) { statusMessage = "Dictation ended (code $error)." }
                                        override fun onReadyForSpeech(params: Bundle?) { statusMessage = "Listening for speech…" }
                                        override fun onBeginningOfSpeech() {}
                                        override fun onRmsChanged(rmsdB: Float) {}
                                        override fun onBufferReceived(buffer: ByteArray?) {}
                                        override fun onEndOfSpeech() {}
                                        override fun onPartialResults(partialResults: Bundle?) {}
                                        override fun onEvent(eventType: Int, params: Bundle?) {}
                                    })
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    }
                                    sr.startListening(intent)
                                } else {
                                    statusMessage = "On-device SpeechRecognizer unavailable; type notes below."
                                }
                            },
                            modifier = Modifier.testTag("voice_dictate_button"),
                        ) {
                            Text("Dictate")
                        }
                    }
                }
            }

            if (!isRecording) {
                recordedReadyFile?.takeIf { it.isFile && it.length() > 0L }?.let { previewFile ->
                    com.example.ui.components.VoiceAttachmentPlayer(
                        attachment = AttachmentEntity(
                            id = "preview",
                            noteId = noteId,
                            type = AttachmentType.VOICE,
                            localPath = previewFile.absolutePath,
                            caption = "Preview recording",
                            mimeType = "audio/mp4",
                            durationMs = elapsedMs,
                        ),
                    )
                }
            }

            OutlinedTextField(
                value = transcript,
                onValueChange = { transcript = it },
                placeholder = { Text("Transcript (added to the note)") },
                minLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_transcript_input"),
            )

            suspend fun persistVoiceCapture(): Boolean {
                val current = viewModel.repository.getNoteOnce(noteId)
                var wroteAnything = false
                if (current != null && transcript.isNotBlank()) {
                    val res = com.example.domain.CaptureAppend.appendText(current, transcript)
                    viewModel.repository.saveNoteEdits(
                        current.note.copy(body = res.body),
                        res.checklist,
                        recordVersion = true,
                        versionLabel = "Added voice transcript",
                    )
                    wroteAnything = true
                }
                val file = recordedReadyFile ?: recordedFile
                if (file != null && file.isFile && file.length() > 0L) {
                    val attachment = AttachmentEntity(
                        noteId = noteId,
                        type = AttachmentType.VOICE,
                        localPath = file.absolutePath,
                        caption = transcript.take(40).ifBlank { "Voice Recording" },
                        mimeType = "audio/mp4",
                        durationMs = elapsedMs,
                        transcript = transcript.trim(),
                    )
                    viewModel.repository.addAttachment(attachment)
                    wroteAnything = true
                    // Nothing was dictated: transcribe the recording itself so search can find it.
                    if (transcript.isBlank() && viewModel.canTranscribeRecordings()) {
                        viewModel.transcribeVoiceAttachment(attachment, quiet = true)
                    }
                }
                return wroteAnything
            }

            val hasValidRecording = recordedReadyFile?.let { it.isFile && it.length() > 0L } == true
            val canSaveVoice = transcript.isNotBlank() || hasValidRecording || isRecording
            Button(
                onClick = {
                    com.example.ui.components.VoicePlaybackCoordinator.stopAll()
                    val stoppedOk = stopRecording()
                    if (!stoppedOk && transcript.isBlank()) {
                        statusMessage = "Recording was too short. Try recording for at least a second."
                        return@Button
                    }
                    scope.launch {
                        if (persistVoiceCapture()) {
                            viewModel.emitMessage("Voice note saved")
                            onDone()
                        } else {
                            statusMessage = "Nothing to attach yet. Record audio or enter a transcript."
                        }
                    }
                },
                enabled = canSaveVoice,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_save_button"),
            ) {
                Text("Attach voice note")
            }
            if (onSaveToExisting != null) {
                OutlinedButton(
                    onClick = {
                        com.example.ui.components.VoicePlaybackCoordinator.stopAll()
                        val stoppedOk = stopRecording()
                        if (!stoppedOk && transcript.isBlank()) {
                            statusMessage = "Recording was too short. Try recording for at least a second."
                            return@OutlinedButton
                        }
                        scope.launch {
                            if (persistVoiceCapture()) {
                                onSaveToExisting()
                            } else {
                                statusMessage = "Nothing to attach yet. Record audio or enter a transcript."
                            }
                        }
                    },
                    enabled = canSaveVoice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_save_existing_button"),
                ) {
                    Text("Add to existing note…")
                }
            }
        }
    }
}
