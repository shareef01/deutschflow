package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.R
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.TranscriptViewModel
import com.aus.deutschflow.ui.widget.WidgetUpdater
import com.aus.deutschflow.TestPreferencesRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * IR-001 at the screen boundary: the real TranscriptScreen, the real TranscriptViewModel,
 * a fake translator that answers when the test says. The typed field is driven through
 * Compose's own semantics actions (SetText, OnClick), the same ones accessibility
 * services use. Hosted in a plain ComponentActivity because createComposeRule's runTest
 * cannot run on this project's test APK (see OpenWordFromOutsideTest).
 *
 * NOT covered here: screen restoration after a configuration change or process death
 * (the host does not re-run setContent after recreate), and cancellation by leaving
 * the screen. Restoration safety rests on [TypedDraftTest] (a key from another
 * ViewModel instance never matches) plus the manual procedure in docs/audits/FINAL_MERGE_GATE.md.
 */
@RunWith(AndroidJUnit4::class)
class TypedDraftScreenTest {

    @get:Rule val store = TestPreferencesRule("typed-draft-screen-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var translator: Translator
    private lateinit var viewModel: TranscriptViewModel
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var activityRef: ComponentActivity? = null

    private class Translator(context: Context) : VocabularyProcessor(GroqHelper(context)) {
        val gates = ConcurrentHashMap<String, CompletableDeferred<AIResult>>()
        val calls = AtomicInteger(0)
        override suspend fun processText(text: String, apiKey: String, learnerLevel: String?): AIResult {
            calls.incrementAndGet()
            return gates.getOrPut(text) { CompletableDeferred() }.await()
        }
        fun answer(text: String, translation: String) {
            gates.getOrPut(text) { CompletableDeferred() }.complete(AIResult.Success(translation, listOf("k"), "ex", emptyList()))
        }
        fun fail(text: String) {
            gates.getOrPut(text) { CompletableDeferred() }.complete(AIResult.Failure("Could not reach Groq"))
        }
        fun reset(text: String) { gates.remove(text) }
    }

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store.preferences.saveApiKey("")
        translator = Translator(context)
        viewModel = TranscriptViewModel(
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = translator,
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            activity.setContent { DeutschflowTheme { TranscriptScreen(viewModel = viewModel) } }
        }
        assertTrue("screen never composed", await { find { it.hasText(context.getString(R.string.transcript_mode_type)) } != null })
        click(context.getString(R.string.transcript_mode_type))
        assertTrue("typed field never appeared", await { field() != null })
    }

    @After
    fun teardown() {
        scenario?.close()
        database.close()
    }

    @Test
    fun aFastAnswerClearsTheFieldExactlyOnce() {
        translator.answer("Guten Morgen", "Good morning")        // answered the instant it is asked
        type("Guten Morgen"); click(translate())
        assertTrue("field should clear after its own success", await { fieldText() == "" })
        assertEquals(1, translator.calls.get())
    }

    @Test
    fun aFailureKeepsTheDraftAndARetryThenClearsIt() {
        translator.fail("Guten Morgen")
        type("Guten Morgen"); click(translate())
        assertTrue(await { translator.calls.get() == 1 })
        Thread.sleep(1_000)   // observation window: the draft must NOT disappear after a failure
        assertEquals("Guten Morgen", fieldText())
        translator.reset("Guten Morgen"); translator.answer("Guten Morgen", "Good morning")
        assertTrue("the retry needs no retyping", await { canClick(translate()) })
        click(translate())
        assertTrue(await { fieldText() == "" })
    }

    @Test
    fun aSlowRequestKeepsTheFieldAndASecondTapIsIgnored() {
        type("Guten Abend"); click(translate())
        assertTrue(await { translator.calls.get() == 1 })
        assertTrue("a second tap while busy must not start another request", !canClick(translate()))
        assertEquals("the draft stays while the request is out", "Guten Abend", fieldText())
        translator.answer("Guten Abend", "Good evening")
        assertTrue(await { fieldText() == "" })
        assertEquals(1, translator.calls.get())
    }

    @Test
    fun anUnrelatedSpokenResultNeverClearsAnEditedDraft() {
        translator.fail("Guten Morgen")
        type("Guten Morgen"); click(translate())
        assertTrue(await { translator.calls.get() == 1 })
        assertTrue(await { canClick(translate()) || fieldText() == "Guten Morgen" })
        type("Neuer Entwurf")                                    // the learner edits after the failure
        translator.answer("gesprochen", "spoken")
        runBlocking { viewModel.handleUtterance("gesprochen") }   // an unrelated, successful utterance
        Thread.sleep(1_000)
        assertEquals("Neuer Entwurf", fieldText())
    }

    @Test
    fun aSuccessForTheOldSentenceDoesNotEraseAnEditMadeBeforeItArrived() {
        translator.fail("Eins")
        type("Eins"); click(translate())
        assertTrue(await { translator.calls.get() == 1 })
        type("Zwei")                                             // edit, then submit the edited text
        translator.answer("Zwei", "Two")
        assertTrue(await { canClick(translate()) })
        click(translate())
        assertTrue(await { fieldText() == "" })
        type("Drei")                                             // a fresh draft after success
        Thread.sleep(500)
        assertEquals("Drei", fieldText())
    }

    // ---- Compose semantics helpers (no compose-test rule) ----

    private fun translate() = context.getString(R.string.transcript_translate_typed)

    private fun type(text: String) {
        assertTrue("typed field missing", await { field() != null })
        onMain { field()!!.config.getOrNull(SemanticsActions.SetText)!!.action!!.invoke(AnnotatedString(text)) }
        assertTrue(await { fieldText() == text })
    }

    private fun click(label: String) {
        assertTrue("'$label' not found", await { find { it.hasText(label) || it.hasDesc(label) } != null })
        onMain { find { it.hasText(label) || it.hasDesc(label) }!!.config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke() }
    }

    private fun canClick(label: String): Boolean {
        var ok = false
        onMain {
            val n = find { it.hasText(label) || it.hasDesc(label) }
            ok = n != null && n.config.getOrNull(SemanticsProperties.Disabled) == null
        }
        return ok
    }

    private fun field(): SemanticsNode? {
        var n: SemanticsNode? = null
        onMain { n = find { it.config.getOrNull(SemanticsProperties.EditableText) != null } }
        return n
    }

    private fun fieldText(): String? {
        var t: String? = null
        onMain { t = find { it.config.getOrNull(SemanticsProperties.EditableText) != null }?.config?.getOrNull(SemanticsProperties.EditableText)?.text }
        return t
    }

    private fun SemanticsNode.hasText(s: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == s } == true
    private fun SemanticsNode.hasDesc(s: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(s) == true

    /** Runs on the main thread; re-entrant, so helpers can call each other. */
    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else requireNotNull(scenario).onActivity { block() }
    }

    private fun find(pred: (SemanticsNode) -> Boolean): SemanticsNode? {
        var found: SemanticsNode? = null
        onMain {
            val root = composeRootIn(activityRef!!.window.decorView)
            if (root != null) {
                fun walk(n: SemanticsNode) { if (found == null && pred(n)) found = n; n.children.forEach(::walk) }
                walk(root.semanticsOwner.rootSemanticsNode)
            }
        }
        return found
    }

    private fun await(timeoutMs: Long = 8_000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) { if (cond()) return true; Thread.sleep(100) }
        return false
    }

    private fun composeRootIn(view: View): ViewRootForTest? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeRootIn(view.getChildAt(it)) }
        else -> null
    }
}
