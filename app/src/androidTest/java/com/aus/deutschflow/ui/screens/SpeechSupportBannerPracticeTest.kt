package com.aus.deutschflow.ui.screens

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import com.aus.deutschflow.TestPreferencesRule
import com.aus.deutschflow.data.local.AppDatabase
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.SupportResult
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.PracticeViewModel
import com.aus.deutschflow.ui.viewmodel.RoleplayViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The "German speech is not installed" banner on the two Practice tabs.
 *
 * They show the same recogniser messages as Transcript, but used to leave out its "Open device settings"
 * action. Real screen, ViewModels and helpers; the support answer is injected as in
 * [TranscriptSpeechSupportBannerTest], so nothing records and nothing talks to the network.
 */
@RunWith(AndroidJUnit4::class)
class SpeechSupportBannerPracticeTest {

    @get:Rule val store = TestPreferencesRule("speech-support-banner-practice-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var shadowingHelper: SpeechRecognizerHelper
    private lateinit var roleplayHelper: SpeechRecognizerHelper
    private lateinit var recognizer: SpeechRecognizer
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private lateinit var activity: ComponentActivity

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { store.preferences.saveApiKey(""); store.preferences.setAutoPlayEnabled(false) }
        shadowingHelper = SpeechRecognizerHelper(context)
        roleplayHelper = SpeechRecognizerHelper(context)
        val practice = PracticeViewModel(
            context = context,
            speechRecognizerHelper = shadowingHelper,
            vocabularyDao = database.vocabularyDao(),
            preferenceManager = store.preferences,
            ttsHelper = TTSHelper(context)
        )
        val roleplay = RoleplayViewModel(
            context = context,
            groqHelper = GroqHelper(context),
            speechRecognizerHelper = roleplayHelper,
            preferenceManager = store.preferences,
            ttsHelper = TTSHelper(context),
            vocabularyProcessor = VocabularyProcessor(GroqHelper(context)),
            roleplayDao = database.roleplayDao()
        )
        InstrumentationRegistry.getInstrumentation()
            .runOnMainSync { recognizer = SpeechRecognizer.createSpeechRecognizer(context) }
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity {
            activity = it
            it.setContent {
                DeutschflowTheme { PracticeScreen(viewModel = practice, roleplayViewModel = roleplay) }
            }
        }
        assertTrue("screen never composed", await { find(R.string.roleplay_tab) != null })
    }

    @After
    fun teardown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            runCatching { recognizer.destroy() }
            shadowingHelper.destroy()
            roleplayHelper.destroy()
        }
        scenario?.close()
        database.close()
    }

    @Test fun repetition_offersDeviceSettingsOnlyWhileTheyAreTheFix() = offersTheAction(shadowingHelper)

    @Test
    fun roleplay_offersDeviceSettingsOnlyWhileTheyAreTheFix() {
        onMain { find(R.string.roleplay_tab)!!.clickable().config[SemanticsActions.OnClick].action!!.invoke() }
        assertTrue("the Roleplay tab never opened", await { find(R.string.practice_listen_repeat) == null })
        offersTheAction(roleplayHelper)
    }

    private fun offersTheAction(helper: SpeechRecognizerHelper) {
        val action = R.string.speech_action_open_device_settings

        answer(helper, SupportResult.NotInstalledUnknownCatalog)
        assertTrue("the not-installed message never appeared", await { find(R.string.speech_error_language_not_installed) != null })
        assertTrue("the not-installed message came without its action", await { find(action) != null })
        onMain { find(action)!!.clickable() }

        // Another dialect is the fix for this one, not Android's settings.
        answer(helper, SupportResult.Unsupported)
        assertTrue("the unsupported message never appeared", await { find(R.string.speech_error_language_unsupported) != null })
        assertTrue("the action outlived its message", await { find(action) == null })

        answer(helper, SupportResult.Supported(isInstalled = false))
        assertTrue("the download message came without its action", await { find(action) != null })

        InstrumentationRegistry.getInstrumentation().runOnMainSync { helper.dismissError() }
        assertTrue("the action outlived the banner", await { find(action) == null })
        assertNull(find(R.string.speech_error_language_unavailable))
    }

    private fun answer(helper: SpeechRecognizerHelper, result: SupportResult) =
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            helper.handleSupportResult(recognizer, Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), helper.currentGeneration, result)
        }

    // ---- semantics plumbing ----

    /** The node itself or the nearest parent that can be clicked. */
    private fun SemanticsNode.clickable(): SemanticsNode =
        generateSequence(this) { it.parent }.first { it.config.contains(SemanticsActions.OnClick) }

    private fun find(text: Int): SemanticsNode? {
        val wanted = context.getString(text)
        var found: SemanticsNode? = null
        onMain {
            fun walk(node: SemanticsNode) {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == wanted } == true) found = node
                node.children.forEach(::walk)
            }
            composeRootIn(activity.window.decorView)?.let { walk(it.semanticsOwner.unmergedRootSemanticsNode) }
        }
        return found
    }

    private fun composeRootIn(view: View): ViewRootForTest? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeRootIn(view.getChildAt(it)) }
        else -> null
    }

    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else requireNotNull(scenario).onActivity { block() }
    }

    private fun await(timeoutMs: Long = 8_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) { if (condition()) return true; Thread.sleep(100) }
        return false
    }
}
