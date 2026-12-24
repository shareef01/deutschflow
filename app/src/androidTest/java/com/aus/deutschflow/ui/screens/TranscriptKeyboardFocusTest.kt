package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.R
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.TranscriptViewModel
import com.aus.deutschflow.ui.widget.WidgetUpdater
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * DF-P5-001: the typed-input field lost focus, and with it the keyboard, whenever the dock
 * switched layout because the room above the keyboard dropped below the 360 dp threshold
 * (high display density, large font, small screen): the stacked and one-row docks composed
 * the field from different places, so it was destroyed and rebuilt.
 *
 * The real TranscriptScreen and TranscriptViewModel are hosted in a plain ComponentActivity
 * (see TypedDraftScreenTest for why not createComposeRule). Display density is varied by
 * overriding LocalDensity, which is what a device's density setting does to dp-based layout
 * thresholds. Everything is synthetic: an isolated preferences store with no API key, a
 * translator that is never called (nothing is ever submitted), and an in-memory database.
 * Needs a soft keyboard on the device under test (the emulator's, or a phone's).
 */
@RunWith(AndroidJUnit4::class)
class TranscriptKeyboardFocusTest {

    @get:Rule val store = TestPreferencesRule("transcript-keyboard-focus-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var viewModel: TranscriptViewModel
    private val translatorCalls = AtomicInteger(0)
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var activityRef: ComponentActivity? = null
    private var restricted by mutableStateOf(false)

    private class NeverCalled(context: Context, private val calls: AtomicInteger) : VocabularyProcessor(GroqHelper(context)) {
        override suspend fun processText(text: String, apiKey: String, learnerLevel: String?): AIResult {
            calls.incrementAndGet()
            return AIResult.Failure("offline test double")
        }
    }

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store.preferences.saveApiKey("")
        viewModel = TranscriptViewModel(
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            vocabularyProcessor = NeverCalled(context, translatorCalls),
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )
    }

    @After
    fun teardown() {
        scenario?.close()
        database.close()
    }

    // ---- The three display densities of the field report (420 works, 560 and 640 failed) ----

    @Test fun focusTextAndSelectionSurviveALayoutSwitch_420() = layoutSwitchKeepsTheField(420)
    @Test fun focusTextAndSelectionSurviveALayoutSwitch_560() = layoutSwitchKeepsTheField(560)
    @Test fun focusTextAndSelectionSurviveALayoutSwitch_640() = layoutSwitchKeepsTheField(640)

    @Test fun theKeyboardStaysUpWhileTyping_420() = keyboardStaysUp(420)
    @Test fun theKeyboardStaysUpWhileTyping_560() = keyboardStaysUp(560)
    @Test fun theKeyboardStaysUpWhileTyping_640() = keyboardStaysUp(640)

    /** Restricted vertical space, no keyboard involved: the layout switch alone must not drop focus. */
    private fun layoutSwitchKeepsTheField(dpi: Int) {
        launch(dpi)
        switchToTypeMode()
        val before = fieldNode()
        assertNotNull("typed field missing", before)
        focusField()
        setText("Ich trinke gern Kaffee am Morgen")
        setSelection(4, 10)
        assertTrue("field should be focused before the switch", await { fieldFocused() })

        // Restrict the vertical space (stacked dock -> one-row dock), then release it again.
        onMain { restricted = true }
        Thread.sleep(600)
        assertSurvived("after restricting the space")
        onMain { restricted = false }
        Thread.sleep(600)
        assertSurvived("after releasing the space")
        assertEquals("no request may be sent by a layout change", 0, translatorCalls.get())
    }

    private fun assertSurvived(moment: String) {
        assertNotNull("typed field missing $moment", fieldNode())
        assertTrue("field lost focus $moment", fieldFocused())
        assertEquals("draft changed $moment", "Ich trinke gern Kaffee am Morgen", fieldText())
        assertEquals("selection changed $moment", TextRange(4, 10), fieldSelection())
    }

