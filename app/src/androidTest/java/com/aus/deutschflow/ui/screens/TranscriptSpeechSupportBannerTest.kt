package com.aus.deutschflow.ui.screens

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import com.aus.deutschflow.service.AIResult
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.SupportResult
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.2.4: the Transcript banner for "German speech is not installed on this device".
 *
 * Real screen, real ViewModel, real helper; the support answer is injected through
 * [SpeechRecognizerHelper.handleSupportResult], so nothing records, nothing talks to the network and the
 * translator is never reached. Font scale and display density are varied through LocalDensity, like
 * TranscriptLargeFontLayoutTest.
 */
@RunWith(AndroidJUnit4::class)
class TranscriptSpeechSupportBannerTest {

    @get:Rule val store = TestPreferencesRule("transcript-speech-support-banner-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var helper: SpeechRecognizerHelper
    private lateinit var viewModel: TranscriptViewModel
    private var recognizer: SpeechRecognizer? = null
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var activityRef: ComponentActivity? = null

    private class NeverCalled(context: Context) : VocabularyProcessor(GroqHelper(context)) {
        override suspend fun processText(text: String, apiKey: String, learnerLevel: String?): AIResult =
            AIResult.Failure("offline test double")
    }

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store.preferences.saveApiKey("")
        helper = SpeechRecognizerHelper(context)
        viewModel = TranscriptViewModel(
            speechRecognizerHelper = helper,
            vocabularyProcessor = NeverCalled(context),
            vocabularyDao = database.vocabularyDao(),
            transcriptDao = database.transcriptDao(),
            preferenceManager = store.preferences,
            widgetUpdater = WidgetUpdater(context),
            ttsHelper = TTSHelper(context)
        )
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .runOnMainSync { recognizer = SpeechRecognizer.createSpeechRecognizer(context) }
    }

