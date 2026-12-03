package com.aus.deutschflow.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aus.deutschflow.R
import com.aus.deutschflow.data.local.PreferenceManager
import com.aus.deutschflow.data.local.dao.RoleplayDao
import com.aus.deutschflow.data.local.entities.RoleplayMessageEntity
import com.aus.deutschflow.data.model.RoleplayScenario
import com.aus.deutschflow.data.model.RoleplayScenarioCatalog
import com.aus.deutschflow.service.AIFailureKind
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.flow.first
import javax.inject.Inject

data class ChatMessage(
    val role: String, // "user" or "assistant"
    val content: String,
    val translation: String? = null
)

@HiltViewModel
class RoleplayViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val groqHelper: GroqHelper,
    private val speechRecognizerHelper: SpeechRecognizerHelper,
    private val preferenceManager: PreferenceManager,
    private val ttsHelper: TTSHelper,
    private val vocabularyProcessor: VocabularyProcessor,
    private val roleplayDao: RoleplayDao
) : ViewModel() {

    /**
     * Waits for the dialect, then opens the mic; single-flight across attempts.
     * The recogniser streams re-arm the gate on a terminal path (init below).
     */
    private val startOrchestrator = StartSessionOrchestrator(preferenceManager.selectedDialect)

    /** The attempt id that owns the live recogniser session; drives ownership-tagged release(). */
    private var currentAttempt: Long = 0L

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing

    /** The last turn's failure, shown in the chat so a dead screen is never silent. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** True when [error] is due to a missing or rejected Groq API key and should route to Settings. */
    private val _errorNeedsSettings = MutableStateFlow(false)
    val errorNeedsSettings: StateFlow<Boolean> = _errorNeedsSettings

    /** Whether a Groq API key is configured, so the composer stays disabled until setup is complete. */
    val hasApiKey: StateFlow<Boolean> = preferenceManager.apiKey
        .map { it.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val ttsError: StateFlow<String?> = ttsHelper.error

    fun dismissTtsError() {
        ttsHelper.dismissError()
    }

    /**
     * Whether the microphone was refused, kept apart from [error] so it can anchor an
     * "Open Settings" action. Mirrors PracticeViewModel and TranscriptViewModel.
     */
    private val _permissionDenied = MutableStateFlow(false)
    val permissionDenied: StateFlow<Boolean> = _permissionDenied

    val isListening: StateFlow<Boolean> = speechRecognizerHelper.isListening
    val partialText: StateFlow<String> = speechRecognizerHelper.partialText
    val errorState: StateFlow<String?> = speechRecognizerHelper.errorState

    /**
     * The live scenario's stable id, not its display title.
     *
     * Identity used to be the human title, so renaming a scenario - or translating
     * it, which is the same edit - orphaned every saved conversation and silently
     * reset it to the default. [RoleplayMessageEntity.scenario] records this id and
     * restore matches on it; the title is only ever shown, or handed to the model.
     */
    private var currentScenarioId = DEFAULT_SCENARIO_ID

    init {
        speechRecognizerHelper.results
            .onEach { text -> sendInput(text) }
            .launchIn(viewModelScope)

        speechRecognizerHelper.isListening
            .onEach { if (it) startOrchestrator.release(currentAttempt) }
            .launchIn(viewModelScope)
        speechRecognizerHelper.isProcessing
            .onEach { if (it) startOrchestrator.release(currentAttempt) }
            .launchIn(viewModelScope)
        speechRecognizerHelper.errorState
            .onEach { if (it != null) startOrchestrator.release(currentAttempt) }
            .launchIn(viewModelScope)

        preferenceManager.apiKey
            .map { it.isNotBlank() }
            .distinctUntilChanged()
            .onEach { configured ->
                if (configured && _errorNeedsSettings.value && !_isProcessing.value) {
                    _error.value = null
                    _errorNeedsSettings.value = false
                    if (_messages.value.isEmpty()) startOpeningTurn()
                }
            }
            .launchIn(viewModelScope)
    }

    private val _selectedScenario = MutableStateFlow(
        RoleplayScenarioCatalog.SCENARIOS.find { it.id == DEFAULT_SCENARIO_ID }
            ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO
    )
    val selectedScenario: StateFlow<RoleplayScenario> = _selectedScenario

    /**
     * Set when the read itself failed, which is not the same thing as an empty
     * conversation. The two used to be one value - a failed read became
     * `emptyList()` - and [openScenarioIfEmpty] then concluded there was nothing to
     * come back to, opened a new scene, and deleted the saved conversation in the
     * process. A read that could not run now stops that path instead.
     */
    private var restoreFailed = false

    /**
     * Reads the saved conversation back.
     *
     * The chat used to be StateFlow and nothing else, so process death lost it -
     * on the one screen where the user routinely stops to compose a sentence, and
     * where the thing lost is the model's half of a conversation rather than
     * anything they could retype. Everything that decides whether to open a *new*
     * scene joins this first; see [openScenarioIfEmpty].
     */
    private val restore: Job = launchGuarded(TAG) {
        val saved = try {
            roleplayDao.getConversation()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the saved conversation", e)
            restoreFailed = true
            return@launchGuarded
        }
        if (saved.isNotEmpty() && _messages.value.isEmpty()) {
            val rawScenario = saved.first().scenario
            val matched = RoleplayScenarioCatalog.findByIdOrTitle(rawScenario)
            currentScenarioId = matched?.id ?: rawScenario
            _selectedScenario.value = matched ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO
            _messages.value = saved.map { ChatMessage(it.role, it.content, it.translation) }
        }
    }

    /**
     * Opens the scenario [scenarioId] only if there is nothing to come back to.
     *
     * The screen cannot make this decision itself: it composes before the restore
     * has run, sees an empty list, and would start a new scene over the saved one.
     * Joining the restore here rather than exposing a loading flag keeps the two
     * from racing at all - a flag would still leave the screen reading `messages`
     * and `isRestoring` from two independently-conflated collectors.
     */
    fun openScenarioIfEmpty(scenarioId: String) {
        // Guarded: joining the restore cannot rethrow (it is supervised), but a
        // bare launch here had no handler at all if that ever changed.
        launchGuarded(TAG) {
            restore.join()
            if (restoreFailed) {
                // Opening a scene here would delete the rows this read could not see.
                _error.value = context.getString(R.string.roleplay_restore_failed)
                return@launchGuarded
            }
            if (_messages.value.isEmpty() && !_isProcessing.value) startSession(scenarioId)
        }
    }

    fun selectScenario(scenario: RoleplayScenario) {
        if (scenario.id == _selectedScenario.value.id && _messages.value.isNotEmpty()) return
        _selectedScenario.value = scenario
        startSession(scenario.id)
    }

    /**
     * Which turn may still write to the conversation; bumped by every new turn and by
     * every new scene.
     *
     * A turn runs for as long as the model takes, and the scene can change under it.
     * The screen disables the picker while a turn is out, but nothing here enforced
     * it: a reply to the old scene would land in the new one - appended, persisted
     * under the new scenario and read aloud - and the new scene's opening line was
     * swallowed by the in-flight guard. A turn that is no longer current writes
     * nothing and leaves the spinner to whatever replaced it.
     */
    private var turnGeneration = 0

    /** The turn in flight, so a new scene can stop it rather than wait it out. */
    private var turnJob: Job? = null

    fun startSession(scenarioId: String) {
        // A new scene ends everything the old one had going: a sentence half-spoken
        // into the mic, and a turn still waiting on the model. Abandoned, not delivered
        // - a sentence meant for the baker is not the first line said to the doctor.
        cancelListening()
        val sceneGeneration = ++turnGeneration
        turnJob?.cancel()
        turnJob = null
        _isProcessing.value = false

        launchGuarded(TAG) {
            // The restore is the other writer of `_messages`, and on a cold open its
            // first database read can finish after this call. Joining it here is what
            // puts the two in order: the read lands first, then this scene replaces
            // it. Without the join the read installed the previous conversation into
            // the scene just opened - rewinding `currentScenarioId`, so the picker
            // snapped back - and this scene's opening line was then written under the
            // old id, while the rows it had already deleted stayed deleted.
            restore.join()
            if (sceneGeneration != turnGeneration) return@launchGuarded

            val matched = RoleplayScenarioCatalog.findByIdOrTitle(scenarioId)
            currentScenarioId = matched?.id ?: scenarioId
            _selectedScenario.value = matched ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO
            _messages.value = emptyList()
            _error.value = null
            _errorNeedsSettings.value = false

            // Sequenced, not fired alongside: the clear and the first turn's write
            // both touch this table, and a delete that landed second would take the
            // new scene's opening line with it.
            write { roleplayDao.deleteAll() }
            if (sceneGeneration == turnGeneration) startOpeningTurn()
        }
    }

    /**
     * Storage must never take the screen down with it.
     *
     * A conversation that fails to save is a conversation the user still has in
     * front of them; throwing out of a turn to report it would cost them the turn
     * as well as the copy.
     */
    private suspend fun write(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            // A turn stopped by a new scene is not a storage failure, and swallowing
            // the cancellation would let the stopped turn carry on.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not save the conversation", e)
        }
    }

    private suspend fun persist(message: ChatMessage, position: Int) = write {
        roleplayDao.insert(
            RoleplayMessageEntity(
                position = position,
                scenario = currentScenarioId,
                role = message.role,
                content = message.content,
                translation = message.translation
            )
        )
    }

    /**
     * The scene-setting text the model is shown for [id].
     *
     * Identity is the id; the model still needs the descriptive title, so it is
     * resolved back here. A conversation whose scenario is no longer shipped falls
     * back to the stored value, so the model keeps whatever context there is rather
     * than an empty scenario slot.
     */
    private fun promptScenario(id: String): String =
        RoleplayScenarioCatalog.findByIdOrTitle(id)?.title ?: id

    fun startListening() {
        val started = startOrchestrator.start(
            scope = viewModelScope,
            onStarted = { dialect ->
                ttsHelper.stop()
                speechRecognizerHelper.startListening(dialect)
            },
            onError = { _error.value = context.getString(R.string.speech_start_failed) },
            onAccepted = { attempt ->
                // Accepted new attempt: tag it so recogniser terminal events can only
                // re-arm this attempt's gate, and clear stale errors before onError can fire.
                _permissionDenied.value = false
                currentAttempt = attempt
                _error.value = null
                // The recogniser's error outlives the turn that caused it, and this screen
                // renders it, so a stale one would greet the new attempt. The banner should
                // belong to the action the user just took.
                speechRecognizerHelper.dismissError()
            },
        )
        if (started == null) {
            Log.w(TAG, "startListening ignored: a recognition session is already starting")
            return
        }
    }

    /** The user refused the microphone, so say so rather than doing nothing. */
    fun onPermissionDenied() {
        _permissionDenied.value = true
        speechRecognizerHelper.reportPermissionDenied()
    }

    /** Called when the screen leaves composition or the app is backgrounded. */
    fun cancelListening() {
        startOrchestrator.cancel()
        speechRecognizerHelper.cancel()
    }

    /** Abandon pending replies as well as current audio when this screen leaves. */
    fun onLeavingScreen() {
        cancelListening()
        val interrupted = _isProcessing.value
        turnGeneration++
        turnJob?.cancel()
        turnJob = null
        _isProcessing.value = false
        if (interrupted) _error.value = context.getString(R.string.ai_cancelled)
        ttsHelper.stop()
    }

    /**
     * Requests the final result. The results collector sends it whether recognition
     * finishes automatically or the user presses Stop, without rereading old finalText.
     */
    fun stopListeningAndSend() {
        speechRecognizerHelper.stopListening()
    }

    /** Re-sends the turn that failed, so a failed opening line is recoverable. */
    fun retry() {
        val last = _messages.value.lastOrNull()
        if (last?.role == "user") {
            // Nothing to unsave: sendInput appends the same turn back at the same
            // position, and the insert replaces the stored row in place. Deleting
            // it first would only race the re-insert that follows.
            _messages.value = _messages.value.dropLast(1)
            sendInput(last.content)
        } else {
            startOpeningTurn()
        }
    }

    private fun recordFailure(failure: GroqHelper.RoleplayResult.Failure) {
        _error.value = failure.message
        _errorNeedsSettings.value = failure.kind == AIFailureKind.MISSING_API_KEY ||
            failure.kind == AIFailureKind.INVALID_API_KEY ||
            failure.message == context.getString(R.string.ai_key_rejected) ||
            failure.message == context.getString(R.string.roleplay_no_key) ||
            failure.message == context.getString(R.string.ai_no_key)
    }

    fun startOpeningTurn() {
        if (_isProcessing.value) return
        _isProcessing.value = true
        _error.value = null
        _errorNeedsSettings.value = false

        val history = _messages.value
            .takeLast(MAX_HISTORY_TURNS)
            .map { it.role to it.content }

        // Guarded: the processor's own failures arrive as RoleplayResult.Failure
        // and reach _error, but a throw before that - the DataStore read of the
        // key, or the TTS call - used to escape a bare launch and kill the
        // process. _error holds prose built from resources by GroqHelper, and no
        // existing string fits an unexpected failure here, so it is log-only; the
        // spinner still clears in finally.
        val turn = ++turnGeneration
        turnJob = launchGuarded(TAG) {
            try {
                val apiKey = preferenceManager.apiKey.first()
                val cefr = preferenceManager.selectedCefrLevel.first().trim().ifBlank { null }
                    ?: _selectedScenario.value.cefrLevel
                val result =
                    vocabularyProcessor.startRoleplay(promptScenario(currentScenarioId), history, apiKey, cefr)
                // Superseded while the model was answering: see turnGeneration.
                if (turn != turnGeneration) return@launchGuarded
                when (result) {
                    is GroqHelper.RoleplayResult.Success -> {
                        val reply = ChatMessage(
                            "assistant",
                            result.aiResponse,
                            result.englishContext
                        )
                        _messages.value += reply
                        persist(reply, _messages.value.size - 1)
                        val autoPlay = preferenceManager.isAutoPlayEnabled.first()
                        if (turn == turnGeneration && autoPlay) {
                            ttsHelper.speak(result.aiResponse)
                        }
                    }
                    is GroqHelper.RoleplayResult.Failure -> recordFailure(result)
                }
            } finally {
                if (turn == turnGeneration) _isProcessing.value = false
            }
        }
    }

    fun sendInput(userInput: String) {
        val trimmed = userInput.trim()
        if (trimmed.isEmpty()) return
        if (_isProcessing.value) return
        _isProcessing.value = true
        _error.value = null
        _errorNeedsSettings.value = false

        val history = _messages.value
            .takeLast(MAX_HISTORY_TURNS)
            .map { it.role to it.content }

        _messages.value += ChatMessage("user", trimmed)

        // Guarded, for the same reason as startOpeningTurn: failures the processor
        // knows about reach _error; a throw from the preference reads or TTS did
        // not, and took the process down. Log-only; the spinner clears in finally.
        val turn = ++turnGeneration
        turnJob = launchGuarded(TAG) {
            _messages.value.lastOrNull()?.let { persist(it, _messages.value.size - 1) }
            try {
                val apiKey = preferenceManager.apiKey.first()
                val cefr = preferenceManager.selectedCefrLevel.first().trim().ifBlank { null }
                    ?: _selectedScenario.value.cefrLevel
                val result =
                    vocabularyProcessor.continueRoleplay(trimmed, history, promptScenario(currentScenarioId), apiKey, cefr)
                // Superseded while the model was answering: see turnGeneration.
                if (turn != turnGeneration) return@launchGuarded
                when (result) {
                    is GroqHelper.RoleplayResult.Success -> {
                        val reply = ChatMessage(
                            "assistant",
                            result.aiResponse,
                            result.englishContext
                        )
                        _messages.value += reply
                        persist(reply, _messages.value.size - 1)
                        val autoPlay = preferenceManager.isAutoPlayEnabled.first()
                        if (turn == turnGeneration && autoPlay) {
                            ttsHelper.speak(result.aiResponse)
                        }
                    }
                    is GroqHelper.RoleplayResult.Failure -> recordFailure(result)
                }
            } finally {
                if (turn == turnGeneration) _isProcessing.value = false
            }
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

    fun speak(text: String) {
        ttsHelper.speak(text)
    }

    override fun onCleared() {
        startOrchestrator.clear()
        // No super call: ViewModel.onCleared is @EmptySuper, and the rest of the
        // app's ViewModels omit it for the same reason.
        speechRecognizerHelper.destroy()
    }

    companion object {
        private const val TAG = "RoleplayViewModel"

        /**
         * The scenario the screen opens on before the user picks one.
         *
         * The stable id, not the title - see [RoleplayViewModel.currentScenarioId].
         * The model is still handed the descriptive title, resolved from this id.
         */
        const val DEFAULT_SCENARIO_ID = "bakery"

        /**
         * How much of the conversation the model is shown.
         *
         * Enough for the scene to hold together, bounded so a long session cannot
         * grow the request until the context window rejects it. The system prompt is
         * always sent; this caps only the turns.
         */
        internal const val MAX_HISTORY_TURNS = 12
    }
}
