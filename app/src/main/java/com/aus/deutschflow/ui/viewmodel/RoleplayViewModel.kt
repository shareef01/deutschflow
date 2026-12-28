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
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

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

    val isStarting: StateFlow<Boolean> = speechRecognizerHelper.isStarting
    val isListening: StateFlow<Boolean> = speechRecognizerHelper.isListening
    val isRecognizing: StateFlow<Boolean> = speechRecognizerHelper.isProcessing
    val partialText: StateFlow<String> = speechRecognizerHelper.partialText
    val errorState: StateFlow<String?> = speechRecognizerHelper.errorState

    /** True while [errorState] is one Android's own speech settings can fix. Mirrors TranscriptViewModel. */
    val errorOffersDeviceSettings: StateFlow<Boolean> = speechRecognizerHelper.errorOffersDeviceSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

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

        speechRecognizerHelper.isStarting
            .onEach { if (it) startOrchestrator.release(currentAttempt) }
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
                if (configured && _conversationReady.value && _errorNeedsSettings.value && !_isProcessing.value) {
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

    private val _conversationReady = MutableStateFlow(false)
    val conversationReady: StateFlow<Boolean> = _conversationReady

    private var restoreJob: Job? = null
    private var failedRestartScenario: String? = null

    /** Refresh on entry because Settings can restore or erase rows while this ViewModel is retained. */
    fun openScenarioIfEmpty(scenarioId: String) {
        if (restoreJob?.isActive == true || _isProcessing.value) return
        _conversationReady.value = false
        if (_error.value == context.getString(R.string.roleplay_restore_failed)) _error.value = null
        restoreJob = launchGuarded(TAG, onError = {
            _errorNeedsSettings.value = false
            _error.value = context.getString(R.string.roleplay_restore_failed)
        }) {
            val saved = roleplayDao.getConversationForEditing()
            val restored = saved.map { ChatMessage(it.role, it.content, it.translation) }
            val rawScenario = saved.firstOrNull()?.scenario ?: scenarioId
            val matched = RoleplayScenarioCatalog.findByIdOrTitle(rawScenario)
            currentScenarioId = matched?.id ?: rawScenario
            _selectedScenario.value = matched ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO
            if (restored != _messages.value) {
                failedRestartScenario = null
                _error.value = null
                _errorNeedsSettings.value = false
            }
            // The key collector may have observed a Settings change while this screen was stopped.
            if (_errorNeedsSettings.value && preferenceManager.apiKey.first().isNotBlank()) {
                _error.value = null
                _errorNeedsSettings.value = false
            }
            _messages.value = restored
            _conversationReady.value = true
            if (restored.isEmpty() && _error.value == null) startOpeningTurn()
            if (restored.lastOrNull()?.role == "user" && _error.value == null) {
                _error.value = context.getString(R.string.ai_cancelled)
            }
        }
    }

    fun selectScenario(scenario: RoleplayScenario) {
        if (scenario.id == _selectedScenario.value.id && _messages.value.isNotEmpty()) return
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
        restoreJob?.cancel()
        _isProcessing.value = true
        failedRestartScenario = null
        _error.value = null
        _errorNeedsSettings.value = false

        turnJob = launchGuarded(TAG, onError = {
            if (sceneGeneration == turnGeneration) {
                _isProcessing.value = false
                failedRestartScenario = scenarioId
                _error.value = context.getString(R.string.roleplay_restart_failed)
            }
        }) {
            roleplayDao.deleteAll()
            if (sceneGeneration != turnGeneration) return@launchGuarded
            val matched = RoleplayScenarioCatalog.findByIdOrTitle(scenarioId)
            currentScenarioId = matched?.id ?: scenarioId
            _selectedScenario.value = matched ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO
            _messages.value = emptyList()
            _conversationReady.value = true
            _isProcessing.value = false
            startOpeningTurn()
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

    /** Use catalog instructions even when an archive contains an unknown scenario ID. */
    private fun promptScenario(id: String): String =
        (RoleplayScenarioCatalog.findByIdOrTitle(id) ?: RoleplayScenarioCatalog.DEFAULT_SCENARIO).title

    fun startListening() {
        if (isStarting.value || isListening.value || speechRecognizerHelper.isProcessing.value || _isProcessing.value) return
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
        restoreJob?.cancel()
        restoreJob = null
        _conversationReady.value = false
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
        startOrchestrator.cancel()
        speechRecognizerHelper.stopListening()
    }

    /** Re-sends the turn that failed, so a failed opening line is recoverable. */
    fun retry() {
        if (_isProcessing.value) return
        if (!_conversationReady.value && _error.value == context.getString(R.string.roleplay_restore_failed)) {
            openScenarioIfEmpty(_selectedScenario.value.id)
            return
        }
        failedRestartScenario?.let {
            startSession(it)
            return
        }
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

    private fun reportTurnFailure(turn: Int) {
        if (turn == turnGeneration) _error.value = context.getString(R.string.roleplay_turn_failed)
    }

    private fun recordFailure(failure: GroqHelper.RoleplayResult.Failure) {
        _error.value = failure.message
        _errorNeedsSettings.value = failure.kind == AIFailureKind.MISSING_API_KEY ||
            failure.kind == AIFailureKind.INVALID_API_KEY
    }

    fun startOpeningTurn() {
        if (_isProcessing.value) return
        _isProcessing.value = true
        _error.value = null
        _errorNeedsSettings.value = false

        val history = _messages.value
            .takeLast(MAX_HISTORY_TURNS)
            .map { it.role to it.content }

        val turn = ++turnGeneration
        turnJob = launchGuarded(TAG, onError = { reportTurnFailure(turn) }) {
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
        if (trimmed.isEmpty() || isStarting.value || isListening.value) return
        if (_isProcessing.value || speechRecognizerHelper.isProcessing.value) return
        _isProcessing.value = true
        _error.value = null
        _errorNeedsSettings.value = false

        val history = _messages.value
            .takeLast(MAX_HISTORY_TURNS)
            .map { it.role to it.content }

        _messages.value += ChatMessage("user", trimmed)

        val turn = ++turnGeneration
        turnJob = launchGuarded(TAG, onError = { reportTurnFailure(turn) }) {
            try {
                _messages.value.lastOrNull()?.let { persist(it, _messages.value.size - 1) }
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
