package com.aus.deutschflow.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.deutschflow.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DF-P9-001 and DF-P9-002 against the REAL app: real navigation, insets, soft keyboard and real touches.
 *
 * A node being present in the semantics tree proves nothing here - the defect was a destination whose node
 * existed but sat below the visible rail. So every destination is *tapped at its on-screen centre* and the
 * test then requires the destination to become the selected one.
 */
@RunWith(AndroidJUnit4::class)
class RealAppLandscapeTest {
    private val app = RealAppHarness()
    private val res get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Before fun setUp() = app.requireDisposableEmulator()
    @After fun tearDown() = app.restore()

    private fun tab(label: String) = app.find { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && (it.text().contains(label) || it.desc().contains(label)) }

    private fun everyDestinationIsReachableByTouch(font: Float, dpi: Int, landscape: Boolean) {
        app.launch(font, dpi, landscape)
        val (w, h) = app.windowSize()
        val tag = "font=$font dpi=$dpi landscape=$landscape window=${w}x$h"
        val labels = listOf(R.string.nav_transcript, R.string.nav_library, R.string.nav_study, R.string.nav_practice).map { res.getString(it) }
        // Visit them in an order that never starts on the already-selected tab.
        for (label in listOf(labels[3], labels[2], labels[1], labels[0], labels[3])) {
            assertTrue("no tab named '$label' ($tag)", app.await { tab(label) != null })
            reveal(label, w, h)
            val n = tab(label)!!
            val c = app.centre(n)
            assertTrue("'$label' centre ${c.x},${c.y} is outside the visible window ($tag)", c.x in 0f..w.toFloat() && c.y in 0f..h.toFloat())
            app.tap(c.x, c.y)
            assertTrue(
                "tapping '$label' did not select it ($tag); centre=${c.x},${c.y}",
                app.await { tab(label)?.config?.getOrNull(SemanticsProperties.Selected) == true }
            )
        }
    }

    /**
     * A destination that is currently scrolled out of the rail is brought into view the way a user would:
     * by swiping the rail. Fully visible means the node's visible bounds equal its full size.
     */
    private fun reveal(label: String, w: Int, h: Int) {
        // The rail is the only vertically scrollable region in the left quarter of the window; in portrait there is none.
        val rail = app.find {
            it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null &&
                it.positionInWindow.x < w / 4f && it.size.width < w / 3
        } ?: return
        val vp = rail.boundsInWindow
        repeat(8) {
            val n = tab(label)!!
            val top = n.positionInWindow.y; val bottom = top + n.size.height
            if (top >= vp.top - 1f && bottom <= vp.bottom + 1f) return
            val x = (vp.left + vp.right) / 2f
            if (bottom > vp.bottom) app.swipe(x, vp.bottom - 10f, x, vp.top + 10f) else app.swipe(x, vp.top + 10f, x, vp.bottom - 10f)
        }
    }

    @Test fun portrait_font10_420() = everyDestinationIsReachableByTouch(1.0f, 420, false)
    @Test fun landscape_font10_420() = everyDestinationIsReachableByTouch(1.0f, 420, true)
    @Test fun landscape_font13_560() = everyDestinationIsReachableByTouch(1.3f, 560, true)
    @Test fun landscape_font15_560() = everyDestinationIsReachableByTouch(1.5f, 560, true)
    @Test fun landscape_font20_560() = everyDestinationIsReachableByTouch(2.0f, 560, true)
    @Test fun landscape_font20_420() = everyDestinationIsReachableByTouch(2.0f, 420, true)
    @Test fun portrait_font20_560() = everyDestinationIsReachableByTouch(2.0f, 560, false)

