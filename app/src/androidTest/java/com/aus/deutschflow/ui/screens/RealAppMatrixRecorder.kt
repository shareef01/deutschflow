package com.aus.deutschflow.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Evidence recorder for the 32-configuration matrix (font 1.0/1.3/1.5/2.0 x density 420/560 x portrait/landscape x
 * keyboard hidden/visible) against the REAL app. Opt-in (`-e runMatrix true`) because it is slow and changes system
 * font scale, density and rotation; emulator + airplane mode only. Writes one JSON line and one screenshot per cell
 * under the test package's external files dir, then fails if any cell recorded a failed check, so nothing is
 * hidden by the recording. No provider is reached: the app answers the translation with its no-key prompt.
 */
@RunWith(AndroidJUnit4::class)
class RealAppMatrixRecorder {
    private val app = RealAppHarness()
    private val res get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Before fun setUp() {
        assumeTrue("opt-in evidence recorder: pass -e runMatrix true", InstrumentationRegistry.getArguments().getString("runMatrix") == "true")
        app.requireDisposableEmulator()
    }
    @After fun tearDown() = app.restore()

    private fun tab(label: String) = app.find { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && (it.text() == label || it.desc() == label) }
    private fun field() = app.find { it.config.getOrNull(SemanticsProperties.EditableText) != null }
    private fun fieldText() = field()?.config?.getOrNull(SemanticsProperties.EditableText)?.text
    private fun sendNode() = app.find { it.desc() == res.getString(R.string.transcript_translate_typed) || it.text() == res.getString(R.string.transcript_translate_typed) }
    /** A real tap; if a keyboard-owned window swallows it (Gboard's one-off notice), dismiss that once and tap again. */
    private fun tapField() {
        assertTrue("typed field not present before tapping it", app.await(6_000) { field() != null })
        repeat(2) { attempt ->
            val c = app.centre(field()!!)
            try { app.tap(c.x, c.y); return } catch (e: AssertionError) { if (attempt == 1) throw e; app.dismissKeyboardNotice() }
        }
    }
    private fun bannerShown() = app.find { it.text().contains("Groq API key") } != null

    private fun reveal(label: String, w: Int) {
        val rail = app.find { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.positionInWindow.x < w / 4f && it.size.width < w / 3 } ?: return
        val vp = rail.boundsInWindow
        repeat(8) {
            val n = tab(label)!!; val top = n.positionInWindow.y; val bottom = top + n.size.height
            if (top >= vp.top - 1f && bottom <= vp.bottom + 1f) return
            val x = (vp.left + vp.right) / 2f
            if (bottom > vp.bottom) app.swipe(x, vp.bottom - 10f, x, vp.top + 10f) else app.swipe(x, vp.top + 10f, x, vp.bottom - 10f)
        }
    }

