package com.aus.deutschflow.ui.screens

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.ui.platform.LocalDensity
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.data.local.entities.VocabularyEntity
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SRSEngine
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.StudyViewModel
import com.aus.deutschflow.ui.viewmodel.VocabularyViewModel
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

/**
 * v1.2.3 post-QA fixes, on the real screens in a window of a chosen size:
 *
 *  - DF-Q-007: Study in landscape with the voice-error banner showing keeps a readable card and reachable grade buttons.
 *  - DF-Q-010: the Library "Add a word" button never covers a row's "More actions" / "Speak".
 *  - DF-Q-008: the backup passphrase dialog says plainly that a blank passphrase is unencrypted.
 *
 * Real ViewModels, in-memory database, isolated preferences, no network.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class PatchV123UiTest {

    @get:Rule val store = TestPreferencesRule("patch-v123-ui-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private var scenario: ActivityScenario<ComponentActivity>? = null

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() { scenario?.close(); database.close() }

    private fun seed(count: Int) = runBlocking {
        repeat(count) { database.vocabularyDao().save(VocabularyEntity(germanText = "Wort$it", englishTranslation = "word$it")) }
    }

    /** Opt-in evidence: `-e v123ShotDir /data/local/tmp/v123` also takes a screenshot of each screen under test. */
    private val shotDir: String? = InstrumentationRegistry.getArguments().getString("v123ShotDir")

    private fun host(width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            activity.setContent {
                // Evidence runs use the real window (real rotation); ordinary runs use the fixed window size.
                DeutschflowTheme { Box(if (shotDir != null) Modifier.fillMaxSize() else Modifier.size(width.dp, height.dp)) { content() } }
            }
        }
    }

    private fun shot(name: String) {
        val dir = shotDir ?: return
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun sh(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd)).use { it.readBytes() }
        sh("mkdir -p $dir"); Thread.sleep(400); sh("screencap -p $dir/$name.png")
    }

    // ---- DF-Q-007 -------------------------------------------------------------------------------

    private fun studyLandscapeWithBanner(width: Int, height: Int) {
        seed(3)
        val tts = TTSHelper(context)
        val vm = StudyViewModel(
            database = database, vocabularyDao = database.vocabularyDao(), userStatsDao = database.userStatsDao(),
            activityDao = database.activityDao(), preferenceManager = store.preferences, ttsHelper = tts, srsEngine = SRSEngine()
        )
        host(width, height) { StudyScreen(viewModel = vm) }
        assertTrue("study never showed a card", await { find { it.text().startsWith("Wort") } != null })
        // The screen dismisses a stale error on entry; fail the voice afterwards, as a speak tap would.
        // Retried: the entry LaunchedEffect may still be pending when the first card frame is already up.
        val banner = context.getString(R.string.tts_text_too_long)
        assertTrue("the voice-error banner never showed", await {
            vm.speak("a".repeat(android.speech.tts.TextToSpeech.getMaxSpeechInputLength() + 1))
            Thread.sleep(300)
            find { it.text() == banner } != null
        })

        shot("study_landscape_tts_banner_at_rest")
        val front = find { it.text().startsWith("Wort") }!!
        val tag = "window=${width}x$height dp"
        assertTrue("the card front has no height ($tag): ${front.size}", front.size.height > 0)
        assertTrue("the card front is clipped away entirely ($tag): ${front.boundsInRoot}", front.boundsInRoot.height > 0f)
        val density = context.resources.displayMetrics.density
        // A readable card: its text is not squeezed into a sliver.
        assertTrue("the card front is only ${front.size.height / density} dp tall ($tag)", front.size.height / density >= 24f)

        // Reachable: scroll the sitting to its end, then the grade buttons must be on screen.
        scrollEverythingToTheEnd()
        val good = find { it.text().contains(context.getString(R.string.study_good)) }
        assertNotNull("no Good button in the tree ($tag)", good)
        assertTrue("the Good button cannot be brought on screen ($tag): ${good!!.boundsInRoot}", good.boundsInRoot.height > 0f)
        shot("study_landscape_tts_banner_scrolled_to_grade_buttons")
    }

    @Test fun studyLandscape_phone_withTheVoiceErrorBanner() = studyLandscapeWithBanner(740, 340)
    @Test fun studyLandscape_shortPhone_withTheVoiceErrorBanner() = studyLandscapeWithBanner(640, 300)

    /** The grade buttons are at the end of the scrolling sitting; the next word must not be left above the screen. */
    @Test
    fun studyLandscape_theNextCardStartsAtTheTop() = nextCardStartsAtTheTop(cards = 3, R.string.study_good)

    /** Again on the only card deals the same word back: still a new card to answer. */
    @Test
    fun studyLandscape_theOnlyCardDealtBackStartsAtTheTop() = nextCardStartsAtTheTop(cards = 1, R.string.study_again)

    private fun nextCardStartsAtTheTop(cards: Int, grade: Int) {
        seed(cards)
        runBlocking { store.preferences.setAutoPlayEnabled(false) }
        val vm = StudyViewModel(
            database = database, vocabularyDao = database.vocabularyDao(), userStatsDao = database.userStatsDao(),
            activityDao = database.activityDao(), preferenceManager = store.preferences, ttsHelper = TTSHelper(context), srsEngine = SRSEngine()
        )
        host(640, 300) { StudyScreen(viewModel = vm) }
        // Both sides show the German word; only the back shows the translation.
        fun turned() = find { it.text().startsWith("word") } != null
        fun wholeWordOnScreen() = find { it.text().startsWith("Wort") }.let {
            it != null && it.size.height > 0 && it.boundsInRoot.height >= it.size.height - 0.5f
        }
        assertTrue("study never showed a card", await { find { it.text().startsWith("Wort") } != null })
        val answered = vm.studyList.value[vm.currentIndex.value]

        onMain { vm.flipCard() }
        assertTrue("the card never turned", await { turned() })
        scrollEverythingToTheEnd()
        val label = context.getString(grade)
        onMain {
            val button = generateSequence(find { it.text() == label }) { it.parent }.first { it.config.contains(SemanticsActions.OnClick) }
            button.config[SemanticsActions.OnClick].action!!.invoke()
        }

        assertTrue("the next card was never dealt", await { vm.studyList.value.getOrNull(vm.currentIndex.value).let { it != null && it != answered } })
        assertTrue("the next card never showed its front", await { !turned() })
        assertTrue("the next word is not on screen: ${find { it.text().startsWith("Wort") }?.boundsInRoot}", await(3_000) { wholeWordOnScreen() })
    }

    /**
     * A realistic portrait phone: 1080x1920 @ 420 dpi leaves about 490 dp of window height for Study inside the
     * Scaffold. Without a voice error the sitting must keep its weighted card and show the card, all four
     * grade buttons and Skip at once, with no scrolling.
     */
    @Test
    fun studyPortrait_keepsItsWeightedCardWithoutScrollingTheSitting() {
        seed(3)
        // Auto-play defaults to on and speaks each new card. On an image without a speech engine or a German
        // voice that raises the voice-error banner by itself (it did on the CI "default" image), which is a
        // different layout (DF-Q-007's banner case, covered below). Turn it off so this tests the no-banner case.
        runBlocking { store.preferences.setAutoPlayEnabled(false) }
        val vm = StudyViewModel(
            database = database, vocabularyDao = database.vocabularyDao(), userStatsDao = database.userStatsDao(),
            activityDao = database.activityDao(), preferenceManager = store.preferences, ttsHelper = TTSHelper(context), srsEngine = SRSEngine()
        )
        host(380, 490) { StudyScreen(viewModel = vm) }
        assertTrue("study never showed a card", await { find { it.text().startsWith("Wort") } != null })
        Thread.sleep(1500)
        val voiceErrors = listOf(R.string.tts_no_engine, R.string.tts_no_german, R.string.tts_playback_failed, R.string.tts_text_too_long).map { context.getString(it) }
        assertTrue("a voice-error banner is showing, so this is not the no-banner layout", find { n -> voiceErrors.any { n.text() == it } } == null)
        val density = context.resources.displayMetrics.density
        val windowBottom = 490 * density
        val front = find { it.text().startsWith("Wort") }!!
        assertTrue("the card front is only partly on screen: ${front.boundsInRoot} of ${front.size}", front.boundsInRoot.height >= front.size.height - 0.5f)
        fun fullyOnScreen(label: String, n: SemanticsNode?) {
            assertNotNull("no $label in the tree", n)
            assertTrue("$label needs scrolling: ${n!!.boundsInRoot} of ${n.size}", n.boundsInRoot.height >= n.size.height - 0.5f && n.boundsInRoot.height > 0f)
            assertTrue("$label is below the 490 dp window: ${n.boundsInRoot}", n.boundsInRoot.bottom <= windowBottom + 0.5f)
        }
        listOf(R.string.study_again, R.string.study_hard, R.string.study_good, R.string.study_easy).forEach { id ->
            fullyOnScreen(context.getString(id), find { it.text().contains(context.getString(id)) })
        }
        fullyOnScreen("Skip card", find { it.text().contains("Skip") })
        // The card sits above the grade buttons (weighted layout), not underneath them.
        assertTrue("the card overlaps the grade buttons", front.boundsInRoot.bottom <= find { it.text().contains(context.getString(R.string.study_good)) }!!.boundsInRoot.top)
        shot("study_portrait_490dp")
    }

    /** The same phone with a voice-error banner showing: the sitting scrolls, the card stays readable, every grade is reachable. */
    @Test
    fun studyPortrait_withVoiceErrorBanner_keepsCardReadableAndGradesReachable() {
        seed(3)
        runBlocking { store.preferences.setAutoPlayEnabled(false) }
        val tts = TTSHelper(context)
        val vm = StudyViewModel(
            database = database, vocabularyDao = database.vocabularyDao(), userStatsDao = database.userStatsDao(),
            activityDao = database.activityDao(), preferenceManager = store.preferences, ttsHelper = tts, srsEngine = SRSEngine()
        )
        host(380, 490) { StudyScreen(viewModel = vm) }
        assertTrue("study never showed a card", await { find { it.text().startsWith("Wort") } != null })
        val banner = context.getString(R.string.tts_text_too_long)
        assertTrue("the voice-error banner never showed", await {
            vm.speak("a".repeat(android.speech.tts.TextToSpeech.getMaxSpeechInputLength() + 1))
            Thread.sleep(300)
            find { it.text() == banner } != null
        })
        val density = context.resources.displayMetrics.density
        val front = find { it.text().startsWith("Wort") }!!
        assertTrue("the card front is only ${front.size.height / density} dp tall", front.size.height / density >= 24f && front.boundsInRoot.height > 0f)
        scrollEverythingToTheEnd()
        listOf(R.string.study_again, R.string.study_hard, R.string.study_good, R.string.study_easy).forEach { id ->
            val n = find { it.text().contains(context.getString(id)) }
            assertNotNull("no ${context.getString(id)} button in the tree", n)
            assertTrue("${context.getString(id)} cannot be brought on screen: ${n!!.boundsInRoot}", n.boundsInRoot.height >= n.size.height - 0.5f && n.boundsInRoot.height > 0f)
        }
    }

    private fun scrollEverythingToTheEnd() {
        onMain {
            all { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.config.getOrNull(SemanticsActions.ScrollBy) != null }
                .forEach { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 100_000f) }
        }
        Thread.sleep(700)
    }

    // ---- DF-Q-010 -------------------------------------------------------------------------------

    private fun libraryNeverCoversRowActions(width: Int, height: Int, fontScale: Float = 1f) {
        seed(12)
        val vm = VocabularyViewModel(
            vocabularyDao = database.vocabularyDao(), vocabularyProcessor = VocabularyProcessor(GroqHelper(context)),
            ttsHelper = TTSHelper(context), widgetUpdater = WidgetUpdater(context)
        )
        host(width, height) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                VocabularyScreen(windowSizeClass = WindowSizeClass.calculateFromSize(DpSize(width.dp, height.dp)), viewModel = vm)
            }
        }
        val more = context.getString(R.string.library_more_actions)
        assertTrue("library never showed rows", await { all(merged = true) { it.desc() == more }.isNotEmpty() })
        val tag = "window=${width}x$height dp, font ${fontScale}x"
        val density = context.resources.displayMetrics.density
        fun check(phase: String) {
            val add = all(merged = true) { it.desc() == context.getString(R.string.library_add_word) }
            assertEquals("exactly one Add a word control ($tag, $phase): " + add.joinToString { "${it.boundsInRoot} ${it.size} click=${it.config.contains(SemanticsActions.OnClick)} role=${it.config.getOrNull(SemanticsProperties.Role)}" }, 1, add.size)
            val a = add.single()
            // Fully inside the window, never squeezed or pushed off an edge by wide chips or large text.
            a.touchBoundsInRoot.let {
                assertTrue("Add a word is not fully inside the ${width}x$height dp window: $it ($tag, $phase)",
                    it.left >= -0.5f && it.top >= -0.5f && it.right <= width * density + 0.5f && it.bottom <= height * density + 0.5f)
            }
            fun big(n: SemanticsNode) = n.touchBoundsInRoot.let { it.width / density >= 47.5f && it.height / density >= 47.5f }
            assertTrue("Add a word touch target is ${a.touchBoundsInRoot} ($tag)", big(a))
            val rowActions = all(merged = true) {
                it.desc() == more || it.desc() == context.getString(R.string.action_speak)
            }
            assertTrue("no row actions visible ($tag, $phase)", rowActions.isNotEmpty())
            rowActions.forEach { r ->
                val b = r.boundsInRoot
                if (b.height <= 0f) return@forEach   // a row scrolled out of view, not covered
                // boundsInRoot is the part of the control that is actually on screen (clipped to the list viewport);
                // touchBoundsInRoot is not clipped, so a row half scrolled under the header would report a false overlap.
                assertFalse("'${r.desc()}' visible at $b is overlapped by Add a word at ${a.touchBoundsInRoot} ($tag, $phase)",
                    b.overlaps(a.touchBoundsInRoot))
                val clipped = b.height < r.size.height - 0.5f   // the row is cut by the viewport edge, not undersized
                // Row targets are measured at rest only: at the end of the list the expanded touch area of the last
                // row is cut by the viewport, which says nothing about the control's size.
                if (phase == "at rest") assertTrue("'${r.desc()}' touch target is ${r.touchBoundsInRoot} ($tag, $phase)", clipped || big(r))
            }
        }
        check("at rest")
        shot("library_${if (width > height) "landscape" else "portrait"}_at_rest")
        scrollEverythingToTheEnd()
        check("scrolled to the end")
        shot("library_${if (width > height) "landscape" else "portrait"}_scrolled_to_end")
    }

    @Test fun library_portrait_neverCoversRowActions() = libraryNeverCoversRowActions(380, 760)
    @Test fun library_landscape_neverCoversRowActions() = libraryNeverCoversRowActions(780, 360)
    @Test fun library_narrowPortrait_font2_keepsAddWordWholeAndUncovered() = libraryNeverCoversRowActions(300, 600, fontScale = 2f)
    @Test fun library_landscape_font2_keepsAddWordWholeAndUncovered() = libraryNeverCoversRowActions(640, 320, fontScale = 2f)

    /** An empty library offers one way to add a word (the empty state's), not two. */
    @Test
    fun library_empty_offersExactlyOneAddAWordControl() {
        val vm = VocabularyViewModel(
            vocabularyDao = database.vocabularyDao(), vocabularyProcessor = VocabularyProcessor(GroqHelper(context)),
            ttsHelper = TTSHelper(context), widgetUpdater = WidgetUpdater(context)
        )
        host(380, 760) { VocabularyScreen(windowSizeClass = WindowSizeClass.calculateFromSize(DpSize(380.dp, 760.dp)), viewModel = vm) }
        val add = context.getString(R.string.library_add_word)
        assertTrue("the empty library never offered Add a word", await { all(merged = true) { it.text() == add || it.desc() == add }.isNotEmpty() })
        Thread.sleep(600)
        val found = all(merged = true) { it.text() == add || it.desc() == add }
        assertEquals("exactly one Add a word control in an empty library: " + found.joinToString { "${it.boundsInRoot}" }, 1, found.size)
    }

    // ---- DF-Q-008 -------------------------------------------------------------------------------

    @Test
    fun theExportDialogWarnsThatABlankPassphraseIsUnencrypted() {
        host(380, 700) { ExportPassphraseDialog(passphrase = "", onPassphraseChange = {}, onDismiss = {}, onConfirm = {}) }
        val warning = context.getString(R.string.settings_backup_plain_warning)
        assertTrue("the plaintext warning is not shown", await { find { it.text() == warning } != null })
        assertTrue("the blank-passphrase hint is still shown", find { it.text() == context.getString(R.string.settings_backup_passphrase_hint) } != null)
        assertTrue("Continue is still offered", find { it.text() == context.getString(R.string.settings_backup_passphrase_confirm) } != null)
        shot("settings_export_passphrase_dialog_warning")
    }

    // ---- semantics plumbing ---------------------------------------------------------------------

    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: ""
    private fun SemanticsNode.desc() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: ""
    private fun androidx.compose.ui.geometry.Rect.overlaps(o: androidx.compose.ui.geometry.Rect) = overlap(o).let { it.width > 0f && it.height > 0f }
    private fun androidx.compose.ui.geometry.Rect.overlap(o: androidx.compose.ui.geometry.Rect) = intersect(o)

    /** Every composed node of every Compose root, including dialogs (their own window). */
    private fun all(merged: Boolean = false, pred: (SemanticsNode) -> Boolean): List<SemanticsNode> {
        val found = mutableListOf<SemanticsNode>()
        onMain {
            // The activity's own root and every dialog window's root, each once (the window manager lists them all).
            val seen = java.util.IdentityHashMap<ViewRootForTest, Boolean>()
            (roots(activityOf().window.decorView) + dialogRoots).forEach { root ->
                if (seen.put(root, true) != null) return@forEach
                fun walk(n: SemanticsNode) { if (pred(n)) found += n; n.children.forEach(::walk) }
                walk(if (merged) root.semanticsOwner.rootSemanticsNode else root.semanticsOwner.unmergedRootSemanticsNode)
            }
        }
        return found
    }

    private val dialogRoots: List<ViewRootForTest>
        get() = try {
            val cls = Class.forName("android.view.WindowManagerGlobal")
            val g = cls.getMethod("getInstance").invoke(null)
            val f = cls.getDeclaredField("mViews").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (f.get(g) as List<View>).flatMap { roots(it) }
        } catch (e: Exception) { emptyList() }

    private fun roots(v: View): List<ViewRootForTest> = when (v) {
        is ViewRootForTest -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { roots(v.getChildAt(it)) }
        else -> emptyList()
    }

    private var activityRef: ComponentActivity? = null
    private fun activityOf(): ComponentActivity {
        if (activityRef == null) scenario!!.onActivity { activityRef = it }
        return activityRef!!
    }

    private fun find(pred: (SemanticsNode) -> Boolean): SemanticsNode? = all(pred = pred).firstOrNull()

    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block() else scenario!!.onActivity { block() }
    }

    private fun await(timeoutMs: Long = 10_000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return false
    }
}
