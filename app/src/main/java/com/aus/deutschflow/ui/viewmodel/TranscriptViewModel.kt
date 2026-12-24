package com.aus.deutschflow.ui.viewmodel

import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aus.deutschflow.data.local.PreferenceManager
import com.aus.deutschflow.data.local.dao.TranscriptDao
import com.aus.deutschflow.data.local.dao.VocabularyDao
import com.aus.deutschflow.data.local.entities.NO_ARTICLE
import com.aus.deutschflow.data.local.entities.TranscriptEntity
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.service.AIFailureKind
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GrammarNote
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.service.WordDetails
import com.aus.deutschflow.service.WordDetailsResult
import com.aus.deutschflow.ui.widget.WidgetUpdater
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

@HiltViewModel
class TranscriptViewModel @Inject constructor(
    private val speechRecognizerHelper: SpeechRecognizerHelper,
    private val vocabularyProcessor: VocabularyProcessor,
    private val vocabularyDao: VocabularyDao,
    private val transcriptDao: TranscriptDao,
    private val preferenceManager: PreferenceManager,
    private val widgetUpdater: WidgetUpdater,
    private val ttsHelper: TTSHelper
) : ViewModel() {

    val partialText: StateFlow<String> = speechRecognizerHelper.partialText
    val finalText: StateFlow<String> = speechRecognizerHelper.finalText
    val isStarting: StateFlow<Boolean> = speechRecognizerHelper.isStarting
    val isListening: StateFlow<Boolean> = speechRecognizerHelper.isListening
    val errorState: StateFlow<String?> = speechRecognizerHelper.errorState

    /**
     * True while the speech error on screen is one Android's own speech settings can fix (German not
     * installed on this device, or downloadable). Derived from the message itself, so it can never outlive
     * the error it belongs to.
     */
    val errorOffersDeviceSettings: StateFlow<Boolean> = combine(
        speechRecognizerHelper.errorState,
        speechRecognizerHelper.deviceSettingsMessage
    ) { error, settingsMessage -> error != null && error == settingsMessage }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val ttsError: StateFlow<String?> = ttsHelper.error

    fun speak(text: String) {
        if (text.isNotBlank()) {
            ttsHelper.speak(text)
        }
    }

    /**
     * Silences the engine when the screen goes away.
     *
     * TTSHelper is a @Singleton and was only ever torn down in
     * MainActivity.onDestroy behind `isFinishing`, which is false when the app is
     * merely backgrounded - so a word spoken here kept playing after the user
     * switched tabs or left the app. The microphone was already released on both
     * paths; the voice was not.
     */
    fun stopSpeaking() {
        ttsHelper.stop()
    }

    /** The error is a process-wide singleton: clear one left by another screen on entry. */
    fun dismissTtsError() {
        ttsHelper.dismissError()
    }


    /**
     * Instantaneous input level 0..1, for the live waveform. The screen reads it in
     * a draw phase, never into composition — see SpeechRecognizerHelper.rmsLevel.
     */
    val rmsLevel: StateFlow<Float> = speechRecognizerHelper.rmsLevel

    /**
     * True until the first transcript exists.
     *
     * Derived from the data the app already keeps rather than a new persisted flag:
     * "has this person ever recorded anything" is exactly what the transcripts table
     * answers, and a preference for it would be a second source of the same truth.
     * Gates the introductory copy, which is worth a screen's worth of space once and
     * is in the way every time after that.
     */
    val isFirstRun: StateFlow<Boolean> = transcriptDao.hasAnyTranscript()
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val selectedDialect: StateFlow<String> = preferenceManager.selectedDialect
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "de-DE")

    private val _isTranslating = MutableStateFlow(false)

    /** True while the recognizer is finishing up or the translation is in flight. */
    val isBusy: StateFlow<Boolean> = combine(
        speechRecognizerHelper.isProcessing,
        _isTranslating
    ) { processing, translating -> processing || translating }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * What the screen is doing, as one value.
     *
     * The states were real but implicit - spread across isListening, isBusy,
     * finalText and translation, and re-derived with a different combination at each
     * place that needed one. Naming them means a screen renders one thing per state
     * instead of inferring it from four booleans, and a state that is added later
     * cannot be half-handled.
     */
    val phase: StateFlow<RecordingPhase> = combine(
        speechRecognizerHelper.isListening,
        isBusy,
        speechRecognizerHelper.finalText
    ) { listening, busy, final ->
        when {
            listening -> RecordingPhase.LISTENING
            busy -> RecordingPhase.TRANSCRIBING
            final.isNotBlank() -> RecordingPhase.RESULT
            else -> RecordingPhase.IDLE
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RecordingPhase.IDLE)

    /**
     * Seconds elapsed in the current recording.
     *
     * Speech recognition ends itself on silence, so without a count there is nothing
     * on screen telling you whether it heard you start - only a waveform, which moves
     * for room noise too.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val listeningSeconds: StateFlow<Int> = speechRecognizerHelper.isListening
        .flatMapLatest { listening ->
            if (!listening) {
                flowOf(0)
            } else {
                flow {
                    var elapsed = 0
                    while (true) {
                        emit(elapsed)
                        delay(1_000)
                        elapsed++
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /**
     * Whether the microphone was refused.
     *
     * Distinct from the error text, because it is the one failure on this screen the
     * user can actually undo - and only if the app says where to go.
     */
    private val _permissionDenied = MutableStateFlow(false)
    val permissionDenied: StateFlow<Boolean> = _permissionDenied

    private val _translation = MutableStateFlow("")
    val translation: StateFlow<String> = _translation

    private val _suggestedWords = MutableStateFlow<List<String>>(emptyList())
    val suggestedWords: StateFlow<List<String>> = _suggestedWords

    private val _grammarNotes = MutableStateFlow<List<GrammarNote>>(emptyList())
    val grammarNotes: StateFlow<List<GrammarNote>> = _grammarNotes

    /**
     * The model's example for the current utterance, kept so that saving can store it.
     *
     * It was parsed and then dropped on the floor: the library screen showed a
     * randomly picked canned template in its place, for every word.
     */
    private val _example = MutableStateFlow("")

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError

    /** True when [aiError] is caused by a missing or rejected Groq API key. */
    private val _aiErrorNeedsSettings = MutableStateFlow(false)
    val aiErrorNeedsSettings: StateFlow<Boolean> = _aiErrorNeedsSettings

    /** The word the user tapped, resolved to its full linguistic anatomy. */
    private val _wordDetails = MutableStateFlow<WordDetails?>(null)
    val wordDetails: StateFlow<WordDetails?> = _wordDetails

    /**
     * The chip that was tapped for [wordDetails], as it appeared in the transcript.
     *
     * The lookup answers with the dictionary form - "gehen" for a tapped "ging", "Hund"
     * for "Hunde" - and that form is what Save files, so it can fold into an entry the
     * library already holds under that name. Kept so the sheet can say so rather than
     * silently saving a word the user did not tap.
     */
    private val _wordDetailsFor = MutableStateFlow<String?>(null)
    val wordDetailsFor: StateFlow<String?> = _wordDetailsFor

    /**
     * The word whose interrogation is in flight, so the chip that was tapped is the one
     * that shows a spinner.
     *
     * The word rather than a bare "loading" flag, and here rather than on the screen.
     * It was both: a `wordDetailLoading` boolean nothing ever read, and a `loadingWord`
     * remembered in the composition and cleared by an effect watching the *result* - so
     * the spinner's truth and the sheet's truth were two states that had to be kept in
     * step by hand, and were not.
     */
    private val _interrogatingWord = MutableStateFlow<String?>(null)
    val interrogatingWord: StateFlow<String?> = _interrogatingWord

    /** Why a single-word interrogation failed, if it did. */
    private val _wordDetailError = MutableStateFlow<String?>(null)
    val wordDetailError: StateFlow<String?> = _wordDetailError

    init {
        // Completed utterances arrive here, once each. Reading finalText straight
        // after stopListening() used to return the *previous* recording, because the
        // engine had not answered yet.
        //
        // Guarded rather than launched straight into the scope: viewModelScope has
        // no exception handler, so a throw out of this collector reached the thread's
        // default handler and took the process down - and a collector that merely
        // died would leave every later utterance heard and never filed, with nothing
        // on screen to say so.
        launchGuarded(TAG) {
            speechRecognizerHelper.results.collect { handleUtterance(it) }
        }
    }

    /**
     * Switches the language recognition listens for.
     *
     * The chip on the Transcript screen already named the dialect; it just could not
     * change it, so the one place you are reminded which language you are speaking
     * was the one place you could not act on it. Writes the same preference the
     * Settings radio group does - there is one dialect, not two.
     */
    fun selectDialect(dialect: String) {
        // Guarded: a DataStore write can fail on disk pressure, and a preference
        // save is not worth taking the process down over. No user-facing surface -
        // the chip still shows the old dialect, which is the truth of what is set.
        launchGuarded(TAG) { preferenceManager.saveDialect(dialect) }
    }

    /**
     * Which utterance may write state, bumped on every issue and on session start.
     *
     * A translation runs to completion even after the screen that asked for it has
     * moved on, and [startListening] clears the result fields - so a slow answer
     * used to repopulate a cleared screen with the *previous* utterance's
     * translation while the user was speaking the next one. Save reads those fields,
     * so the wrong English could be filed against the right German. Disabling the
     * record button while busy closes most of that window; this closes the rest,
     * including the lifecycle paths the button cannot see. The web port has always
     * had it.
     */
    private var utteranceToken = 0
    private var microphoneStart: Job? = null

    fun startListening() {
        if (microphoneStart?.isActive == true || isStarting.value || isListening.value ||
            speechRecognizerHelper.isProcessing.value || _isTranslating.value
        ) return
        _permissionDenied.value = false
        utteranceToken++
        // Guarded: the recogniser reports its own failures through errorState, but
        // a throw before it gets that far - or from the DataStore read of the
        // dialect - used to escape a bare launch and kill the process.
        microphoneStart = launchGuarded(TAG, onError = { speechRecognizerHelper.reportStartFailure() }) {
            val dialect = preferenceManager.selectedDialect.first()
            clearResult()
            ttsHelper.stop()
            speechRecognizerHelper.startListening(dialect)
        }
    }

    /**
     * Sends a typed German sentence down the same pipeline as a spoken one.
     *
     * The web has had a typed mode from the start; Android had only the microphone,
     * so anyone who could not speak aloud - a library, a shared office, no permission
     * - got nothing from this screen. The text goes through
     * [SpeechRecognizerHelper.submitTyped], which delivers it exactly as a final
     * recognition result, so [handleUtterance] stays the one place an utterance is
     * translated, analysed and filed.
     *
     * @return true if the text was accepted, so the screen clears its field only
     * then and a refused submit keeps what the user typed.
     */
    fun submitTypedText(text: String): Boolean = submitTypedRequest(text) != null

    /**
     * Like [submitTypedText], but returns the identity of the accepted request (null if
     * refused). The terminal outcome of exactly that request is published on
     * [typedResult], so the screen clears the field for the request it submitted and
     * never for a speech result, an older result or an unrelated busy transition.
     * The key carries this ViewModel's [instanceId], so a key restored after process
     * death can never match a request of the new process.
     */
    fun submitTypedRequest(text: String): String? {
        if (microphoneStart?.isActive == true || isStarting.value) return null
        val utterance = typedUtterance(
            text,
            isListening = speechRecognizerHelper.isListening.value,
            isBusy = speechRecognizerHelper.isProcessing.value || _isTranslating.value
        ) ?: return null
        // Same reasons as startListening: a slower answer for the previous utterance
        // must not land on this one, and its analysis must not linger beneath it.
        utteranceToken++
        _permissionDenied.value = false
        clearResult()
        val key = "$instanceId:${++typedSequence}"
        activeTyped = key to utterance
        if (speechRecognizerHelper.submitTyped(utterance)) return key
        activeTyped = null
        return null
    }

    /** How a typed request ended. Only these two are ever published. */
    enum class TypedOutcome { SUCCEEDED, FAILED }
    data class TypedResult(val key: String, val outcome: TypedOutcome)

    private val instanceId = java.util.UUID.randomUUID().toString()
    private var typedSequence = 0L
    private var activeTyped: Pair<String, String>? = null
    private val _typedResult = MutableStateFlow<TypedResult?>(null)
    val typedResult: StateFlow<TypedResult?> = _typedResult

    /** Forgets the last utterance's analysis, ahead of a new one. */
    private fun clearResult() {
        _translation.value = ""
        _suggestedWords.value = emptyList()
        _example.value = ""
        // With the rest of the last utterance's analysis. Leaving these behind was
        // harmless only because the screen happens to hide grammar until a new
        // translation arrives - a layout change away from showing the previous
        // sentence's cases under the next one.
        _grammarNotes.value = emptyList()
        _aiError.value = null
        _aiErrorNeedsSettings.value = false
    }

    fun stopListening() {
        speechRecognizerHelper.stopListening()
    }

    /** Called when the screen leaves composition or the app is backgrounded. */
    fun cancelListening() {
        microphoneStart?.cancel()
        microphoneStart = null
        speechRecognizerHelper.cancel()
    }

    /** The user refused the microphone, so say so rather than doing nothing. */
    fun onPermissionDenied() {
        _permissionDenied.value = true
        speechRecognizerHelper.reportPermissionDenied()
    }

    /**
     * Internal rather than private so a test can drive a completed utterance through
     * it. The alternative is starting real speech recognition, which no test can do.
     */
    @VisibleForTesting
    internal suspend fun handleUtterance(text: String) {
        val token = ++utteranceToken
        // Which typed request (if any) this utterance is. A spoken utterance, or one for a
        // request that has already been superseded, carries no key and publishes nothing.
        val typedKey = activeTyped?.takeIf { it.second == text }?.first
        if (typedKey != null) activeTyped = null
        _isTranslating.value = true
        try {
            // Inside the try: filing the transcript is the first thing here that can
            // fail - a full disk, a corrupted database - and it used to sit before
            // the try, so that failure escaped the collector.
            val transcriptId = transcriptDao.insertTranscript(TranscriptEntity(fullText = text))
            val apiKey = preferenceManager.apiKey.first()
            val cefr = preferenceManager.selectedCefrLevel.first().trim().ifBlank { null }
            val result = vocabularyProcessor.processText(text, apiKey, cefr)

            // Superseded while the request was out: this answer belongs to a
            // transcript the screen has already replaced, so it writes nothing.
            if (token != utteranceToken) return

            when (result) {
                is AIResult.Success -> {
                    // An answer means there is no error to show, whatever path cleared (or
                    // did not clear) the previous one: a stale failure beside a good
                    // translation told the learner the sentence had failed.
                    _aiError.value = null
                    _aiErrorNeedsSettings.value = false
                    _translation.value = result.translation
                    _suggestedWords.value = result.keywords
                    _example.value = result.example
                    _grammarNotes.value = result.grammarNotes

                    val analysisJson = JSONObject().apply {
                        put("keywords", JSONArray(result.keywords))
                        put("example", result.example)
                        put("grammar", JSONArray().apply {
                            result.grammarNotes.forEach { note ->
                                put(JSONObject().apply {
                                    put("phrase", note.phrase)
                                    put("case", note.case)
                                    put("why", note.explanation)
                                })
                            }
                        })
                    }.toString()

                    transcriptDao.updateAnalysis(transcriptId.toInt(), result.translation, analysisJson)
                    // Success only once the write has committed: a failed write throws
                    // above and ends as FAILED, so the draft is kept.
                    if (typedKey != null) _typedResult.value = TypedResult(typedKey, TypedOutcome.SUCCEEDED)
                }
                is AIResult.Failure -> {
                    // Never let a failure reach the translation field: the Save button
                    // reads it, and an error string would be filed as a translation.
                    _translation.value = ""
                    _suggestedWords.value = emptyList()
                    _example.value = ""
                    _grammarNotes.value = emptyList()
                    _aiError.value = result.message
                    _aiErrorNeedsSettings.value = result.kind == AIFailureKind.MISSING_API_KEY ||
                        result.kind == AIFailureKind.INVALID_API_KEY
                    if (typedKey != null) _typedResult.value = TypedResult(typedKey, TypedOutcome.FAILED)
                }
            }
        } catch (e: CancellationException) {
            // An utterance abandoned by navigation is not a failure to report.
            throw e
        } catch (e: Exception) {
            // Log-only, like every other unexpected failure in this ViewModel: the
            // messages it can show are built from resources by GroqHelper, and there
            // is no string here for a storage fault. What matters is that the
            // collector survives, so the next utterance is still handled.
            Log.w(TAG, "Could not process the utterance", e)
            // Only if this is still the utterance on screen: a slow failure that lands
            // after the next sentence was translated must not blank that translation.
            if (token == utteranceToken) {
                _translation.value = ""
                if (typedKey != null) _typedResult.value = TypedResult(typedKey, TypedOutcome.FAILED)
            }
        } finally {
            // A stale utterance must not clear the spinner of the newer one that
            // replaced it.
            if (token == utteranceToken) _isTranslating.value = false
        }
    }

    /**
     * @return true only after the row is committed, so the snackbar that follows
     * is a report of a completed write, not an intention; false when there was
     * nothing to save, so the caller can stay quiet instead of confirming a write
     * that did not happen. This used to launch the insert and return immediately,
     * letting the screen confirm a save whose commit was still in flight.
     *
     * Suspending is what makes the Boolean honest - the same reason
     * [com.aus.deutschflow.data.local.PreferenceManager.saveApiKey] returns one.
     */
    suspend fun saveToVocabulary(german: String, english: String): Boolean {
        if (german.isBlank() || english.isBlank()) return false
        vocabularyDao.save(
            VocabularyEntity(
                germanText = german,
                englishTranslation = english,
                exampleSentence = _example.value
            )
        )
        widgetUpdater.refresh()
        return true
    }

    /**
     * How a Save the screen asked for turned out, delivered once to whoever is
     * showing the snackbar.
     */
    private val _saveOutcomes = MutableSharedFlow<SaveOutcome>(extraBufferCapacity = 1)
    val saveOutcomes: SharedFlow<SaveOutcome> = _saveOutcomes.asSharedFlow()

    /** Saves the current utterance, for the screen's Save button. See [launchSave]. */
    fun saveTranscript(german: String, english: String) {
        launchSave { saveToVocabulary(german, english) }
    }

    /** Saves one interrogated word, for the detail sheet's Save. See [launchSave]. */
    fun saveWord(details: WordDetails) {
        launchSave { saveWordDetails(details) }
    }

    /**
     * Runs a save in this ViewModel's scope and reports how it went.
     *
     * The screen used to run these itself, from rememberCoroutineScope. That scope has
     * no exception handler, so a database that failed the write - a full disk, a
     * corrupted file - threw straight to the thread's default handler and took the app
     * down, on the one button whose whole job is to keep what the user just said. And
     * because the scope dies with the composition, leaving the screen mid-save
     * cancelled the transaction, which rolled back with nobody told. Here the write
     * outlives the screen, a failure is reported rather than fatal, and a blank side
     * is still quietly refused (no outcome at all), exactly as before.
     */
    private fun launchSave(write: suspend () -> Boolean) {
        launchGuarded(TAG, onError = { _saveOutcomes.tryEmit(SaveOutcome.FAILED) }) {
            if (write()) _saveOutcomes.emit(SaveOutcome.SAVED)
        }
    }

    /**
     * The interrogation in flight, so a second tap supersedes the first rather than
     * racing it.
     */
    private var interrogationJob: Job? = null

    /**
     * Fetches the full linguistic anatomy of one extracted word.
     *
     * The previous word's detail is cleared as soon as a new interrogation starts, so
     * the sheet never shows a stale result while the next one is in flight.
     *
     * Clearing was not enough on its own. The chips stay tappable while a request is
     * out, so two taps left two requests running and whichever answered *last* won the
     * sheet - tapping a second word could open the first word's anatomy, and Save then
     * filed the word the user had not tapped. Cancelling means only one answer can
     * ever arrive, and it belongs to the last word tapped.
     */
    fun interrogateWord(word: String) {
        val trimmed = word.trim()
        if (trimmed.isBlank()) return

        interrogationJob?.cancel()
        // Guarded: the processor's own failures arrive as WordDetailsResult.Failure
        // and reach _wordDetailError, but a throw before that - the DataStore read
        // of the key, say - used to escape a bare launch and kill the process. The
        // error surface holds prose built from resources by GroqHelper; there is no
        // existing string this ViewModel can put there without a Context, so an
        // unexpected failure is log-only and the spinner still clears in finally.
        interrogationJob = launchGuarded(TAG) {
            _wordDetails.value = null
            _wordDetailError.value = null
            _interrogatingWord.value = trimmed
            try {
                val apiKey = preferenceManager.apiKey.first()
                val cefr = preferenceManager.selectedCefrLevel.first().trim().ifBlank { null }
                when (val result =
                    vocabularyProcessor.interrogateWord(trimmed, apiKey, cefr)) {
                    is WordDetailsResult.Success -> {
                        _wordDetailsFor.value = trimmed
                        _wordDetails.value = result.details
                    }
                    is WordDetailsResult.Failure -> _wordDetailError.value = result.message
                }
            } finally {
                // Only the newest interrogation owns this. A cancelled predecessor runs
                // its finally on resumption, which can land after its successor has
                // already named its own word - clearing it there would drop the spinner
                // off a chip whose answer is still on its way.
                if (coroutineContext[Job] === interrogationJob) {
                    _interrogatingWord.value = null
                }
            }
        }
    }

    /** Closes the detail sheet and forgets the current word. */
    fun dismissWordDetails() {
        _wordDetails.value = null
        _wordDetailsFor.value = null
        _wordDetailError.value = null
    }

    /**
     * Clears a failed interrogation, but only if it is still the failure on screen.
     *
     * Distinct from [dismissWordDetails], which also closes the sheet. The screen
     * reports a failure through a snackbar, and showing one suspends for seconds; a tap
     * on another chip inside that window starts a new interrogation, and the blanket
     * dismiss that used to run afterwards wiped the new word's answer as it arrived.
     * Same rule as SpeechRecognizerHelper's timed error reset: a message that something
     * newer has already replaced is not this caller's to clear.
     */
    fun dismissWordDetailError(message: String) {
        _wordDetailError.compareAndSet(message, null)
    }

    /**
     * Saves exactly one structured word - article, plural, conjugation, meaning and
     * example - rather than the whole transcript.
     *
     * Through [VocabularyDao.save], so interrogating a word the library already holds
     * fills in the grammar it was missing instead of standing a second copy beside it.
     * Suspends until committed, for the same reason [saveToVocabulary] does.
     */
    suspend fun saveWordDetails(details: WordDetails): Boolean {
        if (details.word.isBlank() || details.meaning.isBlank()) return false
        vocabularyDao.save(
            VocabularyEntity(
                germanText = details.word,
                englishTranslation = details.meaning,
                exampleSentence = details.exampleSentence,
                // Stored blank, not as "none": see NO_ARTICLE.
                article = details.article.takeUnless { it == NO_ARTICLE }.orEmpty(),
                plural = details.plural,
                conjugation = details.conjugationOrInfinitive,
                // Comma-joined, the shape LinguisticBox on the detail screen
                // renders. Without these two the whole chain — prompt, parser,
                // MIGRATION_8_9, the two boxes — ended in a value nothing wrote.
                synonyms = details.synonyms.joinToString(", "),
                antonyms = details.antonyms.joinToString(", ")
            )
        )
        widgetUpdater.refresh()
        return true
    }

    override fun onCleared() {
        speechRecognizerHelper.destroy()
    }

    companion object {
        private const val TAG = "TranscriptViewModel"

        /**
         * The typed text to submit, or null when there is nothing to submit or now is
         * not the moment.
         *
         * Refused while recording, because the recognizer's own result would follow and
         * replace it, and while busy, for the reason the microphone is inert then: the
         * older answer could land on the newer sentence. Trimmed, as the web does, so a
         * stray space is not filed as part of the German.
         *
         * Extracted so it can be tested without constructing any Android dependencies -
         * same pattern as [PracticeViewModel.evaluateMatch].
         */
        internal fun typedUtterance(text: String, isListening: Boolean, isBusy: Boolean): String? {
            if (isListening || isBusy) return null
            return text.trim().ifBlank { null }
        }
    }
}

/** How a requested save ended. A refused save (a blank side) reports nothing. */
enum class SaveOutcome { SAVED, FAILED }

/** The states the transcript screen moves through, in the order they occur. */
enum class RecordingPhase { IDLE, LISTENING, TRANSCRIBING, RESULT }