    /** Real soft keyboard: shown, then watched while the available height forces the layout switch. */
    private fun keyboardStaysUp(dpi: Int) {
        launch(dpi)
        switchToTypeMode()
        focusField()
        showKeyboard()
        assertTrue("keyboard never opened", await { imeVisible() })
        setText("Wie geht es dir heute")
        // Sustained visibility: the field-report failure closed it after ~0.4 s.
        val end = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < end) {
            assertTrue("keyboard closed by itself (density $dpi)", imeVisible())
            assertTrue("field lost focus while the keyboard was up (density $dpi)", fieldFocused())
            Thread.sleep(100)
        }
        assertEquals("Wie geht es dir heute", fieldText())
        // Editing still works with the keyboard up.
        setText("Wie geht es dir heute?")
        assertEquals("Wie geht es dir heute?", fieldText())
    }

    @Test
    fun anIntentionalDismissStaysDismissedAndTheKeyboardReopens() {
        launch(560)
        switchToTypeMode()
        focusField()
        showKeyboard()
        assertTrue(await { imeVisible() })
        setText("Guten Abend")
        Thread.sleep(1_000)
        assertTrue("keyboard should still be up before the dismissal", imeVisible())

        hideKeyboard()
        assertTrue("keyboard did not hide on request", await { !imeVisible() })
        Thread.sleep(1_500)
        assertFalse("keyboard must not reopen by itself", imeVisible())
        assertEquals("draft survives a dismissal", "Guten Abend", fieldText())

        showKeyboard()
        assertTrue("keyboard did not reopen on request", await { imeVisible() })
        Thread.sleep(1_500)
        assertTrue("reopened keyboard must stay up", imeVisible())
        assertEquals("Guten Abend", fieldText())
    }

    @Test
    fun theFieldIsAnAccessibleLabelledFocusableTextField() {
        launch(560)
        switchToTypeMode()
        val node = fieldNode()!!
        assertNotNull("must expose a focus action to accessibility services", node.config.getOrNull(SemanticsActions.RequestFocus))
        assertNotNull("must expose SetText to accessibility services", node.config.getOrNull(SemanticsActions.SetText))
        focusField()
        assertTrue(await { fieldFocused() })
        onMain { restricted = true }
        Thread.sleep(600)
        val after = fieldNode()!!
        assertTrue("focus (the accessibility input target) must survive the layout switch", fieldFocused())
        assertNotNull(after.config.getOrNull(SemanticsActions.RequestFocus))
    }

    // ---- harness ----

    private fun launch(dpi: Int) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            WindowCompat.setDecorFitsSystemWindows(activity.window, false) // like the app: imePadding applies
            activity.setContent {
                DeutschflowTheme {
                    CompositionLocalProvider(LocalDensity provides Density(dpi / 160f, 1f)) {
                        // 100 dp of top padding stands in for the app's own chrome (status bar, header,
                        // bottom bar), which the real screen has and a bare host does not: with it the
                        // keyboard takes the dock below 360 dp at 560 and 640 dpi but not at 420.
                        Box(if (restricted) Modifier.height(280.dp) else Modifier.fillMaxSize().padding(top = 100.dp)) {
                            TranscriptScreen(viewModel = viewModel)
                        }
                    }
                }
            }
        }
        assertTrue("screen never composed", await { find { it.hasText(context.getString(R.string.transcript_mode_type)) } != null })
    }

    private fun switchToTypeMode() {
        val label = context.getString(R.string.transcript_mode_type)
        onMain { find { it.hasText(label) || it.hasDesc(label) }!!.config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke() }
        assertTrue("typed field never appeared", await { fieldNode() != null })
    }

    private fun focusField() = onMain { fieldNode()!!.config.getOrNull(SemanticsActions.RequestFocus)!!.action!!.invoke() }

    private fun setText(text: String) {
        onMain { fieldNode()!!.config.getOrNull(SemanticsActions.SetText)!!.action!!.invoke(AnnotatedString(text)) }
        assertTrue("text not applied", await { fieldText() == text })
    }

    /**
     * Asks again until the selection holds. The keyboard is starting up at this point, and an edit it
     * sends before Compose has recomposed with the new selection (setComposingRegion, finishComposingText)
     * is worked out from the old state and puts the caret back. That is setup noise, not what these tests
     * check: what happens to the selection after this is still asserted without retries.
     */
    private fun setSelection(start: Int, end: Int) {
        val wanted = TextRange(start, end)
        assertTrue("selection not applied", await {
            onMain { fieldNode()!!.config.getOrNull(SemanticsActions.SetSelection)!!.action!!.invoke(start, end, true) }
            await(1_000) { fieldSelection() == wanted }
        })
    }

    private fun fieldNode(): SemanticsNode? {
        var n: SemanticsNode? = null
        onMain { n = find { it.config.getOrNull(SemanticsProperties.EditableText) != null } }
        return n
    }

    private fun fieldText(): String? {
        var t: String? = null
        onMain { t = fieldNode()?.config?.getOrNull(SemanticsProperties.EditableText)?.text }
        return t
    }

    private fun fieldFocused(): Boolean {
        var f = false
        onMain { f = fieldNode()?.config?.getOrNull(SemanticsProperties.Focused) == true }
        return f
    }

    private fun fieldSelection(): TextRange? {
        var r: TextRange? = null
        onMain { r = fieldNode()?.config?.getOrNull(SemanticsProperties.TextSelectionRange) }
        return r
    }

    private fun imeVisible(): Boolean {
        var v = false
        onMain {
            val decor = activityRef!!.window.decorView
            v = ViewCompat.getRootWindowInsets(decor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return v
    }

    private fun showKeyboard() = onMain {
        WindowCompat.getInsetsController(activityRef!!.window, activityRef!!.window.decorView).show(WindowInsetsCompat.Type.ime())
    }

    private fun hideKeyboard() = onMain {
        WindowCompat.getInsetsController(activityRef!!.window, activityRef!!.window.decorView).hide(WindowInsetsCompat.Type.ime())
    }

    private fun SemanticsNode.hasText(s: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == s } == true
    private fun SemanticsNode.hasDesc(s: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(s) == true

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
