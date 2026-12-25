package com.aus.deutschflow.ui.viewmodel

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.awaitCondition
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.KeystoreCipher
import com.aus.deutschflow.data.local.PreferenceManager
import com.aus.deutschflow.data.local.dao.VocabularyDao
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GrammarNote
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.SpeechRecognitionPlatformSeam
import com.aus.deutschflow.service.DefaultSpeechRecognitionPlatformSeam
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.service.WordDetails
import com.aus.deutschflow.service.WordDetailsResult
import com.aus.deutschflow.ui.widget.WidgetUpdater
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pins the rule that a failed translation must never reach the translation field.
 *
 * It matters because the Save button writes that field straight into the vocabulary
 * table: when a failure message lived there, "Translation failed" was storable as
 * the English meaning of a German sentence.
 *
 * No mocking and no network. An empty API key makes GroqHelper short-circuit to
 * AIResult.Failure before it ever builds a request, which is the same path a user
 * with no key takes - and the only place the wording of that failure can be checked,
 * now that it comes from resources and needs a Context.
 */
@RunWith(AndroidJUnit4::class)
class TranscriptViewModelTest {

    /** This test's own store, so clearing the key cannot reach the user's. */
    @get:Rule
    val store = TestPreferencesRule("transcript-viewmodel-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var viewModel: TranscriptViewModel
    private lateinit var tts: TTSHelper

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        // Explicit rather than assumed: an empty key is what puts GroqHelper on the
        // failure path this whole class is about.
        store.preferences.saveApiKey("")

        tts = TTSHelper(context)
        viewModel = TranscriptViewModel(
            // Constructed but never started: nothing in this test touches the mic.
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = VocabularyProcessor(GroqHelper(context)),
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = tts
        )
    }

