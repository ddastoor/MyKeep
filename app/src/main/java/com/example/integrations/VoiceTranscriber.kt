package com.example.integrations

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Turns a recorded voice note into text so it can be searched. The audio file is decoded to
 * raw PCM and handed to Android's speech recognizer (on-device when the phone has it), which
 * can read from a file on Android 13 and newer.
 */
object VoiceTranscriber {

    sealed class Outcome {
        data class Text(val transcript: String) : Outcome()
        data class Unavailable(val reason: String) : Outcome()
    }

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isRecognitionAvailable(context)

    suspend fun transcribe(context: Context, audioFile: File, durationMs: Long): Outcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return Outcome.Unavailable("Transcribing recordings needs Android 13 or newer.")
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            return Outcome.Unavailable("This phone has no speech recognizer.")
        }
        if (!audioFile.exists()) return Outcome.Unavailable("The recording file is missing.")
        val pcm = File(context.cacheDir, "transcribe_${audioFile.nameWithoutExtension}.pcm")
        return try {
            val format = withContext(Dispatchers.IO) { decodeToPcm(audioFile, pcm) }
                ?: return Outcome.Unavailable("Couldn't read the recording.")
            val timeout = durationMs.coerceAtLeast(10_000L) * 2 + 30_000L
            val text = withTimeoutOrNull(timeout) {
                withContext(Dispatchers.Main) { recognize(context, pcm, format) }
            }
            when {
                text == null -> Outcome.Unavailable("Transcription took too long.")
                text.isBlank() -> Outcome.Unavailable("No speech was recognized in this recording.")
                else -> Outcome.Text(text)
            }
        } finally {
            pcm.delete()
        }
    }

    private data class PcmFormat(val sampleRate: Int, val channels: Int)

    /** Decodes AAC/MP4 (or any format MediaCodec handles) to 16-bit PCM. */
    private fun decodeToPcm(input: File, output: File): PcmFormat? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            var sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(inFormat, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            output.outputStream().buffered().use { out ->
                while (true) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        outIndex >= 0 -> {
                            if (info.size > 0) {
                                val buffer = codec.getOutputBuffer(outIndex)!!
                                val bytes = ByteArray(info.size)
                                buffer.position(info.offset)
                                buffer.get(bytes)
                                out.write(bytes)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            }
            return PcmFormat(sampleRate, channels)
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun recognize(context: Context, pcm: File, format: PcmFormat): String =
        suspendCancellableCoroutine { cont ->
            val recognizer = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            val fd = ParcelFileDescriptor.open(pcm, ParcelFileDescriptor.MODE_READ_ONLY)
            val segments = StringBuilder()
            var finished = false

            fun finish() {
                if (finished) return
                finished = true
                runCatching { recognizer.destroy() }
                runCatching { fd.close() }
                if (cont.isActive) cont.resume(segments.toString().trim())
            }

            fun addResult(bundle: Bundle?) {
                val best = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!best.isNullOrBlank()) {
                    if (segments.isNotEmpty()) segments.append(' ')
                    segments.append(best.trim())
                }
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onSegmentResults(segmentResults: Bundle) = addResult(segmentResults)
                override fun onEndOfSegmentedSession() = finish()
                override fun onResults(results: Bundle?) {
                    addResult(results)
                    finish()
                }
                override fun onError(error: Int) = finish()
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, fd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, format.sampleRate)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, format.channels)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            cont.invokeOnCancellation {
                runCatching { recognizer.cancel() }
                runCatching { recognizer.destroy() }
                runCatching { fd.close() }
            }
            recognizer.startListening(intent)
        }
}