    @After
    fun teardown() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            runCatching { recognizer?.destroy() }
            helper.destroy()
        }
        scenario?.close()
        database.close()
    }

    private fun answer(result: SupportResult) = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
        helper.handleSupportResult(
            recognizer!!, Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), helper.currentGeneration, result
        )
    }

    // ---- the action exists, is a proper target and fits, at every size that matters ----

    @Test fun notInstalled_font10_420() = bannerFits(420, 1.0f)
    @Test fun notInstalled_font20_420() = bannerFits(420, 2.0f)
    @Test fun notInstalled_font20_560() = bannerFits(560, 2.0f)
    @Test fun notInstalled_font15_560() = bannerFits(560, 1.5f)

    // The space a 1080x1920 screen at 560 dpi leaves inside the app's bars, whatever screen the test runs on.
    // The one-row dock used to take all of it, leaving the transcript and this banner zero height.
    @Test fun shortNarrowScreen_font10_speak() = bannerFits(560, 1.0f, shortNarrow = true)
    @Test fun shortNarrowScreen_font15_speak() = bannerFits(560, 1.5f, shortNarrow = true)
    @Test fun shortNarrowScreen_font20_speak() = bannerFits(560, 2.0f, shortNarrow = true)
    @Test fun shortNarrowScreen_font10_type() = bannerFits(560, 1.0f, shortNarrow = true, typing = true)
    @Test fun shortNarrowScreen_font15_type() = bannerFits(560, 1.5f, shortNarrow = true, typing = true)
    @Test fun shortNarrowScreen_font20_type() = bannerFits(560, 2.0f, shortNarrow = true, typing = true)

    private fun bannerFits(dpi: Int, fontScale: Float, shortNarrow: Boolean = false, typing: Boolean = false) {
        launch(dpi, fontScale, shortNarrow)
        if (typing) {
            val type = context.getString(R.string.transcript_mode_type)
            onMain { find { it.hasText(type) }!!.config.getOrNull(SemanticsActions.OnClick)!!.action!!.invoke() }
            assertTrue("typed field never appeared", await { find { it.config.getOrNull(SemanticsProperties.EditableText) != null } != null })
        }
        answer(SupportResult.NotInstalledUnknownCatalog)
        val tag = "dpi=$dpi font=$fontScale shortNarrow=$shortNarrow typing=$typing"
        val message = context.getString(R.string.speech_error_language_not_installed)
        val label = context.getString(R.string.speech_action_open_device_settings)
        assertTrue("banner message never appeared ($tag)", await { find { it.hasText(message) } != null })
        assertTrue("the device-settings action never appeared ($tag)", await { find { it.hasText(label) } != null })

        val density = dpi / 160f
        fun buttonNode(): SemanticsNode =
            find { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) } ?: find { it.hasText(label) }!!.parent!!
        assertTrue("the label is not inside something clickable ($tag)", buttonNode().config.contains(SemanticsActions.OnClick))

        // The banner lives in the screen's scroll region, so at large sizes the action may start below the fold
        // (boundsInRoot is CLIPPED to the viewport and is empty then). What must hold: scrolling brings the
        // WHOLE button on screen, and it is a proper touch target.
        fun fullyVisible(): Boolean {
            val b = buttonNode()
            return b.size.height > 0 && b.boundsInRoot.height >= b.size.height - 1f && b.boundsInRoot.width >= b.size.width - 1f
        }
        var scrolls = 0
        while (!fullyVisible() && scrolls < 60) {
            var moved = false
            onMain {
                val vp = find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                moved = vp?.config?.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 150f) == true
            }
            Thread.sleep(150)
            scrolls++
            if (!moved) break
        }
        val button = buttonNode()
        val touch = button.touchBoundsInRoot
        var diag = ""
        onMain {
            val vp = find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            val r = vp?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            diag = "viewport=${vp?.boundsInRoot} scroll=${r?.value?.invoke()}/${r?.maxValue?.invoke()} buttonPos=${button.positionInRoot} touch=${button.touchBoundsInRoot}"
        }
        assertTrue("the whole action cannot be scrolled into view (visible ${button.boundsInRoot} of size ${button.size}, $scrolls scrolls, $diag, $tag)", fullyVisible())
        assertTrue("touch target ${touch.width / density}x${touch.height / density} dp is under 48 dp ($tag)",
            touch.width / density >= 47.5f && touch.height / density >= 47.5f)

        // Message wraps whole: never ellipsized, and the label is not truncated either.
        listOf(message, label).forEach { text ->
            val node = find { it.hasText(text) }!!
            var lines = 0; var ellipsized = false; var ok = false
            onMain {
                val results = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
                if (node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) == true && results.isNotEmpty()) {
                    ok = true; lines = results[0].lineCount
                    ellipsized = (0 until lines).any { results[0].isLineEllipsized(it) }
                }
            }
            assertTrue("could not read the text layout of '$text' ($tag)", ok)
            assertFalse("'$text' is ellipsized over $lines lines ($tag)", ellipsized)
        }
        android.util.Log.i("SPEECHBANNER", "$tag button=${touch.width / density}x${touch.height / density} dp scrolls=$scrolls $diag")
    }

    @Test
    fun theActionIsOfferedOnlyWhileTheMatchingMessageIsShown() {
        launch(420, 1.0f)
        val label = context.getString(R.string.speech_action_open_device_settings)
        assertNull("no action without an error", find { it.hasText(label) })
        assertFalse(viewModel.errorOffersDeviceSettings.value)

        answer(SupportResult.NotInstalledUnknownCatalog)
        assertTrue("action not shown for the not-installed message", await { find { it.hasText(label) } != null })
        assertTrue(await { viewModel.errorOffersDeviceSettings.value })

        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { helper.dismissError() }
        assertTrue("action outlived its message", await { find { it.hasText(label) } == null })
        assertTrue(await { !viewModel.errorOffersDeviceSettings.value })
    }

    @Test
    fun downloadInProgress_hasNoDeviceSettingsAction() {
        launch(420, 1.0f)
        answer(SupportResult.DownloadInProgress)
        val message = context.getString(R.string.speech_error_language_downloading)
        assertTrue(await { find { it.hasText(message) } != null })
        assertNull(find { it.hasText(context.getString(R.string.speech_action_open_device_settings)) })
    }

    @Test
    fun unsupportedDialect_pointsAtTheDialectButtonNotAtSettings_andHasNoAction() {
        launch(420, 1.0f)
        answer(SupportResult.Unsupported)
        val message = context.getString(R.string.speech_error_language_unsupported)
        assertTrue(await { find { it.hasText(message) } != null })
        assertNull(find { it.hasText(context.getString(R.string.speech_action_open_device_settings)) })
        assertFalse(message.contains("Settings"))
    }

    @Test
    fun downloadableLanguage_offersTheDeviceSettingsAction() {
        launch(420, 1.0f)
        answer(SupportResult.Supported(isInstalled = false))
        assertNotNull(
            "the download message should come with the action",
            run { await { find { it.hasText(context.getString(R.string.speech_action_open_device_settings)) } != null }; find { it.hasText(context.getString(R.string.speech_action_open_device_settings)) } }
        )
    }

    // ---- harness ----

    private fun launch(dpi: Int, fontScale: Float, shortNarrow: Boolean = false) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activityRef = activity
            WindowCompat.setDecorFitsSystemWindows(activity.window, false) // like the app: the bars are counted below, once
            activity.setContent {
                DeutschflowTheme {
                    CompositionLocalProvider(LocalDensity provides Density(dpi / 160f, fontScale)) {
                        // The app's real chrome with 3-button navigation: status bar 24 + title bar 64 above,
                        // navigation bar 80 + system navigation 48 below. The banner has to work inside it.
                        Box(
                            if (shortNarrow) Modifier.size((1080 / 3.5f).dp, (1920 / 3.5f - 216).dp)
                            else Modifier.fillMaxSize().padding(top = 88.dp, bottom = 128.dp)
                        ) {
                            TranscriptScreen(viewModel = viewModel)
                        }
                    }
                }
            }
        }
        assertTrue("screen never composed", await { find { it.hasText(context.getString(R.string.transcript_mode_type)) } != null })
    }

    private fun SemanticsNode.hasText(s: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == s } == true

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
