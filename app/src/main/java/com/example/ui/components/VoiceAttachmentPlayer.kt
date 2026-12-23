package com.example.ui.components

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AttachmentEntity
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

/**
 * Ensures at most one voice clip plays at a time across the app (note cards or recording preview).
 */
object VoicePlaybackCoordinator {
    private val lock = Any()
    private var activeId: String? = null
    private var activePause: (() -> Unit)? = null

    fun claim(id: String, pauseSelf: () -> Unit) {
        val previous = synchronized(lock) {
            val prev = if (activeId != null && activeId != id) activePause else null
            activeId = id
            activePause = pauseSelf
            prev
        }
        previous?.invoke()
    }

    fun release(id: String) {
        synchronized(lock) {
            if (activeId == id) {
                activeId = null
                activePause = null
            }
        }
    }

    fun stopAll() {
        val previous = synchronized(lock) {
            val prev = activePause
            activeId = null
            activePause = null
            prev
        }
        previous?.invoke()
    }
}

/** Injectable playback engine so Android MediaPlayer can be swapped with a deterministic fake in tests. */
interface VoicePlayerEngine {
    val isPlaying: Boolean
    val currentPositionMs: Long
    val durationMs: Long

    fun prepare(
        path: String,
        onPrepared: (durationMs: Long) -> Unit,
        onCompletion: () -> Unit,
        onError: (String) -> Unit,
    )

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun release()
}

class AndroidVoicePlayerEngine : VoicePlayerEngine {
    private var player: MediaPlayer? = null
    private var prepared = false
    private var desiredSpeed = 1f
    private var cachedDurationMs = 0L

    override val isPlaying: Boolean
        get() = runCatching { prepared && (player?.isPlaying == true) }.getOrDefault(false)

    override val currentPositionMs: Long
        get() = runCatching { if (prepared) player?.currentPosition?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L }.getOrDefault(0L)

    override val durationMs: Long
        get() = cachedDurationMs

    override fun prepare(
        path: String,
        onPrepared: (durationMs: Long) -> Unit,
        onCompletion: () -> Unit,
        onError: (String) -> Unit,
    ) {
        release()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(path)
                setOnPreparedListener { ready ->
                    prepared = true
                    cachedDurationMs = ready.duration.toLong().coerceAtLeast(0L)
                    onPrepared(cachedDurationMs)
                }
                setOnCompletionListener {
                    onCompletion()
                }
                setOnErrorListener { _, _, _ ->
                    release()
                    onError("Couldn't play this audio clip.")
                    true
                }
                prepareAsync()
            }
            player = mp
        } catch (_: Exception) {
            release()
            onError("Couldn't play this audio clip.")
        }
    }

    override fun play() {
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            mp.start()
            applySpeedIfSupported(mp, desiredSpeed)
        }
    }

    override fun pause() {
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            if (mp.isPlaying) mp.pause()
        }
    }

    override fun seekTo(positionMs: Long) {
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            val clamped = positionMs.coerceIn(0L, cachedDurationMs.coerceAtLeast(0L))
            mp.seekTo(clamped.toInt())
        }
    }

    override fun setSpeed(speed: Float) {
        desiredSpeed = speed
        val mp = player ?: return
        // Only apply playbackParams while playing: on some Android versions calling setPlaybackParams
        // while paused auto-starts MediaPlayer unexpectedly.
        if (prepared && isPlaying) {
            applySpeedIfSupported(mp, speed)
        }
    }

    private fun applySpeedIfSupported(mp: MediaPlayer, speed: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = mp.playbackParams
                if (params.speed != speed) {
                    params.speed = speed
                    mp.playbackParams = params
                }
            }
        }
    }

    override fun release() {
        prepared = false
        cachedDurationMs = 0L
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }
}

val LocalVoicePlayerFactory = compositionLocalOf<() -> VoicePlayerEngine> { { AndroidVoicePlayerEngine() } }

internal val VOICE_PLAYBACK_SPEEDS = listOf(1f, 1.5f, 2f)

internal fun nextVoicePlaybackSpeed(current: Float): Float {
    val idx = VOICE_PLAYBACK_SPEEDS.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
    return VOICE_PLAYBACK_SPEEDS[(idx + 1) % VOICE_PLAYBACK_SPEEDS.size]
}

internal fun formatVoiceSpeed(speed: Float): String = when {
    kotlin.math.abs(speed - 1f) < 0.05f -> "1×"
    kotlin.math.abs(speed - 1.5f) < 0.05f -> "1.5×"
    else -> "2×"
}

internal fun formatVoiceClock(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    return String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L)
}

/**
 * Inline audio player for voice attachments (used in both NoteDetailScreen and VoiceNoteScreen preview):
 * Play/Pause, seek bar, elapsed/total clock, 1×/1.5×/2× playback speed, and single-active coordination.
 */