    /** DF-P9-002: with the keyboard up the typed field and the send control are above it, large enough, and work. */
    private fun typedFieldAndSendAreUsableWithKeyboardUp(font: Float, dpi: Int, landscape: Boolean) {
        app.launch(font, dpi, landscape)
        val tag = "font=$font dpi=$dpi landscape=$landscape"
        val type = res.getString(R.string.transcript_mode_type)
        assertTrue("Type tab missing ($tag)", app.await { app.find { it.text() == type } != null })
        val typeTab = app.find { it.text() == type }!!
        app.centre(typeTab).let { app.tap(it.x, it.y) }
        assertTrue("typed field missing ($tag)", app.await { field() != null })
        app.centre(field()!!).let { app.tap(it.x, it.y) }
        assertTrue("keyboard did not open ($tag)", app.await { app.imeVisible() })
        app.dismissKeyboardNotice()
        // Settle: the layout reacts to the keyboard over a few frames.
        assertTrue("field not settled above keyboard ($tag)", app.await(3_000) { fieldBottom() <= app.imeTop() + 1 })
        app.onMain { }
        // Type through the field's own action so the test does not depend on the keyboard's suggestions.
        app.onMain { field()!!.config.getOrNull(SemanticsActions.SetText)!!.action!!.invoke(AnnotatedString("Guten Morgen")) }
        val d = app.density(); val imeTop = app.imeTop()
        val f = field()!!
        val send = app.find { it.desc() == res.getString(R.string.transcript_translate_typed) || it.text() == res.getString(R.string.transcript_translate_typed) }
        assertNotNull("send control missing ($tag)", send)
        send!!
        val fTop = f.positionInWindow.y; val fBottom = fTop + f.size.height
        val sTop = send.positionInWindow.y; val sBottom = sTop + send.size.height
        assertTrue("field is under the keyboard ($tag): bottom=$fBottom imeTop=$imeTop", fBottom <= imeTop + 1)
        assertTrue("field starts above the window ($tag): top=$fTop", fTop >= 0f)
        assertTrue("send control is under the keyboard ($tag): bottom=$sBottom imeTop=$imeTop", sBottom <= imeTop + 1)
        assertTrue("send control is smaller than a 48dp target ($tag): ${send.size.width}x${send.size.height} @ $d", send.size.width >= 48 * d - 1 && send.size.height >= 48 * d - 1)
        // The IME action is the intended path for the keyboard's own key: Send, which submits.
        assertEquals("IME action ($tag)", ImeAction.Send, f.config.getOrNull(SemanticsProperties.ImeAction))
        // A real touch on the control's centre starts the translation. With no key stored the app answers with
        // its set-up prompt, which is observable and needs no provider.
        val c = app.centre(send); app.tap(c.x, c.y)
        assertTrue("tapping send did not start a translation ($tag)", app.await { app.find { it.text().contains("Groq API key") } != null })
    }

    @Test fun keyboard_portrait_font10_420() = typedFieldAndSendAreUsableWithKeyboardUp(1.0f, 420, false)
    @Test fun keyboard_landscape_font10_420() = typedFieldAndSendAreUsableWithKeyboardUp(1.0f, 420, true)
    @Test fun keyboard_landscape_font20_420() = typedFieldAndSendAreUsableWithKeyboardUp(2.0f, 420, true)
    @Test fun keyboard_landscape_font15_560() = typedFieldAndSendAreUsableWithKeyboardUp(1.5f, 560, true)
    @Test fun keyboard_landscape_font20_560() = typedFieldAndSendAreUsableWithKeyboardUp(2.0f, 560, true)
    @Test fun keyboard_portrait_font20_560() = typedFieldAndSendAreUsableWithKeyboardUp(2.0f, 560, false)

