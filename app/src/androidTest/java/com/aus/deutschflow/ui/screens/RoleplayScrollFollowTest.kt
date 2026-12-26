package com.aus.deutschflow.ui.screens

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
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
import com.aus.deutschflow.data.local.entities.RoleplayMessageEntity
import com.aus.deutschflow.data.model.RoleplayScenarioCatalog
import com.aus.deutschflow.service.GroqHelper
import com.aus.deutschflow.service.SpeechRecognizerHelper
import com.aus.deutschflow.service.TTSHelper
import com.aus.deutschflow.service.VocabularyProcessor
import com.aus.deutschflow.ui.theme.DeutschflowTheme
import com.aus.deutschflow.ui.viewmodel.RoleplayViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Who moves the roleplay conversation when a reply lands: the real screen and ViewModel,
 * real touch events, and a partner that answers when the test says.
 *
 * The case that broke is a reply landing while the list is still gliding after a flick.
 * Compose lets nothing interrupt a finger, but any scroll may interrupt a glide, so the
 * app's own follow-scroll cut it short and took the reader back to the end.
 *
 * Hosted in a plain ComponentActivity for the reason given in [TypedDraftScreenTest].
 */
@RunWith(AndroidJUnit4::class)
class RoleplayScrollFollowTest {

    @get:Rule val store = TestPreferencesRule("roleplay-scroll-follow-test")

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var partner: Partner
    private lateinit var viewModel: RoleplayViewModel
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private lateinit var activity: ComponentActivity

    private class Partner(context: Context) : VocabularyProcessor(GroqHelper(context)) {
        @Volatile var answer = CompletableDeferred<String>()
        override suspend fun continueRoleplay(
            userInput: String,
            history: List<Pair<String, String>>,
            scenario: String,
            apiKey: String,
            learnerLevel: String?
        ): GroqHelper.RoleplayResult = GroqHelper.RoleplayResult.Success(answer.await(), "")
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking {
            store.preferences.saveApiKey("roleplay-scroll-test")
            store.preferences.setAutoPlayEnabled(false)
            repeat(SAVED) { i ->
                database.roleplayDao().insert(
                    RoleplayMessageEntity(
                        position = i,
                        scenario = RoleplayScenarioCatalog.DEFAULT_SCENARIO.id,
                        role = if (i % 2 == 0) "assistant" else "user",
                        content = "#$i " + "Wort ".repeat(18)
                    )
                )
            }
        }
        partner = Partner(context)
        viewModel = RoleplayViewModel(
            context = context,
            groqHelper = GroqHelper(context),
            speechRecognizerHelper = SpeechRecognizerHelper(context),
            preferenceManager = store.preferences,
            ttsHelper = TTSHelper(context),
            vocabularyProcessor = partner,
            roleplayDao = database.roleplayDao()
        )
        scenario = ActivityScenario.launch(ComponentActivity::class.java).onActivity {
            activity = it
            it.setContent { DeutschflowTheme { RoleplayScreen(viewModel = viewModel) } }
        }
        assertTrue("the saved conversation never opened at its end", await { SAVED - 1 in positions() })
        ask(SAVED)
    }

    @After
    fun teardown() {
        scenario?.close()
        database.close()
    }

    @Test
    fun aReplyDoesNotCutShortAFlickThatHasJustBegun() = replyDuringGlide(after = FAR_UP)

    @Test
    fun aReplyDoesNotCutShortAFlickWellUnderWay() = replyDuringGlide(after = 2 * FAR_UP)

    @Test
    fun aReplyDoesNotMoveAReaderWhoseFingerIsDown() {
        drag(FAR_UP) { answer() }
        assertKeptPlace()
    }

    @Test
    fun aReplyDoesNotMoveAReaderWhoHasStopped() {
        drag(FAR_UP)
        rest()
        answer()
        assertKeptPlace()
    }

    @Test
    fun aReaderAtTheEndIsFollowed() {
        answer()
        assertFollowed(REPLY)
    }

    @Test
    fun aReaderWhoReturnsToTheEndIsFollowedAgain() {
        drag(FAR_UP)
        rest()
        repeat(3) { drag(-FAR_UP); rest() }
        assertFollowed(SAVED)
        answer()
        assertFollowed(REPLY)
    }

