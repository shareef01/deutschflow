package com.aus.deutschflow.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.aus.deutschflow.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

private const val TAG = "SpeechRecognizerHelper"

/**
 * Pure decision logic for evaluating on-device speech capabilities and language support.
 * Can be tested on JVM without Android runtime or static mocks.
 */
enum class SpeechCapabilityDecision {
    NO_ON_DEVICE_SERVICE,

    /** The requested language (or its bare language-only pack) is installed on the device. */
    START_LISTENING,

    /** The language pack is already downloading; asking again would only queue a second request. */
    DOWNLOAD_IN_PROGRESS,

    /** The engine's catalog lists the language as downloadable: ask for the download. */
    TRIGGER_DOWNLOAD,

    /**
     * The language is neither installed nor pending, and the engine's catalog of downloadable languages is
     * empty or missing. An empty catalog tells us nothing about German - it is what Android 17 on a Pixel 7
     * reports (`installed=[en-US], pending=[], supported=[]`) - so this is "not installed, cannot tell if
     * it is available", never "unsupported".
     */
    NOT_INSTALLED_UNKNOWN_CATALOG,

    /** The engine published a populated catalog and the requested language is not in it. */
    UNSUPPORTED_LANGUAGE
}

object SpeechCapabilityDecider {

    /**
     * Decision priority, first match wins. A `null` list means "the platform did not say" (API < 33);
     * an empty list means "the platform said: none".
     *
     *  1. no on-device service                                    -> NO_ON_DEVICE_SERVICE
     *  2. all three lists null (pre-API-33 engines)               -> START_LISTENING
     *  3. [installedLanguages] has the tag or bare language       -> START_LISTENING
     *  4. [pendingLanguages] has the tag or bare language         -> DOWNLOAD_IN_PROGRESS
     *  5. [supportedLanguages] has the tag or bare language       -> TRIGGER_DOWNLOAD
     *  6. [supportedLanguages] null or empty                      -> NOT_INSTALLED_UNKNOWN_CATALOG
     *  7. otherwise (populated catalog without the language)      -> UNSUPPORTED_LANGUAGE
     *
     * Matching ignores case and treats `_` as `-`. A pack published under the bare language (`de`) satisfies a
     * regional request (`de-DE`); a sibling region (`de-AT` for `de-DE`) does not, and neither does a regional
     * pack satisfy a bare request. The recognition intent keeps the requested tag: the engine resolves the
     * region itself, and if it still refuses, onError(ERROR_LANGUAGE_NOT_SUPPORTED) is reported.
     */
    fun decide(
        isOnDeviceAvailable: Boolean,
        languageTag: String,
        installedLanguages: List<String>?,
        supportedLanguages: List<String>?,
        pendingLanguages: List<String>? = null
    ): SpeechCapabilityDecision {
        if (!isOnDeviceAvailable) {
            return SpeechCapabilityDecision.NO_ON_DEVICE_SERVICE
        }
        if (installedLanguages == null && supportedLanguages == null && pendingLanguages == null) {
            return SpeechCapabilityDecision.START_LISTENING
        }
        return when {
            matches(installedLanguages, languageTag) -> SpeechCapabilityDecision.START_LISTENING
            matches(pendingLanguages, languageTag) -> SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS
            matches(supportedLanguages, languageTag) -> SpeechCapabilityDecision.TRIGGER_DOWNLOAD
            supportedLanguages.isNullOrEmpty() -> SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG
            else -> SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE
        }
    }

    private fun normalize(tag: String) = tag.trim().replace('_', '-').lowercase()

    private fun matches(list: List<String>?, requested: String): Boolean {
        val wanted = normalize(requested)
        val bareLanguage = wanted.substringBefore('-')
        return list?.any {
            val candidate = normalize(it)
            candidate == wanted || candidate == bareLanguage
        } == true
    }
}

/**
 * Result of querying on-device language support on Android 13+ (API 33+).
 */
sealed interface SupportResult {
    data class Supported(val isInstalled: Boolean) : SupportResult
    data object Unsupported : SupportResult

    /** The language pack is already on its way; do not request it again. */
    data object DownloadInProgress : SupportResult

    /** German is not installed and the engine's catalog is empty: unknown whether it can be added. */
    data object NotInstalledUnknownCatalog : SupportResult
    data object Error : SupportResult
}