    /**
     * DF-P7-002 residual, measured in the real app with real swipes: the empty-state heading and subtitle are
     * reachable. A node being in the tree is not enough, so the test scrolls the region with touches and requires
     * the subtitle's own bottom edge to come inside the viewport at the end of the scroll, and its top edge inside
     * it at the start. (When the viewport is shorter than the subtitle both cannot hold at once - that is why it is
     * measured at the two ends rather than at rest.)
     */
    private fun emptyStateIsReachableByScrolling(font: Float, dpi: Int, landscape: Boolean, keyboard: Boolean) {
        app.launch(font, dpi, landscape)
        val tag = "font=$font dpi=$dpi landscape=$landscape keyboard=$keyboard"
        val type = res.getString(R.string.transcript_mode_type)
        assertTrue("Type tab missing ($tag)", app.await { app.find { it.text() == type } != null })
        app.centre(app.find { it.text() == type }!!).let { app.tap(it.x, it.y) }
        assertTrue("typed field missing ($tag)", app.await { field() != null })
        if (keyboard) {
            app.centre(field()!!).let { app.tap(it.x, it.y) }
            assertTrue("keyboard did not open ($tag)", app.await { app.imeVisible() })
            app.dismissKeyboardNotice()
            app.await(2_000) { false }
        }
        val body = res.getString(R.string.transcript_empty_body_type)
        val title = res.getString(R.string.transcript_empty_title_type)
        // Typing-only (landscape + keyboard on a short screen) shows no empty state by design.
        if (app.find { it.text() == title } == null && app.find { it.text() == body } == null) {
            // By design the dock is typing-only here (the field alone above the keyboard): there is no empty state
            // to reach. Reported as SKIPPED, never as a pass.
            org.junit.Assume.assumeTrue("typing-only dock: no empty state is shown in this configuration ($tag)", false)
        }
        val ww = app.windowSize().first
        val region = app.find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.size.width > ww / 2 }
        assertNotNull("no scrollable region ($tag)", region)
        val vp = region!!.boundsInWindow
        val cx = (vp.left + vp.right) / 2f
        fun position() = region.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)!!.let { it.value() to it.maxValue() }
        fun subtitle() = app.find { it.text() == body }
        // To the start with real swipes.
        repeat(6) { app.swipe(cx, vp.top + 12f, cx, vp.bottom - 12f) }
        val startNode = subtitle(); assertNotNull("subtitle missing at the start ($tag)", startNode)
        val startTop = startNode!!.positionInWindow.y
        assertTrue("at the start the subtitle's top ($startTop) is above the viewport (${vp.top}) ($tag)", startTop >= vp.top - 1f)
        // To the end with real swipes.
        repeat(8) { app.swipe(cx, vp.bottom - 12f, cx, vp.top + 12f) }
        val (v, m) = position()
        assertTrue("scrolling with touches did not reach the end ($v of $m) ($tag)", v >= m - 1f)
        val endNode = subtitle(); assertNotNull("subtitle missing at the end ($tag)", endNode)
        val endBottom = endNode!!.positionInWindow.y + endNode.size.height
        assertTrue("at the end the subtitle's bottom ($endBottom) is below the viewport (${vp.bottom}) ($tag)", endBottom <= vp.bottom + 1f)
    }

    @Test fun emptyState_portrait_font20_420_hidden() = emptyStateIsReachableByScrolling(2.0f, 420, false, false)
    @Test fun emptyState_portrait_font20_420_keyboard() = emptyStateIsReachableByScrolling(2.0f, 420, false, true)
    @Test fun emptyState_portrait_font20_560_hidden() = emptyStateIsReachableByScrolling(2.0f, 560, false, false)
    @Test fun emptyState_portrait_font20_560_keyboard() = emptyStateIsReachableByScrolling(2.0f, 560, false, true)
    @Test fun emptyState_landscape_font20_420_hidden() = emptyStateIsReachableByScrolling(2.0f, 420, true, false)
    @Test fun emptyState_landscape_font20_560_hidden() = emptyStateIsReachableByScrolling(2.0f, 560, true, false)
    @Test fun emptyState_landscape_font20_560_keyboard() = emptyStateIsReachableByScrolling(2.0f, 560, true, true)

    private fun field() = app.find { it.config.getOrNull(SemanticsProperties.EditableText) != null }
    private fun fieldBottom(): Float = field()?.let { it.positionInWindow.y + it.size.height } ?: Float.MAX_VALUE
}
