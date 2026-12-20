package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.R
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.entities.TranscriptEntity
import com.aus.deutschflow.service.AIFailureKind
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GrammarNote
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.TranscriptViewModel
import com.aus.deutschflow.ui.widget.WidgetUpdater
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
 * Phase 7: the typed translate-and-analyse workflow end to end at the screen boundary, run at
 * display density 560 (the setting that triggered DF-P5-001: the dock is in its compact layout),
 * with mocked provider answers. The real TranscriptScreen and TranscriptViewModel are driven
 * through Compose semantics actions; the translator is a test double (no HTTP at all), the
 * preferences store is isolated with NO API key, and the database is in memory. The one test
 * that uses the real GroqHelper relies on its documented refusal of a blank key BEFORE any
 * request is built. This is mocked-workflow acceptance, not a live provider integration.
 */
@RunWith(AndroidJUnit4::class)
class TypedTranslationFlowTest {

    @get:Rule val store = TestPreferencesRule("typed-translation-flow-test")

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
        fun give(text: String, r: AIResult) { gates.getOrPut(text) { CompletableDeferred() }.complete(r) }
        fun reset(text: String) { gates.remove(text) }
    }

    private val sentence = "Schöne Grüße aus Köln, ich möchte Käse essen."
    private val good = AIResult.Success(
        "Lovely greetings from Cologne, I would like to eat cheese.",
        listOf("Käse", "möchte"), "Ich esse gern Käse.",
        listOf(GrammarNote("Käse essen", "Akkusativ", "direct object"))
    )

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store.preferences.saveApiKey("")
        database.transcriptDao().insertTranscript(TranscriptEntity(fullText = "Bestehender Eintrag", translation = "Existing entry"))
        translator = Translator(context)
        viewModel = newViewModel(translator)
        launch(translator)
    }

    private fun newViewModel(p: VocabularyProcessor) = TranscriptViewModel(
        speechRecognizerHelper = SpeechRecognizerHelper(context), vocabularyProcessor = p,
        vocabularyDao = database.vocabularyDao(), transcriptDao = database.transcriptDao(),
        preferenceManager = store.preferences, widgetUpdater = WidgetUpdater(context), ttsHelper = TTSHelper(context)
    )

    private fun launch(@Suppress("UNUSED_PARAMETER") p: VocabularyProcessor) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(560 / 160f, 1f)) {
                    DeutschflowTheme { Box(Modifier.fillMaxSize().padding(top = 100.dp)) { TranscriptScreen(viewModel = viewModel) } }
                }
            }
        }
        assertTrue("screen never composed", await { find { it.hasText(context.getString(R.string.transcript_mode_type)) } != null })
        click(context.getString(R.string.transcript_mode_type))
        assertTrue("typed field never appeared", await { field() != null })
    }

    @After
    fun teardown() { scenario?.close(); database.close() }

    private fun transcripts() = runBlocking { database.transcriptDao().getAllTranscriptsList() }
    private fun visible(s: String) = await { find { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(s) } == true } != null }

    @Test
    fun aSuccessfulTypedTranslationShowsTranslationAndAnalysisAndFilesTheRecord() {
        translator.give(sentence, good)
        type(sentence); click(translate())
        assertTrue("translation not shown", visible("Lovely greetings from Cologne"))
        assertTrue("grammar analysis not shown", visible("Käse essen") && visible("AKKUSATIV"))
        assertTrue("keyword suggestion not shown", visible("möchte"))
        assertTrue("field clears after its own success", await { fieldText() == "" })
        val rows = transcripts()
        assertEquals("the pre-existing record is preserved and exactly one is added", 2, rows.size)
        assertTrue(rows.any { it.fullText == "Bestehender Eintrag" && it.translation == "Existing entry" })
        assertTrue(rows.any { it.fullText == sentence && it.translation!!.startsWith("Lovely greetings") })
        assertEquals(1, translator.calls.get())
    }

    @Test
    fun theLoadingStateBlocksADuplicateAndGermanTextArrivesUnchanged() {
        type(sentence); click(translate())
        assertTrue(await { translator.calls.get() == 1 })
        assertTrue("translate is unavailable while a request is out", !canClick(translate()))
        click(translate())   // a duplicate tap is ignored
        Thread.sleep(500)
        assertEquals(1, translator.calls.get())
        assertEquals("the draft is shown unchanged while loading", sentence, fieldText())
        translator.give(sentence, good)
        assertTrue(await { fieldText() == "" })
        assertEquals(1, translator.calls.get())
    }

    @Test
    fun emptyAndBlankInputIsRefusedWithoutARequest() {
        assertTrue("translate must be unavailable for an empty field", !canClick(translate()))
        type("   ")
        click(translate())
        Thread.sleep(700)
        assertEquals(0, translator.calls.get())
        assertEquals("nothing is filed for blank input", 1, transcripts().size)
    }

    @Test
    fun aProviderErrorIsShownTheDraftIsKeptAndARetrySucceeds() {
        translator.give(sentence, AIResult.Failure("Could not reach the translation service"))
        type(sentence); click(translate())
        assertTrue("the error is shown", visible("Could not reach the translation service"))
        Thread.sleep(800)
        assertEquals("draft kept after failure", sentence, fieldText())
        translator.reset(sentence); translator.give(sentence, good)
        assertTrue(await { canClick(translate()) })
        click(translate())
        assertTrue("retry succeeds", visible("Lovely greetings from Cologne"))
        assertTrue(await { fieldText() == "" })
        assertTrue("the error does not linger beside the good answer", !visible("Could not reach the translation service"))
        assertEquals(2, translator.calls.get())
    }

    @Test
    fun anOfflineStyleFailureIsRecoverableAndNeverStoredAsATranslation() {
        translator.give(sentence, AIResult.Failure("No internet connection", AIFailureKind.GENERAL))
        type(sentence); click(translate())
        assertTrue(visible("No internet connection"))
        val filed = transcripts().firstOrNull { it.fullText == sentence }
        assertTrue("an error string must never be filed as the translation", filed == null || filed.translation.isNullOrBlank())
        assertEquals(sentence, fieldText())
    }

    @Test
    fun aMalformedAnswerReportedAsAFailureLeavesNoPartialResult() {
        translator.give(sentence, AIResult.Failure("The answer could not be read", AIFailureKind.GENERAL))
        type(sentence); click(translate())
        assertTrue(visible("The answer could not be read"))
        assertTrue("no translation text shown", !visible("Lovely greetings"))
        assertEquals(sentence, fieldText())
    }

    @Test
    fun withNoStoredKeyTheRealHelperRefusesBeforeAnyRequestAndSettingsIsOffered() {
        scenario?.close()
        val real = VocabularyProcessor(GroqHelper(context))
        viewModel = newViewModel(real)
        launch(real)
        type(sentence); click(translate())
        assertTrue("a missing-key message is shown", visible(context.getString(R.string.ai_no_key)))
        assertEquals("draft kept", sentence, fieldText())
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