/** The one place a capability decision becomes the result the helper acts on. */
internal fun supportResultFor(decision: SpeechCapabilityDecision): SupportResult = when (decision) {
    SpeechCapabilityDecision.START_LISTENING -> SupportResult.Supported(isInstalled = true)
    SpeechCapabilityDecision.TRIGGER_DOWNLOAD -> SupportResult.Supported(isInstalled = false)
    SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS -> SupportResult.DownloadInProgress
    SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG -> SupportResult.NotInstalledUnknownCatalog
    SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE,
    SpeechCapabilityDecision.NO_ON_DEVICE_SERVICE -> SupportResult.Unsupported
}

/**
 * Seam isolating platform SpeechRecognizer capabilities so tests can assert capability
 * decisions on JVM without requiring real device hardware or static mocking.
 */
interface SpeechRecognitionPlatformSeam {
    fun isOnDeviceRecognitionAvailable(context: Context): Boolean
    fun createOnDeviceRecognizer(context: Context): SpeechRecognizer
    fun checkRecognitionSupport(
        recognizer: SpeechRecognizer,
        intent: Intent,
        executor: Executor,
        callback: (SupportResult) -> Unit
    )
    fun triggerModelDownload(recognizer: SpeechRecognizer, intent: Intent)
    fun startRecognition(recognizer: SpeechRecognizer, intent: Intent, listener: RecognitionListener) {
        recognizer.setRecognitionListener(listener)
        recognizer.startListening(intent)
    }
    fun release(recognizer: SpeechRecognizer) {
        try {
            recognizer.cancel()
        } finally {
            recognizer.destroy()
        }
    }
}

internal object DefaultSpeechRecognitionPlatformSeam : SpeechRecognitionPlatformSeam {
    override fun isOnDeviceRecognitionAvailable(context: Context): Boolean =
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override fun createOnDeviceRecognizer(context: Context): SpeechRecognizer =
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)

    override fun checkRecognitionSupport(
        recognizer: SpeechRecognizer,
        intent: Intent,
        executor: Executor,
        callback: (SupportResult) -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val language = intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE) ?: "de-DE"
            recognizer.checkRecognitionSupport(
                intent,
                executor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                        val installed = recognitionSupport.installedOnDeviceLanguages
                        val pending = recognitionSupport.pendingOnDeviceLanguages
                        val supported = recognitionSupport.supportedOnDeviceLanguages
                        val decision = SpeechCapabilityDecider.decide(
                            isOnDeviceAvailable = true,
                            languageTag = language,
                            installedLanguages = installed,
                            supportedLanguages = supported,
                            pendingLanguages = pending
                        )
                        if (decision != SpeechCapabilityDecision.START_LISTENING) {
                            // Language tags and counts only - never audio, transcripts, keys or anything personal.
                            Log.i(
                                TAG,
                                "On-device speech support: requested=$language decision=$decision " +
                                    "installed=${describe(installed)} pending=${describe(pending)} " +
                                    "supported=${describe(supported)}"
                            )
                        }
                        callback(supportResultFor(decision))
                    }

                    override fun onError(error: Int) {
                        callback(SupportResult.Error)
                    }
                }
            )
        } else {
            callback(SupportResult.Supported(isInstalled = true))
        }
    }

    override fun triggerModelDownload(recognizer: SpeechRecognizer, intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                recognizer.triggerModelDownload(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Could not request the language download", e)
            }
        }
    }
}

private fun describe(languages: List<String>?): String =
    if (languages == null) "null" else "${languages.size}$languages"

private class HandlerExecutor(private val handler: Handler) : Executor {
    override fun execute(command: Runnable) {
        handler.post(command)
    }
}

/**
 * Hands completed utterances to the owning ViewModel in FIFO order without
 * blocking Android's recognition callbacks. Waits for the initial subscriber
 * and caps the backlog so a stalled consumer cannot grow memory indefinitely.
 */
@VisibleForTesting
internal class UtteranceDeliveryBus(
    private val onOverflow: (String) -> Unit = {},
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _results = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val results: SharedFlow<String> = _results.asSharedFlow()

    @VisibleForTesting
    internal val subscriberCount: StateFlow<Int> get() = _results.subscriptionCount

    private val queued = AtomicInteger(0)
    private val queue = Channel<String>(capacity = 32)
    private val deliveryScope = CoroutineScope(SupervisorJob() + dispatcher)

    init {
        deliveryScope.launch {
            for (text in queue) {
                queued.decrementAndGet()
                subscriberCount.first { it > 0 }
                _results.emit(text)
            }
        }
    }

    /** Returns false when all waiting slots are occupied or the owner has closed. */
    fun publish(text: String): Boolean {
        if (queued.getAndIncrement() > 0) onOverflow(text)
        if (queue.trySend(text).isSuccess) return true
        queued.decrementAndGet()
        return false
    }

    fun close() {
        deliveryScope.cancel()
        queue.cancel()
    }
}