    @Test fun recordAllConfigurations() {
        val results = mutableListOf<JSONObject>()
        app.shell("mkdir -p ${app.OUT_DIR}")
        val labels = listOf(R.string.nav_transcript, R.string.nav_library, R.string.nav_study, R.string.nav_practice).map { res.getString(it) }
        val type = res.getString(R.string.transcript_mode_type)
        for (landscape in listOf(false, true)) for (dpi in listOf(420, 560)) for (font in listOf(1.0f, 1.3f, 1.5f, 2.0f)) {
            val cfg = "${if (landscape) "land" else "port"}_d${dpi}_f${font}"
            // ---- keyboard HIDDEN cell --------------------------------------------------------------------
            val hidden = JSONObject().put("cell", "${cfg}_kbd-hidden").put("font", font.toDouble()).put("density", dpi).put("landscape", landscape).put("keyboard", false)
            val failures = mutableListOf<String>()
            try {
                app.launch(font, dpi, landscape)
                val (w, h) = app.windowSize(); hidden.put("window", "${w}x$h")
                // typed input
                assertTrue("Type tab ($cfg)", app.await { app.find { it.text() == type } != null })
                app.centre(app.find { it.text() == type }!!).let { app.tap(it.x, it.y) }
                assertTrue("field ($cfg)", app.await { field() != null })
                val f = field()!!
                hidden.put("fieldBounds", "${f.positionInWindow.x.toInt()},${f.positionInWindow.y.toInt()} ${f.size.width}x${f.size.height}")
                val fieldInWindow = f.positionInWindow.y >= 0 && f.positionInWindow.y + f.size.height <= h
                hidden.put("fieldFullyInWindow", fieldInWindow); if (!fieldInWindow) failures += "field outside window"
                hidden.put("imeActionSend", f.config.getOrNull(SemanticsProperties.ImeAction) == ImeAction.Send); if (f.config.getOrNull(SemanticsProperties.ImeAction) != ImeAction.Send) failures += "ime action"
                app.onMain { field()!!.config.getOrNull(SemanticsActions.SetText)!!.action!!.invoke(AnnotatedString("Guten Morgen")) }
                val s = sendNode(); hidden.put("translateControlPresent", s != null)
                if (s == null) failures += "translate control missing" else {
                    val d = app.density(); val top = s.positionInWindow.y; val bottom = top + s.size.height
                    hidden.put("translateBounds", "${s.positionInWindow.x.toInt()},${top.toInt()} ${s.size.width}x${s.size.height}")
                    val visible = top >= 0 && bottom <= h; hidden.put("translateFullyVisible", visible); if (!visible) failures += "translate not fully visible"
                    val big = s.size.height >= 48 * d - 1 && s.size.width >= 48 * d - 1; hidden.put("translateTarget48dp", big); if (!big) failures += "translate < 48dp"
                    val c = app.centre(s); app.tap(c.x, c.y)
                    val act = app.await(4_000) { bannerShown() }; hidden.put("translateActivated", act); if (!act) failures += "translate did not activate"
                }
                hidden.put("draftPreservedAfterActivation", fieldText() == "Guten Morgen"); if (fieldText() != "Guten Morgen") failures += "draft lost"
                // navigation by real touch
                val nav = JSONObject()
                for (label in listOf(labels[3], labels[2], labels[1], labels[0])) {
                    val ok = runCatching {
                        reveal(label, w); val c = app.centre(tab(label)!!)
                        val inWin = c.x in 0f..w.toFloat() && c.y in 0f..h.toFloat()
                        if (inWin) app.tap(c.x, c.y)
                        inWin && app.await(4_000) { tab(label)?.config?.getOrNull(SemanticsProperties.Selected) == true }
                    }.getOrDefault(false)
                    nav.put(label, ok); if (!ok) failures += "navigation to $label"
                }
                hidden.put("navigation", nav)
                app.await(3_000) { labels.count { tab(it)?.config?.getOrNull(SemanticsProperties.Selected) == true } == 1 }
                val selected = listOf(labels).flatten().count { tab(it)?.config?.getOrNull(SemanticsProperties.Selected) == true }
                hidden.put("selectedTabsAfterNav", selected); if (selected != 1) failures += "selected tabs=$selected"
                // semantics: four named tabs, one selected
                hidden.put("tabsWithRoleAndName", labels.count { tab(it) != null }); if (labels.any { tab(it) == null }) failures += "a tab lacks role/name"
                hidden.put("screenshot", app.screenshot("${cfg}_kbd-hidden").substringAfterLast('/'))
            } catch (t: Throwable) { failures += "exception: ${t.javaClass.simpleName}: ${t.message?.take(160)}" }
            results += hidden.put("failures", failures.joinToString("; ")).put("pass", failures.isEmpty())

            // ---- keyboard VISIBLE cell --------------------------------------------------------------------
            val kb = JSONObject().put("cell", "${cfg}_kbd-visible").put("font", font.toDouble()).put("density", dpi).put("landscape", landscape).put("keyboard", true)
            val kf = mutableListOf<String>()
            try {
                app.launch(font, dpi, landscape)
                val (w, h) = app.windowSize(); kb.put("window", "${w}x$h")
                app.centre(app.find { it.text() == type }!!).let { app.tap(it.x, it.y) }
                assertTrue("field ($cfg kbd)", app.await { field() != null })
                app.onMain { field()!!.config.getOrNull(SemanticsActions.SetText)!!.action!!.invoke(AnnotatedString("Guten Morgen")) }
                var reopenOk = true; var extraTaps = 0
                repeat(3) { round ->
                    var opened = false
                    for (attempt in 0 until 3) {
                        tapField()
                        opened = app.await(3_000) { app.imeVisible() }
                        if (opened) break
                        extraTaps++
                    }
                    if (opened) app.dismissKeyboardNotice() else { reopenOk = false; kf += "keyboard did not open (round $round)" }
                    if (round < 2 && opened && app.imeVisible()) { app.shell("input keyevent KEYCODE_BACK"); app.await(3_000) { !app.imeVisible() }; app.await(2_000) { field() != null } }
                }
                kb.put("extraTapsNeededToReopen", extraTaps)
                kb.put("keyboardOpenedThreeTimes", reopenOk)
                kb.put("imeVisible", app.imeVisible())
                assertTrue("field present after keyboard cycles ($cfg)", app.await { field() != null })
                // layout settles (animation) before measuring
                app.await(3_000) { field()?.let { it.positionInWindow.y + it.size.height <= app.imeTop() + 1 } == true }
                val f = field()!!; val s = sendNode(); val imeTop = app.imeTop(); val d = app.density()
                kb.put("imeTop", imeTop)
                kb.put("fieldBounds", "${f.positionInWindow.x.toInt()},${f.positionInWindow.y.toInt()} ${f.size.width}x${f.size.height}")
                val fOk = f.positionInWindow.y >= 0 && f.positionInWindow.y + f.size.height <= imeTop + 1; kb.put("fieldAboveKeyboard", fOk); if (!fOk) kf += "field under keyboard"
                kb.put("fieldText", fieldText()); if (fieldText() != "Guten Morgen") kf += "draft changed by keyboard cycles"
                if (s == null) kf += "send control missing" else {
                    kb.put("sendBounds", "${s.positionInWindow.x.toInt()},${s.positionInWindow.y.toInt()} ${s.size.width}x${s.size.height}")
                    val sOk = s.positionInWindow.y >= 0 && s.positionInWindow.y + s.size.height <= imeTop + 1; kb.put("sendAboveKeyboard", sOk); if (!sOk) kf += "send under keyboard"
                    val big = s.size.height >= 48 * d - 1 && s.size.width >= 48 * d - 1; kb.put("sendTarget48dp", big); if (!big) kf += "send < 48dp"
                }
                kb.put("screenshot", app.screenshot("${cfg}_kbd-visible").substringAfterLast('/'))
                if (s != null) { val c = app.centre(s); app.tap(c.x, c.y); val act = app.await(4_000) { bannerShown() }; kb.put("translateActivated", act); if (!act) kf += "send did not activate" }
                kb.put("draftAfterActivation", fieldText()); if (fieldText() != "Guten Morgen") kf += "draft lost after activation"
            } catch (t: Throwable) { kf += "exception: ${t.javaClass.simpleName}: ${t.message?.take(160)}" }
            results += kb.put("failures", kf.joinToString("; ")).put("pass", kf.isEmpty())
            results.takeLast(2).forEach { app.appendLine("matrix.jsonl", it.toString()) }
        }
        val bad = results.filter { !it.getBoolean("pass") }
        assertTrue("${bad.size} of ${results.size} cells failed: " + bad.joinToString { it.getString("cell") + " [" + it.getString("failures") + "]" }, bad.isEmpty())
    }
}
