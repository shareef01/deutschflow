package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
 * DF-P7-002: at font scale 2.0 the typed-mode empty state ran under the bottom dock so its subtitle
 * looked cut off, and the one-row dock truncated the field placeholder with an ellipsis. Both must
 * hold at 200% font in portrait and (simulated) landscape, with the keyboard hidden and visible, at
 * display densities 420 and 560 (landscape only with the keyboard hidden; see the note below). Display density and font scale are varied through LocalDensity
 * (synthetic, like TranscriptKeyboardFocusTest); the host size stands in for orientation.
 * Synthetic data, isolated preferences, no network, translator never called.
 */
@RunWith(AndroidJUnit4::class)
class TranscriptLargeFontLayoutTest {

    @get:Rule val store = TestPreferencesRule("transcript-large-font-layout-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var viewModel: TranscriptViewModel
    private val translatorCalls = AtomicInteger(0)
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var activityRef: ComponentActivity? = null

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

    @Test fun control_font10_420_portrait_hidden() = check(420, 1.0f, landscape = false, keyboard = false)
    @Test fun font20_420_portrait_hidden() = check(420, 2.0f, landscape = false, keyboard = false)
    @Test fun font20_420_portrait_keyboard() = check(420, 2.0f, landscape = false, keyboard = true)
    @Test fun font20_560_portrait_hidden() = check(560, 2.0f, landscape = false, keyboard = false)
    @Test fun font20_560_portrait_keyboard() = check(560, 2.0f, landscape = false, keyboard = true)
    @Test fun font20_420_landscape_hidden() = check(420, 2.0f, landscape = true, keyboard = false)
    // Landscape WITH the keyboard is deliberately not simulated here: the host is a landscape-sized box inside a
    // portrait window, so imePadding subtracts the full PORTRAIT keyboard height and squeezes the field to an
    // unrealistic height. That combination is checked on the emulator's real rotation by the Phase 8 scripts.

    private fun check(dpi: Int, fontScale: Float, landscape: Boolean, keyboard: Boolean) {
        launch(dpi, fontScale, landscape)
        switchToTypeMode()
        if (keyboard) {
            onMain { fieldNode()!!.config.getOrNull(SemanticsActions.RequestFocus)!!.action!!.invoke() }
            showKeyboard()
            assertTrue("keyboard never opened", await { imeVisible() })
            Thread.sleep(1_500)
            assertTrue("the keyboard must stay up (DF-P5-001)", imeVisible())
        }
        val tag = "dpi=$dpi font=$fontScale landscape=$landscape keyboard=$keyboard"
        val body = context.getString(R.string.transcript_empty_body_type)
        val subtitle = find { it.hasText(body) }
        // TYPING_ONLY (one row above the keyboard) intentionally shows no empty state at all.
        val dockedOnlyField = find { it.hasText(context.getString(R.string.transcript_mode_speak)) } == null
        if (!dockedOnlyField) {
            assertNotNull("the empty-state subtitle is not in the tree ($tag)", subtitle)
            // boundsInRoot is CLIPPED to the scroll viewport, so "visible" is measured by the scroll range instead:
            // hiddenAtRest = how many px of the region lie below the viewport before the user scrolls.
            var hiddenAtRest = -1f; var viewportH = 0f
            onMain {
                val vp = find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                hiddenAtRest = vp?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: -1f
                viewportH = vp?.boundsInRoot?.let { it.bottom - it.top } ?: 0f
            }
            android.util.Log.i("LFLAYOUT", "$tag hiddenAtRest=$hiddenAtRest viewportH=$viewportH")
            assertTrue("no scroll region found ($tag)", hiddenAtRest >= 0f)
            // "Scrolled to the end" also holds for a region with no height at all, so its height is checked too.
            if (!landscape && !keyboard) {
                assertTrue("the dock leaves the transcript only ${viewportH / (dpi / 160f)} dp ($tag)", viewportH / (dpi / 160f) >= 48f)
            }
            if (hiddenAtRest > 0.5f) {
                // The text is never scaled down, so when it cannot all show at once the region must scroll all the
                // way to its end (the viewport can be shorter than the subtitle itself at 200% font).
                var scrolled = false; var atEnd = false
                onMain {
                    val vp = find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                    scrolled = vp?.config?.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 100_000f) == true
                }
                Thread.sleep(700)
                onMain {
                    val r = find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }!!.config[SemanticsProperties.VerticalScrollAxisRange]
                    atEnd = r.value() >= r.maxValue() - 1f
                }
                assertTrue("the region does not scroll although content is hidden ($tag)", scrolled)
                assertTrue("the end of the empty state cannot be reached by scrolling ($tag)", atEnd)
            }
        }
        // Every visible placeholder is shown whole, never ellipsized.
        val phTexts = listOf(context.getString(R.string.transcript_type_label), context.getString(R.string.transcript_type_placeholder))
        var checked = 0
        phTexts.forEach { t ->
            val nodes = mutableListOf<SemanticsNode>()
            onMain {
                val root = composeRootIn(activityRef!!.window.decorView)
                if (root != null) {
                    fun walk(n: SemanticsNode) { if (n.hasText(t)) nodes += n; n.children.forEach(::walk) }
                    walk(root.semanticsOwner.unmergedRootSemanticsNode)
                }
            }
            nodes.forEach { n ->
                var ellipsized = false; var lines = 0; var ok = false
                onMain {
                    val action = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                    val res = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
                    if (action != null && action.invoke(res) && res.isNotEmpty()) {
                        ok = true; lines = res[0].lineCount
                        ellipsized = (0 until lines).any { res[0].isLineEllipsized(it) }
                    }
                }
                android.util.Log.i("LFLAYOUT", "$tag text='$t' ok=$ok lines=$lines ellipsized=$ellipsized"); if (ok) { checked++; assertTrue("'$t' is ellipsized ($tag, lines=$lines)", !ellipsized) }
            }
        }
        assertTrue("no placeholder text could be inspected ($tag)", checked > 0)
        assertNotNull("typed field missing ($tag)", fieldNode())
        assertEquals("no request may be sent", 0, translatorCalls.get())
    }

    // ---- harness ----

    private fun launch(dpi: Int, fontScale: Float, landscape: Boolean) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            WindowCompat.setDecorFitsSystemWindows(activity.window, false) // like the app: imePadding applies
            activity.setContent {
                DeutschflowTheme {
                    CompositionLocalProvider(LocalDensity provides Density(dpi / 160f, fontScale)) {
                        // 100 dp of top padding stands in for the app's own chrome (status bar, header,
                        // bottom bar), which the real screen has and a bare host does not: with it the
                        // keyboard takes the dock below 360 dp at 560 and 640 dpi but not at 420.
                        val d = dpi / 160f
                        // Portrait: the real chrome stand-in. Landscape: a 2400x1080 px screen's dp size, minus the status bar.
                        Box(if (landscape) Modifier.size((2400 / d).dp, (1080 / d - 24).dp) else Modifier.fillMaxSize().padding(top = 100.dp, bottom = 96.dp)) {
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

    /** Asks again until the selection holds; see TranscriptKeyboardFocusTest.setSelection for why. */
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