/**
 * Wraps [SpeechRecognizer], which must be driven from the main thread and answers
 * asynchronously through [RecognitionListener].
 *
 * Deliberately unscoped rather than a `@Singleton`: each ViewModel owns an instance
 * and destroys it in `onCleared`. A shared instance would deliver every utterance to
 * every collector, so a sentence spoken on the Practice screen would also be filed
 * as a transcript.
 */
class SpeechRecognizerHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {

    @VisibleForTesting
    internal var platformSeam: SpeechRecognitionPlatformSeam = DefaultSpeechRecognitionPlatformSeam

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Guard counter incremented on every session or cancellation to avoid async races. */
    private var sessionGeneration: Long = 0L

    /** Current generation, for tests that drive a captured listener against a superseding session. */
    @VisibleForTesting
    internal val currentGeneration: Long get() = sessionGeneration

    /** The tag of the session in flight, so a failure can name the language it wanted. */
    private var currentLanguage = DEFAULT_LANGUAGE

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _finalText = MutableStateFlow("")
    val finalText: StateFlow<String> = _finalText.asStateFlow()

    private val _isStarting = MutableStateFlow(false)
    val isStarting: StateFlow<Boolean> = _isStarting.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    /** True between the end of speech and the arrival of the final result. */
    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _errorState = MutableStateFlow<String?>(null)
    val errorState: StateFlow<String?> = _errorState.asStateFlow()

    private val _deviceSettingsMessage = MutableStateFlow<String?>(null)

    /**
     * The [errorState] message for which Android's own speech settings are the fix (German is not installed
     * on this device, or is downloadable). The screen shows its "Open device settings" action only while
     * [errorState] equals this, so the action disappears with the message it belongs to instead of needing a
     * second flag to be kept in step.
     */
    val deviceSettingsMessage: StateFlow<String?> = _deviceSettingsMessage.asStateFlow()

    /** The rule above, for every screen that shows [errorState]: whether to offer the action right now. */
    val errorOffersDeviceSettings: Flow<Boolean> =
        combine(_errorState, _deviceSettingsMessage) { error, message -> error != null && error == message }

    /**
     * Instantaneous input level, normalised to 0..1.
     *
     * Updated from [RecognitionListener.onRmsChanged]. Consumers must read it inside
     * a draw phase (a Canvas or graphicsLayer lambda) rather than collect it into
     * composition: the engine emits it many times a second, and a recomposition per
     * sample would be the one thing the waveform was built to avoid.
     */
    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    /**
     * One emission per completed utterance.
     *
     * Callers must react to this rather than reading [finalText] after calling
     * [stopListening]: the engine has not answered at that point, so the state flow
     * still holds the previous session's text.
     *
     * Delivery is delegated to [UtteranceDeliveryBus]: an utterance completing
     * while the collector is still busy is parked in a supervised coroutine
     * instead of being dropped on the floor, and reaches the collector once it
     * catches up - exactly once, in order.
     */
    @VisibleForTesting
    internal val deliveryBus = UtteranceDeliveryBus(
        onOverflow = { Log.w(TAG, "Utterance buffer full - parking delivery until the collector catches up") }
    )
    val results: SharedFlow<String> = deliveryBus.results

    private var awaitingSupport = false
    private val startupTimeout = Runnable {
        if (_isStarting.value) {
            sessionGeneration++
            teardownRecognizer()
            _isListening.value = false
            _isProcessing.value = false
            reportStartFailure()
        }
    }