    @Test
    fun aVoiceErrorLeftByAnotherScreenIsClearedOnEntry() {
        // The error is shared by every screen; the Transcript screen shows it, so it must clear it on entry.
        tts.speak("a".repeat(android.speech.tts.TextToSpeech.getMaxSpeechInputLength() + 1))
        assertTrue("the voice error never appeared", viewModel.ttsError.value != null)
        viewModel.dismissTtsError()
        assertEquals(null, viewModel.ttsError.value)
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun aFailedTranslationNeverReachesTheTranslationField() = runBlocking {
        viewModel.handleUtterance("Ich lerne Deutsch")

        assertEquals("", viewModel.translation.first())
        assertTrue(viewModel.suggestedWords.first().isEmpty())
    }

    @Test
    fun aFailedTranslationIsReportedToTheUser() = runBlocking {
        viewModel.handleUtterance("Ich lerne Deutsch")

        val error = viewModel.aiError.first()
        assertNotNull("the failure should be surfaced, not swallowed", error)
        assertTrue(
            "the message should say what to do about it, but was: $error",
            error!!.contains("API key", ignoreCase = true)
        )
    }

    @Test
    fun theTranscriptIsStoredEvenWhenTheTranslationFails() = runBlocking {
        viewModel.handleUtterance("Ich lerne Deutsch")

        val history = database.transcriptDao().getAllTranscripts().first()
        assertEquals(1, history.size)
        assertEquals("Ich lerne Deutsch", history.first().fullText)
    }

    /**
     * Two chips tapped in quick succession must leave the *second* word's anatomy in
     * the sheet, whichever request answers first.
     *
     * The chips stay tappable while a request is out. Before the interrogation was
     * cancelled on re-entry, both ran, and whichever answered last won: releasing the
     * first word's answer after the second's overwrote the sheet with a word the user
     * had not tapped - and the Save button then filed that one. This releases them in
     * exactly that order, so it fails against the unguarded version.
     */
    @Test
    fun aSupersededInterrogationNeverWinsTheSheet() = runBlocking {
        val scripted = ScriptedProcessor(context)
        val raced = viewModelWith(scripted)

        raced.interrogateWord("Hund")
        // Both requests are open before either is allowed to answer, which is the state
        // a fast second tap produces and the one the cancellation exists for.
        assertTrue(
            "the first interrogation should have reached the processor",
            awaitCondition { scripted.isWaitingOn("Hund") }
        )
        raced.interrogateWord("laufen")
        assertTrue(
            "the second interrogation should have reached the processor",
            awaitCondition { scripted.isWaitingOn("laufen") }
        )

        // The word the user actually tapped last answers first.
        scripted.answer("laufen")
        assertTrue(
            "the second word's anatomy should reach the sheet",
            awaitCondition { raced.wordDetails.first()?.word == "laufen" }
        )

        // Now let the superseded one through. It is cancelled, so this is a no-op -
        // and the assertion is that nothing changes.
        scripted.answer("Hund")
        assertFalse(
            "a superseded interrogation must never replace the sheet",
            awaitCondition(timeoutMs = 1_000) { raced.wordDetails.first()?.word == "Hund" }
        )
        assertEquals("laufen", raced.wordDetails.first()?.word)
        // And the spinner belongs to the live request, not the abandoned one.
        assertNull(raced.interrogatingWord.first())
    }

    /**
     * A failure that has already been superseded is not the snackbar's to clear.
     *
     * The screen shows a failure, which suspends for seconds, and clears it afterwards.
     * A chip tapped inside that window starts a fresh interrogation, and the blanket
     * dismiss that used to run there wiped the new word's answer as it landed.
     */
    @Test
    fun clearingAStaleFailureLeavesANewerOneAlone() = runBlocking {
        val scripted = ScriptedProcessor(context)
        val raced = viewModelWith(scripted)

        raced.interrogateWord("Hund")
        awaitCondition { scripted.isWaitingOn("Hund") }
        scripted.fail("Hund", "could not read the answer")
        assertTrue(
            "the failure should be surfaced",
            awaitCondition { raced.wordDetailError.first() != null }
        )
        val shown = raced.wordDetailError.first()!!

        // The user taps another chip while the snackbar is still up, and it fails too.
        raced.interrogateWord("laufen")
        awaitCondition { scripted.isWaitingOn("laufen") }
        scripted.fail("laufen", "the network went away")
        assertTrue(awaitCondition { raced.wordDetailError.first() == "the network went away" })

        // The snackbar for the *first* failure now finishes and clears what it showed.
        raced.dismissWordDetailError(shown)

        assertEquals(
            "the newer failure should survive the older one being dismissed",
            "the network went away",
            raced.wordDetailError.first()
        )
    }

    @Test
    fun leavingDuringDialectReadCancelsMicrophoneStartAndAllowsRetry() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val owner = ViewModelStore()
        val readingDialect = CompletableDeferred<Unit>()
        val releasedDialect = CompletableDeferred<Unit>()
        val readExited = CompletableDeferred<Unit>()
        val dataStore = object : DataStore<Preferences> {
            override val data = flow {
                readingDialect.complete(Unit)
                try {
                    releasedDialect.await()
                    emit(emptyPreferences())
                } finally {
                    readExited.complete(Unit)
                }
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("This test only reads the dialect")
        }
        val starts = AtomicInteger()
        val recognizer = SpeechRecognizerHelper(context).apply {
            platformSeam = object : SpeechRecognitionPlatformSeam by DefaultSpeechRecognitionPlatformSeam {
                override fun isOnDeviceRecognitionAvailable(context: Context): Boolean {
                    starts.incrementAndGet()
                    return false
                }
            }
        }
        val tts = TTSHelper(context)
        val tested = TranscriptViewModel(recognizer, VocabularyProcessor(GroqHelper(context)),
            database.vocabularyDao(), database.transcriptDao(), PreferenceManager(dataStore, KeystoreCipher()),
            WidgetUpdater(context), tts)
        try {
            instrumentation.runOnMainSync {
                owner.put("transcript", tested)
                tested.startListening()
            }
            withTimeout(5_000) { readingDialect.await() }
            instrumentation.runOnMainSync { tested.cancelListening() }
            withTimeout(5_000) { readExited.await() }
            releasedDialect.complete(Unit)
            instrumentation.waitForIdleSync()
            assertEquals(0, starts.get())

            instrumentation.runOnMainSync { tested.startListening() }
            assertTrue(awaitCondition { starts.get() == 1 })
        } finally {
            instrumentation.runOnMainSync { owner.clear(); tts.shutdown() }
            instrumentation.waitForIdleSync()
        }
    }

    /** A TranscriptViewModel over [processor], sharing this test's database and store. */
    private fun viewModelWith(processor: VocabularyProcessor) = TranscriptViewModel(
        speechRecognizerHelper = SpeechRecognizerHelper(context),
        vocabularyProcessor = processor,
        vocabularyDao = database.vocabularyDao(),
        transcriptDao = database.transcriptDao(),
        preferenceManager = store.preferences,
        widgetUpdater = WidgetUpdater(context),
        ttsHelper = TTSHelper(context)
    )

    /**
     * A processor that holds every interrogation open until the test releases it, by
     * name.
     *
     * The real client cannot stand in here: with no API key it answers before it
     * suspends, and with one it answers when the network does. Neither lets a test keep
     * two requests in flight and choose the order they come back in, which is the only
     * thing the cancellation is about.
     */
    private class ScriptedProcessor(context: Context) : VocabularyProcessor(GroqHelper(context)) {

        private val gates = ConcurrentHashMap<String, CompletableDeferred<WordDetailsResult>>()

        override suspend fun interrogateWord(word: String, apiKey: String, learnerLevel: String?): WordDetailsResult =
            gates.getOrPut(word) { CompletableDeferred() }.await()

        fun isWaitingOn(word: String): Boolean = gates[word]?.isCompleted == false

        /** Answers [word] as the model does for an inflected form: with [dictionaryForm]. */
        fun answer(word: String, dictionaryForm: String = word) {
            gates.getOrPut(word) { CompletableDeferred() }.complete(
                WordDetailsResult.Success(
                    WordDetails(
                        word = dictionaryForm,
                        article = "der",
                        plural = "",
                        conjugationOrInfinitive = "",
                        meaning = "a meaning for $word",
                        exampleSentence = ""
                    )
                )
            )
        }

        fun fail(word: String, message: String) {
            gates.getOrPut(word) { CompletableDeferred() }
                .complete(WordDetailsResult.Failure(message))
        }
    }

    /**
     * A failed translation leaves nothing of the previous sentence's analysis behind.
     * The grammar notes used to survive it - hidden only because the screen happens
     * not to draw grammar without a translation.
     */
    @Test
    fun aFailedTranslationClearsTheLastGrammarNotes() = runBlocking {
        var next: AIResult = AIResult.Success(
            translation = "I see the dog",
            keywords = listOf("Hund"),
            example = "",
            grammarNotes = listOf(GrammarNote("den Hund", "Akkusativ", "direct object"))
        )
        val processor = object : VocabularyProcessor(GroqHelper(context)) {
            override suspend fun processText(text: String, apiKey: String, learnerLevel: String?) = next
        }
        val scripted = TranscriptViewModel(
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = processor,
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )

        scripted.handleUtterance("Ich sehe den Hund")
        assertEquals(1, scripted.grammarNotes.value.size)

        next = AIResult.Failure("offline")
        scripted.handleUtterance("Noch ein Satz")

        assertTrue("the old sentence's grammar must go", scripted.grammarNotes.value.isEmpty())
    }

    /** The screen's Save reports a completed write, once. */
    @Test
    fun aRequestedSaveReportsThatItLanded() = runBlocking {
        val outcome = async(start = CoroutineStart.UNDISPATCHED) { viewModel.saveOutcomes.first() }

        viewModel.saveTranscript("Ich lerne Deutsch", "I am learning German")

        assertEquals(SaveOutcome.SAVED, withTimeout(5_000) { outcome.await() })
        assertEquals(1, database.vocabularyDao().getAllVocabulary().first().size)
    }

    /**
     * A write the database refuses is reported, not fatal. Save used to run in the
     * screen's own coroutine scope, which has no exception handler, so this exact
     * failure took the app down.
     */
    @Test
    fun aSaveTheDatabaseRefusesIsReportedNotThrown() = runBlocking {
        // A full disk, delivered where a real one would surface: from the DAO's write.
        val fullDisk = object : VocabularyDao by database.vocabularyDao() {
            override suspend fun save(entry: VocabularyEntity, separateSense: Boolean) {
                throw SQLiteFullException("database or disk is full")
            }
        }
        val failing = TranscriptViewModel(
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = VocabularyProcessor(GroqHelper(context)),
            vocabularyDao = fullDisk,
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )
        val outcome = async(start = CoroutineStart.UNDISPATCHED) { failing.saveOutcomes.first() }

        failing.saveTranscript("Ich lerne Deutsch", "I am learning German")

        assertEquals(SaveOutcome.FAILED, withTimeout(5_000) { outcome.await() })
    }

    /**
     * The lookup answers with the dictionary form, and Save files that form. The tapped
     * word is kept beside it, so the sheet can say "dictionary form of ging" instead of
     * silently saving a word the user never tapped.
     */
    @Test
    fun theTappedWordIsKeptBesideItsDictionaryForm() = runBlocking {
        val scripted = ScriptedProcessor(context)
        val lookup = viewModelWith(scripted)

        lookup.interrogateWord("ging")
        assertTrue(awaitCondition { scripted.isWaitingOn("ging") })
        scripted.answer("ging", dictionaryForm = "gehen")

        assertTrue(awaitCondition { lookup.wordDetails.first()?.word == "gehen" })
        assertEquals("ging", lookup.wordDetailsFor.first())

        lookup.dismissWordDetails()
        assertNull("closing the sheet forgets the tapped word too", lookup.wordDetailsFor.first())
    }

    @Test
    fun savingIsRejectedWhenEitherSideIsBlank() = runBlocking {
        viewModel.saveToVocabulary("Ich lerne Deutsch", "")
        viewModel.saveToVocabulary("", "I am learning German")

        // Nothing should ever arrive, so give the launches a moment to prove it.
        awaitCondition(timeoutMs = 1_000) {
            database.vocabularyDao().getAllVocabulary().first().isNotEmpty()
        }

        assertTrue(
            "a half-empty entry should never reach the library",
            database.vocabularyDao().getAllVocabulary().first().isEmpty()
        )
    }

    /**
     * Translation requests the test answers by sentence, in the order it chooses
     * (Round 4, P1). Fake inference only: no key, no network.
     */
    private class GatedTranslator(context: Context) : VocabularyProcessor(GroqHelper(context)) {
        val gates = ConcurrentHashMap<String, CompletableDeferred<AIResult>>()
        val calls = AtomicInteger(0)

        override suspend fun processText(text: String, apiKey: String, learnerLevel: String?): AIResult {
            calls.incrementAndGet()
            return gates.getOrPut(text) { CompletableDeferred() }.await()
        }

        fun answer(text: String, translation: String) {
            gates.getOrPut(text) { CompletableDeferred() }.complete(AIResult.Success(translation, listOf("k"), "ex", emptyList()))
        }

        fun fail(text: String, message: String) {
            gates.getOrPut(text) { CompletableDeferred() }.complete(AIResult.Failure(message))
        }
    }

    @Test
    fun aLateAnswerToASupersededUtteranceNeitherShowsNorPersists() = runBlocking {
        val translator = GatedTranslator(context)
        val vm = viewModelWith(translator)
        val first = async(start = CoroutineStart.UNDISPATCHED) { vm.handleUtterance("erster Satz") }
        val second = async(start = CoroutineStart.UNDISPATCHED) { vm.handleUtterance("zweiter Satz") }
        assertTrue(awaitCondition { translator.calls.get() == 2 })

        translator.answer("zweiter Satz", "second sentence")
        second.await()
        translator.answer("erster Satz", "first sentence")   // out of order, late
        first.await()

        assertEquals("second sentence", vm.translation.first())
        assertFalse("the superseded request must not leave the spinner on", vm.isBusy.first())
        val rows = database.transcriptDao().getAllTranscriptsList().associateBy { it.fullText }
        assertEquals("both sentences are filed exactly once", 2, rows.size)
        assertEquals("second sentence", rows.getValue("zweiter Satz").translation)
        assertEquals("the obsolete answer must not be persisted", "", rows.getValue("erster Satz").translation)
    }

    @Test
    fun aFailedTranslationThenARetryRecoversWithoutDuplicatingTheFailedRow() = runBlocking {
        val translator = GatedTranslator(context)
        val vm = viewModelWith(translator)
        translator.fail("Guten Morgen", "Could not reach Groq")
        vm.handleUtterance("Guten Morgen")
        assertEquals("", vm.translation.first())
        assertEquals("Could not reach Groq", vm.aiError.first())
        assertFalse(vm.isBusy.first())

        // The retry is a new submission of the same sentence; the screen kept the draft.
        translator.gates.clear()
        translator.answer("Guten Morgen", "Good morning")
        vm.handleUtterance("Guten Morgen")
        assertEquals("Good morning", vm.translation.first())
        assertNull("a success clears the earlier error", vm.aiError.first())
        val rows = database.transcriptDao().getAllTranscriptsList()
        // The failed attempt stays filed (the transcription is kept, as on web); the retry adds its own.
        assertEquals(2, rows.size)
        assertEquals(1, rows.count { it.translation == "Good morning" })
    }

    @Test
    fun cancellingAnInFlightTranslationLeavesNoSpinnerAndNoResult() = runBlocking {
        val translator = GatedTranslator(context)
        val vm = viewModelWith(translator)
        val job = async(start = CoroutineStart.UNDISPATCHED) { vm.handleUtterance("Guten Abend") }
        assertTrue(awaitCondition { translator.calls.get() == 1 })
        withTimeout(5_000) { vm.isBusy.first { it } }
        job.cancel()
        runCatching { job.await() }
        withTimeout(5_000) { vm.isBusy.first { !it } }
        assertEquals("", vm.translation.first())
        assertNull(vm.aiError.first())
        translator.answer("Guten Abend", "Good evening") // the late answer has nowhere to go
        assertEquals("", vm.translation.first())
        assertEquals("", database.transcriptDao().getAllTranscriptsList().single().translation)
    }

    // ---- IR-001: the outcome is published for the request that was submitted ----

    private suspend fun typedResultFor(vm: TranscriptViewModel, key: String) =
        withTimeout(10_000) { vm.typedResult.first { it?.key == key } }

    @Test
    fun aTypedRequestPublishesItsOwnSuccessEvenWhenItIsFast() = runBlocking {
        val translator = GatedTranslator(context)
        translator.answer("Guten Morgen", "Good morning")   // answered before it is even asked
        val vm = viewModelWith(translator)
        val key = requireNotNull(vm.submitTypedRequest("Guten Morgen"))
        assertEquals(TranscriptViewModel.TypedOutcome.SUCCEEDED, typedResultFor(vm, key)!!.outcome)
    }

    @Test
    fun aFailedTypedRequestPublishesFailedAndARetryHasANewKey() = runBlocking {
        val translator = GatedTranslator(context)
        translator.fail("Guten Morgen", "Could not reach Groq")
        val vm = viewModelWith(translator)
        val first = requireNotNull(vm.submitTypedRequest("Guten Morgen"))
        assertEquals(TranscriptViewModel.TypedOutcome.FAILED, typedResultFor(vm, first)!!.outcome)

        translator.gates.clear(); translator.answer("Guten Morgen", "Good morning")
        // FAILED is published just before the request stops being busy, and a submit in between is
        // refused. isBusy cannot be waited on here: with nobody collecting it, it reads as its
        // initial false. So submit until accepted; a refused submit changes nothing.
        var retry: String? = null
        assertTrue("the retry was never accepted", awaitCondition {
            retry = vm.submitTypedRequest("Guten Morgen")
            retry != null
        })
        assertTrue("a retry is a new request", retry != first)
        assertEquals(TranscriptViewModel.TypedOutcome.SUCCEEDED, typedResultFor(vm, retry!!)!!.outcome)
    }

    @Test
    fun aSpokenResultNeverPublishesATypedOutcome() = runBlocking {
        val translator = GatedTranslator(context)
        translator.answer("gesprochener Satz", "spoken sentence")
        val vm = viewModelWith(translator)
        vm.handleUtterance("gesprochener Satz")
        assertNull("speech is not a typed request", vm.typedResult.value)
    }

    @Test
    fun aSecondSubmitWhileBusyIsRefusedAndTheFirstStillResolves() = runBlocking {
        val translator = GatedTranslator(context)
        val vm = viewModelWith(translator)
        val key = requireNotNull(vm.submitTypedRequest("Erster Satz"))
        assertTrue(awaitCondition { translator.calls.get() == 1 })
        assertNull("duplicate submit while the request is out", vm.submitTypedRequest("Erster Satz"))
        translator.answer("Erster Satz", "First sentence")
        assertEquals(TranscriptViewModel.TypedOutcome.SUCCEEDED, typedResultFor(vm, key)!!.outcome)
        assertEquals("only one request was made", 1, translator.calls.get())
    }

    @Test
    fun aTypedRequestFailingToPersistIsReportedAsFailedNotSucceeded() = runBlocking {
        val translator = GatedTranslator(context)
        translator.answer("Guten Tag", "Good day")
        // A full disk, delivered where a real one would surface: the write of the analysis.
        val fullDisk = object : com.aus.deutschflow.data.local.dao.TranscriptDao by database.transcriptDao() {
            override suspend fun updateAnalysis(id: Int, translation: String, analysisJson: String, modifiedAt: Long) {
                throw SQLiteFullException("database or disk is full")
            }
        }
        val vm = TranscriptViewModel(
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = translator,
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = fullDisk,
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )
        val key = requireNotNull(vm.submitTypedRequest("Guten Tag"))
        assertEquals(TranscriptViewModel.TypedOutcome.FAILED, typedResultFor(vm, key)!!.outcome)
    }
}