@Composable
fun VoiceAttachmentPlayer(
    attachment: AttachmentEntity,
    modifier: Modifier = Modifier,
    canDelete: Boolean = false,
    onDelete: (() -> Unit)? = null,
    isTranscribing: Boolean = false,
    canTranscribe: Boolean = false,
    onTranscribe: (() -> Unit)? = null,
) {
    val engineFactory = LocalVoicePlayerFactory.current
    val playerKey = remember(attachment.id, attachment.localPath) { "${attachment.id}:${attachment.localPath}" }
    val fileExists = remember(attachment.localPath) {
        attachment.localPath.isNotBlank() && File(attachment.localPath).let { it.isFile && it.length() > 0L }
    }

    var engine by remember(playerKey) { mutableStateOf<VoicePlayerEngine?>(null) }
    var isPrepared by remember(playerKey) { mutableStateOf(false) }
    var isPreparing by remember(playerKey) { mutableStateOf(false) }
    var isPlaying by remember(playerKey) { mutableStateOf(false) }
    var positionMs by remember(playerKey) { mutableLongStateOf(0L) }
    var durationMs by remember(playerKey) { mutableLongStateOf(attachment.durationMs.coerceAtLeast(0L)) }
    var speed by remember(playerKey) { mutableFloatStateOf(1f) }
    var isDragging by remember(playerKey) { mutableStateOf(false) }
    var dragFraction by remember(playerKey) { mutableFloatStateOf(0f) }
    var errorMessage by remember(playerKey) { mutableStateOf<String?>(null) }

    fun pauseLocal() {
        engine?.pause()
        isPlaying = false
        VoicePlaybackCoordinator.release(playerKey)
    }

    DisposableEffect(playerKey) {
        onDispose {
            VoicePlaybackCoordinator.release(playerKey)
            engine?.release()
            engine = null
        }
    }

    LaunchedEffect(playerKey, isPlaying, isDragging) {
        while (isPlaying) {
            val activeEngine = engine
            if (activeEngine != null && !isDragging) {
                positionMs = activeEngine.currentPositionMs
                if (activeEngine.durationMs > 0L) durationMs = activeEngine.durationMs
                if (!activeEngine.isPlaying) {
                    isPlaying = false
                    VoicePlaybackCoordinator.release(playerKey)
                    break
                }
            }
            delay(150L)
        }
    }

    fun startOrResume() {
        if (!fileExists) return
        errorMessage = null
        val existing = engine
        if (existing != null && isPrepared) {
            if (durationMs > 0L && positionMs >= durationMs) {
                existing.seekTo(0L)
                positionMs = 0L
            }
            VoicePlaybackCoordinator.claim(playerKey) { pauseLocal() }
            existing.setSpeed(speed)
            existing.play()
            isPlaying = true
            return
        }
        if (isPreparing) return
        isPreparing = true
        val created = engineFactory()
        engine = created
        VoicePlaybackCoordinator.claim(playerKey) { pauseLocal() }
        created.prepare(
            path = attachment.localPath,
            onPrepared = { dur ->
                isPreparing = false
                isPrepared = true
                if (dur > 0L) durationMs = dur
                created.setSpeed(speed)
                created.play()
                isPlaying = true
            },
            onCompletion = {
                isPlaying = false
                positionMs = 0L
                created.seekTo(0L)
                VoicePlaybackCoordinator.release(playerKey)
            },
            onError = { msg ->
                isPreparing = false
                isPrepared = false
                isPlaying = false
                errorMessage = msg
                VoicePlaybackCoordinator.release(playerKey)
            },
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .fillMaxWidth()
            .testTag("attachment_voice_${attachment.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                FilledTonalIconButton(
                    onClick = { if (isPlaying) pauseLocal() else startOrResume() },
                    enabled = fileExists,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("voice_play_button_${attachment.id}"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause voice note" else "Play voice note",
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.caption.ifBlank { "Voice Note" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when {
                        !fileExists -> Text(
                            text = "Audio not downloaded yet. It arrives with the next sync.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("voice_missing_${attachment.id}"),
                        )
                        errorMessage != null -> Text(
                            text = errorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("voice_error_${attachment.id}"),
                        )
                        else -> {
                            val displayPos = if (isDragging && durationMs > 0L) (dragFraction * durationMs).toLong() else positionMs
                            val clockText = if (durationMs > 0L) {
                                "${formatVoiceClock(displayPos)} / ${formatVoiceClock(durationMs)}"
                            } else {
                                formatVoiceClock(displayPos)
                            }
                            Text(
                                text = clockText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("voice_time_${attachment.id}"),
                            )
                        }
                    }
                }
                if (canDelete && onDelete != null) {
                    IconButton(
                        onClick = {
                            pauseLocal()
                            onDelete()
                        },
                        modifier = Modifier.testTag("voice_delete_button_${attachment.id}"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Delete voice note")
                    }
                }
            }

            if (fileExists && errorMessage == null) {
                val sliderValue = when {
                    isDragging -> dragFraction
                    durationMs > 0L -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    else -> 0f
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Slider(
                        value = sliderValue,
                        onValueChange = { frac ->
                            isDragging = true
                            dragFraction = frac.coerceIn(0f, 1f)
                        },
                        onValueChangeFinished = {
                            val targetMs = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
                            positionMs = targetMs
                            if (isPrepared) engine?.seekTo(targetMs)
                            isDragging = false
                        },
                        enabled = durationMs > 0L,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("voice_seek_slider_${attachment.id}"),
                    )
                    OutlinedButton(
                        onClick = {
                            val next = nextVoicePlaybackSpeed(speed)
                            speed = next
                            engine?.setSpeed(next)
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .testTag("voice_speed_button_${attachment.id}"),
                    ) {
                        Text(
                            text = formatVoiceSpeed(speed),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }

            when {
                isTranscribing -> Text(
                    "Transcribing…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                attachment.transcript.isNotBlank() && attachment.transcript != attachment.caption -> Text(
                    "“${attachment.transcript}”",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("voice_transcript_preview"),
                )
                attachment.transcript.isBlank() && canTranscribe && fileExists && onTranscribe != null -> TextButton(
                    onClick = onTranscribe,
                    modifier = Modifier.testTag("voice_transcribe_button"),
                ) { Text("Transcribe for search") }
            }
        }
    }
}