    fun startListening(languageTag: String = DEFAULT_LANGUAGE) {
        mainHandler.post {
            currentLanguage = languageTag
            try {
                sessionGeneration++
                val currentSession = sessionGeneration

                teardownRecognizer()

                // Cleared before the availability check, not after it.
                _partialText.value = ""
                _finalText.value = ""
                _rmsLevel.value = 0f
                _errorState.value = null
                _deviceSettingsMessage.value = null
                _isProcessing.value = false
                _isListening.value = false

                // Explicit on-device check: NEVER fall back to generic/cloud recognizer.
                if (!platformSeam.isOnDeviceRecognitionAvailable(context)) {
                    _errorState.value = context.getString(R.string.speech_on_device_unavailable)
                    _isListening.value = false
                    return@post
                }

                _isStarting.value = true
                mainHandler.postDelayed(startupTimeout, STARTUP_TIMEOUT_MS)

                val recognizer = platformSeam.createOnDeviceRecognizer(context)
                speechRecognizer = recognizer
                val intent = buildIntent(languageTag)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    awaitingSupport = true
                    platformSeam.checkRecognitionSupport(recognizer, intent, HandlerExecutor(mainHandler)) { supportResult ->
                        if (currentSession != sessionGeneration || !awaitingSupport) {
                            return@checkRecognitionSupport
                        }
                        awaitingSupport = false
                        handleSupportResult(recognizer, intent, currentSession, supportResult)
                    }
                } else {
                    platformSeam.startRecognition(recognizer, intent, buildRecognitionListener(currentSession))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not start recognition", e)
                teardownRecognizer()
                _errorState.value = context.getString(R.string.speech_start_failed)
                _isListening.value = false
                _isProcessing.value = false
            }
        }
    }