    @Test
    fun jumpToLatestResumesFollowing() {
        drag(FAR_UP)
        answer()
        assertKeptPlace()
        read { node -> node.takeIf { it.isJump() }?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
        assertFollowed(REPLY)
        ask(REPLY + 1)
        assertFollowed(REPLY + 1)
    }

    /**
     * Answers on a frame in which the list is still moving, once it has gone further than
     * [after] screen heights. The finger covers [FAR_UP] of that; the rest is the glide.
     */
    private fun replyDuringGlide(after: Float) {
        val answered = CountDownLatch(1)
        onMain {
            val height = activity.window.decorView.height
            var before = positions()
            var travelled = 0f
            flick()
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    val now = positions()
                    val shared = now.keys.firstOrNull { it in before }
                    // Nothing in common with the last frame: it moved by at least a screen.
                    val moved = if (shared == null) height.toFloat() else abs(now.getValue(shared) - before.getValue(shared))
                    before = now
                    travelled += moved
                    if (moved > 0f && travelled > after * height) {
                        partner.answer.complete(REPLY_TEXT)
                        answered.countDown()
                    } else if (answered.count > 0) {
                        Choreographer.getInstance().postFrameCallback(this)
                    }
                }
            })
        }
        assertTrue("setup: the list never glided that far", answered.await(8, TimeUnit.SECONDS))
        awaitReply()
        assertKeptPlace()
    }

    private fun assertKeptPlace() {
        rest()
        assertFalse("the reader was taken to the reply", REPLY in positions())
        assertTrue("'Jump to latest' was not offered", jumpOffered())
    }

    private fun assertFollowed(message: Int) {
        assertTrue("the reader was not at message $message", await { message in positions() })
        rest()
        assertTrue("the reader did not stay at message $message", message in positions())
        assertFalse("'Jump to latest' was offered at the end", jumpOffered())
    }

    // ---- The conversation ----

    private fun ask(message: Int) {
        partner.answer = CompletableDeferred()
        onMain { viewModel.sendInput("#$message Frage") }
        assertTrue("the question never appeared", await { message in positions() })
        rest()
    }

    private fun answer() {
        partner.answer.complete(REPLY_TEXT)
        awaitReply()
    }

    private fun awaitReply() =
        assertTrue("the reply never arrived", await { viewModel.messages.value.size == REPLY + 1 && !viewModel.isProcessing.value })

    // ---- Touch ----

    /**
     * Lifts while the finger is moving, so the list glides on. The whole gesture is sent at
     * once with the times it would have had: Compose takes the speed from those, and a real
     * pause on a slow machine would read as a finger that had stopped.
     */
    private fun flick() = onMain {
        val down = SystemClock.uptimeMillis() - FLICK_STEPS * FLICK_STEP_MS
        val y = track(FAR_UP)
        send(MotionEvent.ACTION_DOWN, y(0f), down, down)
        for (step in 1..FLICK_STEPS) {
            send(MotionEvent.ACTION_MOVE, y(step / FLICK_STEPS.toFloat()), down, down + step * FLICK_STEP_MS)
        }
        send(MotionEvent.ACTION_UP, y(1f), down, down + FLICK_STEPS * FLICK_STEP_MS)
    }

    /** Holds still before lifting, so the list stops where the finger does. */
    private fun drag(distance: Float, midway: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        val y = track(distance)
        fun move(action: Int, progress: Float) = onMain { send(action, y(progress), down, SystemClock.uptimeMillis()) }
        move(MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..20) {
            Thread.sleep(10)
            move(MotionEvent.ACTION_MOVE, step / 20f)
            if (step == 10) midway()
        }
        repeat(5) { Thread.sleep(50); move(MotionEvent.ACTION_MOVE, 1f) }
        move(MotionEvent.ACTION_UP, 1f)
    }

    /** A positive [distance], in screen heights, moves the finger down: towards older messages. */
    private fun track(distance: Float): (Float) -> Float {
        val height = activity.window.decorView.height
        return { progress -> height * (0.55f - distance / 2 + distance * progress) }
    }

    private fun send(action: Int, y: Float, downTime: Long, eventTime: Long) {
        val event = MotionEvent.obtain(downTime, eventTime, action, activity.window.decorView.width / 2f, y, 0)
        activity.dispatchTouchEvent(event)
        event.recycle()
    }

    // ---- Compose semantics helpers (no compose-test rule) ----

    private fun jumpOffered() = read { node -> true.takeIf { node.isJump() } }.isNotEmpty()

    private fun SemanticsNode.isJump() =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == context.getString(R.string.roleplay_jump_to_latest) } == true

    /** The messages on screen, by number, with where each one starts. */
    private fun positions(): Map<Int, Float> = read { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        val number = text?.let { NUMBER.find(it) }?.groupValues?.get(1)?.toInt()
        if (number == null || node.boundsInRoot.height <= 0f) null else number to node.positionInRoot.y
    }.toMap()

    /** Everything is read on the main thread: a node may leave the screen at any other time. */
    private fun <T : Any> read(pick: (SemanticsNode) -> T?): List<T> {
        val found = mutableListOf<T>()
        onMain {
            fun walk(node: SemanticsNode) { pick(node)?.let(found::add); node.children.forEach(::walk) }
            composeRootIn(activity.window.decorView)?.let { walk(it.semanticsOwner.rootSemanticsNode) }
        }
        return found
    }

    /** Waits until nothing has moved for a while. */
    private fun rest() {
        var last = positions()
        var since = SystemClock.uptimeMillis()
        assertTrue("the list never came to rest", await {
            val now = positions()
            if (now != last) { last = now; since = SystemClock.uptimeMillis() }
            SystemClock.uptimeMillis() - since >= 500
        })
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    private fun await(timeoutMs: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) { if (condition()) return true; Thread.sleep(50) }
        return false
    }

    private fun composeRootIn(view: View): ViewRootForTest? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeRootIn(view.getChildAt(it)) }
        else -> null
    }

    private companion object {
        /** Messages already in the conversation; the test's question is the next one. */
        const val SAVED = 40
        const val REPLY = SAVED + 1
        const val FAR_UP = 0.3f
        const val FLICK_STEPS = 8
        const val FLICK_STEP_MS = 10L
        val REPLY_TEXT = "#$REPLY " + "Noch ein Satz. ".repeat(12)
        val NUMBER = Regex("^#(\\d+) ")
    }
}
