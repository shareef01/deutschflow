package com.aus.deutschflow.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.aus.deutschflow.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TTSHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {

    // All engine, focus and utterance state belongs to the main looper. Framework
    // callbacks are posted even when they arrive on main: initialization can fail
    // synchronously, before the constructor returns the engine.
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0L
    private var ready = false
    private var initTimeout: Runnable? = null
    private var pendingText: String? = null
    private var dialectTag = DEFAULT_DIALECT

    private var nextUtteranceId = 0L
    private var currentUtteranceId: String? = null
    private var focusRequest: AudioFocusRequest? = null
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @MainThread
    fun dismissError() {
        _error.value = null
    }

    @MainThread
    fun setDialect(tag: String) {
        if (tag == dialectTag) return
        dialectTag = tag
        if (ready) engine?.let(::applyVoice)
    }

    @MainThread
    fun speak(text: String) {
        if (text.isBlank()) return
        dismissError()
        if (text.length > TextToSpeech.getMaxSpeechInputLength()) {
            _error.value = context.getString(R.string.tts_text_too_long)
            return
        }
        val current = engine
        when {
            current == null -> {
                pendingText = text
                initialize()
            }
            ready -> play(current, text)
            else -> pendingText = text
        }
    }

    private fun initialize() {
        val token = ++generation
        engine = TextToSpeech(context) { status ->
            main.post { onInitialized(token, status) }
        }
        val timeout = Runnable { onInitialized(token, TextToSpeech.ERROR) }
        initTimeout = timeout
        main.postDelayed(timeout, INIT_TIMEOUT_MS)
    }

    private fun onInitialized(token: Long, status: Int) {
        if (generation != token || ready) return
        val current = engine ?: return
        removeInitTimeout()
        val failure = when {
            status != TextToSpeech.SUCCESS -> R.string.tts_no_engine
            current.setLanguage(Locale.GERMAN) < TextToSpeech.LANG_AVAILABLE -> R.string.tts_no_german
            current.setAudioAttributes(speechAttributes) != TextToSpeech.SUCCESS -> R.string.tts_playback_failed
            current.setOnUtteranceProgressListener(progressListener) != TextToSpeech.SUCCESS ->
                R.string.tts_playback_failed
            else -> null
        }
        val text = pendingText
        pendingText = null
        if (failure != null) {
            shutdown()
            if (text != null) _error.value = context.getString(failure)
            return
        }
        applyVoice(current)
        ready = true
        text?.let { play(current, it) }
    }

    private fun applyVoice(current: TextToSpeech) {
        val chosen = chooseVoice(
            current.voices.orEmpty(),
            dialectTag,
            locale = { it.locale },
            needsNetwork = { it.isNetworkConnectionRequired }
        )
        if (chosen != null && current.setVoice(chosen) == TextToSpeech.SUCCESS) return
        // Preserve the configured engine's fallback when offline German is unavailable.
        if (current.setLanguage(Locale.forLanguageTag(dialectTag)) < TextToSpeech.LANG_AVAILABLE) {
            current.setLanguage(Locale.GERMAN)
        }
    }

    private fun play(current: TextToSpeech, text: String) {
        stop()
        val id = (++nextUtteranceId).toString()
        currentUtteranceId = id
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAttributes)
            .setOnAudioFocusChangeListener({ change ->
                if (id == currentUtteranceId &&
                    (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                ) stop()
            }, main)
            .build()

        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            finishUtterance(id, failed = true)
            return
        }
        focusRequest = request
        if (current.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            finishUtterance(id, failed = true)
        }
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            main.post { finishUtterance(utteranceId, failed = false) }
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            main.post { finishUtterance(utteranceId, failed = true) }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            main.post { finishUtterance(utteranceId, failed = false) }
        }
    }

    private fun finishUtterance(id: String?, failed: Boolean) {
        if (id == null || id != currentUtteranceId) return
        releaseFocus()
        if (failed) _error.value = context.getString(R.string.tts_playback_failed)
    }

    private fun releaseFocus() {
        currentUtteranceId = null
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    @MainThread
    fun stop() {
        pendingText = null
        releaseFocus()
        if (ready) engine?.stop()
    }

    @MainThread
    fun shutdown() {
        stop()
        generation++
        removeInitTimeout()
        ready = false
        engine?.shutdown()
        engine = null
        dismissError()
    }

    private fun removeInitTimeout() {
        initTimeout?.let { main.removeCallbacks(it) }
        initTimeout = null
    }

    companion object {
        private const val INIT_TIMEOUT_MS = 10_000L
        const val DEFAULT_DIALECT = "de-DE"

        /**
         * The offline voice to use for [dialectTag]: one whose language and country
         * both match, else a standard German (de-DE) one, else any German one. Never a
         * network voice - those send the text off the device - so null when no offline
         * German voice is installed.
         *
         * Generic over the voice type so JVM tests can call it without the Android
         * framework's Voice class.
         */
        internal fun <V> chooseVoice(
            voices: Collection<V>,
            dialectTag: String,
            locale: (V) -> Locale,
            needsNetwork: (V) -> Boolean
        ): V? {
            val wanted = Locale.forLanguageTag(dialectTag)
            val offlineGerman = voices.filter { !needsNetwork(it) && locale(it).language == Locale.GERMAN.language }
            return offlineGerman.firstOrNull { locale(it).country.equals(wanted.country, ignoreCase = true) }
                ?: offlineGerman.firstOrNull { locale(it).country.equals("DE", ignoreCase = true) }
                ?: offlineGerman.firstOrNull()
        }
    }
}
