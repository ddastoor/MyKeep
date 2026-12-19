package com.example.integrations

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reads a note aloud with Android's text-to-speech, piece by piece (see
 * [com.example.domain.ReadAloud.chunks]). Pause stops at the current piece and Resume carries on
 * from there, since Android TTS has no real pause.
 */
class ReadAloudPlayer(context: Context) {
    enum class State { IDLE, PREPARING, PLAYING, PAUSED }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()
    private val _rate = MutableStateFlow(1f)
    val rate: StateFlow<Float> = _rate.asStateFlow()

    private var chunks: List<String> = emptyList()
    private var index = 0
    private var ready = false
    private var pendingStart = false
    var onError: ((String) -> Unit)? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) {
            _state.value = State.IDLE
            onError?.invoke("Text-to-speech isn't available on this phone")
        } else if (pendingStart) {
            pendingStart = false
            speakFrom(index)
        }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                utteranceId?.toIntOrNull()?.let { index = it }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId?.toIntOrNull() == chunks.lastIndex && _state.value == State.PLAYING) _state.value = State.IDLE
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId?.toIntOrNull() == chunks.lastIndex) _state.value = State.IDLE
            }
        })
    }

    fun start(pieces: List<String>) {
        if (pieces.isEmpty()) {
            onError?.invoke("Nothing to read in this note")
            return
        }
        chunks = pieces
        index = 0
        if (ready) speakFrom(0) else { pendingStart = true; _state.value = State.PREPARING }
    }

    private fun speakFrom(from: Int) {
        tts.stop()
        tts.setSpeechRate(_rate.value)
        chunks.drop(from).forEachIndexed { i, text ->
            tts.speak(text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, (from + i).toString())
        }
        _state.value = State.PLAYING
    }

    fun pause() {
        tts.stop()
        _state.value = State.PAUSED
    }

    fun resume() {
        if (ready) speakFrom(index) else pendingStart = true
    }

    fun stop() {
        pendingStart = false
        tts.stop()
        _state.value = State.IDLE
    }

    fun cycleRate() {
        val rates = listOf(1f, 1.25f, 1.5f, 0.85f)
        _rate.value = rates[(rates.indexOf(_rate.value) + 1) % rates.size]
        if (_state.value == State.PLAYING) speakFrom(index)
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