    /**
     * Acts on the engine's answer to the support query.
     *
     * Runs on the main handler AFTER the enclosing try-catch in [startListening] has already exited, so an
     * exception here would be an uncaught main-thread crash. The recognizer calls below can still throw -
     * SecurityException if RECORD_AUDIO is revoked mid-flight, IllegalStateException from a torn-down
     * engine - so the body gets its own net. Separate from the API 33+ callback so every outcome can be
     * exercised on any API level.
     */
    @VisibleForTesting
    internal fun handleSupportResult(
        recognizer: SpeechRecognizer,
        intent: Intent,
        currentSession: Long,
        supportResult: SupportResult
    ) {
        try {
            when (supportResult) {
                is SupportResult.Supported -> {
                    if (supportResult.isInstalled) {
                        platformSeam.startRecognition(recognizer, intent, buildRecognitionListener(currentSession))
                    } else {
                        // The engine lists the language as downloadable: ask for it, do not record prematurely.
                        showSetupError(R.string.speech_error_language_unavailable, offerDeviceSettings = true)
                        requestDownload(recognizer, intent)
                        teardownAfterDownloadRequest()
                    }
                }
                is SupportResult.DownloadInProgress -> {
                    // Already downloading: asking again would only queue a duplicate request.
                    showSetupError(R.string.speech_error_language_downloading, offerDeviceSettings = false)
                    teardownRecognizer()
                }
                is SupportResult.NotInstalledUnknownCatalog -> {
                    // Not installed and the catalog says nothing either way. A nudge costs nothing and may
                    // start the download on engines that honour it; the message tells the user the real fix.
                    showSetupError(R.string.speech_error_language_not_installed, offerDeviceSettings = true)
                    requestDownload(recognizer, intent)
                    teardownAfterDownloadRequest()
                }
                is SupportResult.Unsupported -> {
                    // The engine published a populated catalog and this dialect is not in it.
                    showSetupError(R.string.speech_error_language_unsupported, offerDeviceSettings = false)
                    teardownRecognizer()
                }
                is SupportResult.Error -> {
                    // On support query error, attempt direct start with error listener
                    platformSeam.startRecognition(recognizer, intent, buildRecognitionListener(currentSession))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recognition after support check", e)
            teardownRecognizer()
            _errorState.value = context.getString(R.string.speech_start_failed)
            _isListening.value = false
            _isProcessing.value = false
        }
    }

    private fun showSetupError(messageRes: Int, offerDeviceSettings: Boolean) {
        val message = context.getString(messageRes)
        _isListening.value = false
        _errorState.value = message
        _deviceSettingsMessage.value = if (offerDeviceSettings) message else null
    }

    /** Best effort: a platform exception must never turn a missing language pack into a crash. */
    private fun requestDownload(recognizer: SpeechRecognizer, intent: Intent) {
        runCatching { platformSeam.triggerModelDownload(recognizer, intent) }
            .onFailure { Log.w(TAG, "Could not request the language download", it) }
    }

    fun stopListening() {
        mainHandler.post {
            if (_isStarting.value) {
                sessionGeneration++
                teardownRecognizer()
                _isListening.value = false
                _isProcessing.value = false
                return@post
            }
            // The final result still arrives later, in onResults.
            if (_isListening.value) _isProcessing.value = true
            _isListening.value = false
            speechRecognizer?.stopListening()
        }
    }

    /**
     * Abandons the current utterance without delivering it.
     *
     * Distinct from [stopListening], which asks for a result: when the user walks
     * away from the screen or backgrounds the app mid-sentence, filing half a
     * sentence as a transcript is worse than filing nothing. Release the recognizer
     * even if its asynchronous support check has not answered.
     */
    fun cancel() {
        mainHandler.post {
            sessionGeneration++
            teardownRecognizer()
            _isListening.value = false
            _isProcessing.value = false
            _partialText.value = ""
            _rmsLevel.value = 0f
        }
    }

    /**
     * Forgets the last utterance, without touching the engine.
     *
     * An attempt is described by three pieces of state, and they live in two places:
     * the scores and the verdict belong to the ViewModel, the transcript belongs here.
     * Practice moves to a new sentence without recording, so it cleared the two it
     * owned and left this one - and the words spoken for the previous sentence stayed
     * on screen underneath the new one, still labelled as what the user had just said.
     *
     * Distinct from [cancel], which also abandons a recording in progress. Nothing is
     * in flight when this is called.
     */
    fun clearTranscript() {
        _partialText.value = ""
        _finalText.value = ""
    }

    internal fun reportStartFailure() {
        _errorState.value = context.getString(R.string.speech_start_failed)
    }

    /**
     * Reports a denied microphone permission through the same channel as every other
     * reason recording could not start.
     *
     * The screens used to ignore a denial entirely. Android stops showing the system
     * dialog after the second refusal, so from then on the app's primary control did
     * nothing at all and said nothing about why.
     */
    fun reportPermissionDenied() {
        _errorState.value = context.getString(R.string.speech_error_permission)
        _isListening.value = false
        _isProcessing.value = false
    }

    /**
     * Drops a failure that is no longer the most recent thing to have gone wrong.
     *
     * [_errorState] otherwise survives until the next [startListening], which is a
     * problem wherever it is merged with another source: Practice shows the
     * recogniser's error in preference to the voice engine's, so a stale one hid
     * every later text-to-speech failure on that screen. Same role as
     * TTSHelper.dismissError.
     */
    fun dismissError() {
        _errorState.value = null
    }

    fun destroy() {
        mainHandler.post {
            sessionGeneration++
            teardownRecognizer()
            _isListening.value = false
            _isProcessing.value = false
            _rmsLevel.value = 0f
            // An utterance still parked behind a busy collector belongs to this
            // dead session; releasing it also releases the ViewModel it pins.
            deliveryBus.close()
        }
    }

    /**
     * Tears the engine down so the next [startListening] builds a fresh instance.
     *
     * [SpeechRecognizer.ERROR_CLIENT] is the framework's way of saying the current
     * instance is in an unrecoverable state; keeping it would just fail again.
     */
    private fun teardownRecognizer() {
        finishStartup()
        val recognizer = speechRecognizer ?: return
        speechRecognizer = null
        platformSeam.release(recognizer)
    }

    /**
     * [teardownRecognizer] for a recognizer that was just asked for a download.
     *
     * [SpeechRecognizer.triggerModelDownload] only queues the request on the main thread, and up to early
     * Android 14 releases destroy() drops the service connection at once. Destroying first loses the request
     * there and crashes Android 13, outside any try-catch here. So the release queues up behind the request.
     * It holds on to its own recognizer: a newer attempt may own [speechRecognizer] by the time it runs.
     * A cancel() already queued ahead of the request finds no recognizer left to destroy.
     */
    private fun teardownAfterDownloadRequest() {
        finishStartup()
        val recognizer = speechRecognizer ?: return
        speechRecognizer = null
        mainHandler.post {
            runCatching { platformSeam.release(recognizer) }
                .onFailure { Log.w(TAG, "Could not release the recognizer", it) }
        }
    }

    private fun finishStartup() {
        awaitingSupport = false
        mainHandler.removeCallbacks(startupTimeout)
        _isStarting.value = false
    }

    /**
     * Clears a recoverable error after a beat, but only if nothing newer superseded
     * it. A busy recogniser or a silent utterance should not leave a banner up that
     * the user has to read past on their next, successful attempt.
     */
    private fun scheduleErrorReset(message: String) {
        mainHandler.postDelayed({
            if (_errorState.value == message) _errorState.value = null
        }, ERROR_RESET_DELAY_MS)
    }

    private fun buildIntent(languageTag: String) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    /**
     * Builds a listener bound to one recognition session.
     *
     * startListening() captures the session's [sessionGeneration]; the returned
     * listener rejects any callback that belongs to an earlier generation — a
     * superseded recogniser's in-flight callback — before it can flip a shared
     * StateFlow or drive a late release() against the live attempt's gate.
     */
    @VisibleForTesting
    internal fun buildRecognitionListener(sessionId: Long): RecognitionListener = object : RecognitionListener {

        private var terminal = false

        private fun isStale(): Boolean = terminal || sessionGeneration != sessionId

        override fun onReadyForSpeech(params: Bundle?) {
            if (isStale() || _isProcessing.value) return
            _isListening.value = true
            finishStartup()
            _errorState.value = null
        }

        override fun onBeginningOfSpeech() {
            if (isStale() || _isProcessing.value) return
            if (_isStarting.value) onReadyForSpeech(null)
            _partialText.value = ""
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (isStale()) return
            _rmsLevel.value = (rmsdB / 10f).coerceIn(0f, 1f)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            if (isStale()) return
            _isListening.value = false
            _isProcessing.value = true
            finishStartup()
            _rmsLevel.value = 0f
        }

        override fun onError(error: Int) {
            if (isStale()) return
            terminal = true
            Log.w(TAG, "Recognition failed with error code $error")

            finishStartup()
            _isListening.value = false
            _isProcessing.value = false
            _rmsLevel.value = 0f

            when (error) {
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    requestLanguageDownload()
                    teardownAfterDownloadRequest()
                    val message = messageFor(error)
                    _errorState.value = message
                    _deviceSettingsMessage.value = message
                }

                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    val message = messageFor(error)
                    _errorState.value = message
                    scheduleErrorReset(message)
                }

                SpeechRecognizer.ERROR_CLIENT -> {
                    _errorState.value = messageFor(error)
                    teardownRecognizer()
                }

                else -> _errorState.value = messageFor(error)
            }
        }

        override fun onResults(results: Bundle?) {
            if (isStale()) return
            terminal = true
            deliverUtterance(
                results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
            )
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (isStale()) return
            partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.let { _partialText.value = it }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    /**
     * Publishes a completed utterance and closes the session it belonged to.
     *
     * The utterance itself goes through [UtteranceDeliveryBus]: called here on the
     * main thread, so publishing must not block - and must not drop the user's
     * words when the collector is a beat behind.
     */
    @VisibleForTesting
    internal fun deliverUtterance(text: String): Boolean {
        finishStartup()
        _isListening.value = false
        _isProcessing.value = false
        _rmsLevel.value = 0f

        if (text.isBlank()) return false
        _finalText.value = text
        if (deliveryBus.publish(text)) return true
        _errorState.value = context.getString(R.string.speech_result_queue_full)
        return false
    }

    /**
     * Delivers typed German as a completed utterance, with no recording behind it.
     *
     * Through [deliverUtterance] rather than a second path in the ViewModel: the
     * screen reads [finalText] for what it shows and saves, and [results] is the one
     * place an utterance becomes a transcript row, a translation and its grammar - so
     * a typed sentence is handled exactly as a spoken one, and a fix to either path
     * is a fix to both. The caller guards against a recording in progress.
     */
    fun submitTyped(text: String): Boolean {
        _partialText.value = ""
        return deliverUtterance(text)
    }

    /**
     * Asks the system to fetch the missing voice model.
     */
    private fun requestLanguageDownload() {
        speechRecognizer?.let { recognizer ->
            platformSeam.triggerModelDownload(recognizer, buildIntent(currentLanguage))
        }
    }

    /**
     * Recognition content is never logged - these describe the failure to the user
     * and say what to do about it.
     */
    private fun messageFor(error: Int): String = context.getString(
        when (error) {
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> R.string.speech_error_language_unavailable
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> R.string.speech_error_language_unsupported
            SpeechRecognizer.ERROR_AUDIO -> R.string.speech_error_audio
            SpeechRecognizer.ERROR_CLIENT -> R.string.speech_error_client
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.speech_error_permission
            SpeechRecognizer.ERROR_NETWORK -> R.string.speech_error_network
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> R.string.speech_error_network_timeout
            SpeechRecognizer.ERROR_NO_MATCH -> R.string.speech_error_no_match
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> R.string.speech_error_busy
            SpeechRecognizer.ERROR_SERVER -> R.string.speech_error_server
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.speech_error_timeout
            else -> R.string.speech_error_generic
        }
    )

    companion object {
        const val DEFAULT_LANGUAGE = "de-DE"

        private const val STARTUP_TIMEOUT_MS = 10_000L

        /** How long a recoverable error stays on screen before it clears itself. */
        private const val ERROR_RESET_DELAY_MS = 2_500L
    }
}
