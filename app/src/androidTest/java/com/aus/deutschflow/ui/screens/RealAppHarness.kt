package com.aus.deutschflow.ui.screens

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.MainActivity
import org.junit.Assume.assumeTrue

/**
 * Drives the REAL [MainActivity] (real navigation, real ViewModels, real window insets and the real
 * soft keyboard) at a chosen font scale, display density and orientation, with real touches.
 *
 * Only for a disposable emulator in airplane mode: it changes system font scale, density and
 * rotation (always restored in [restore]) and it refuses to run anywhere else, so it can never
 * touch a physical phone or reach a provider. No API key is read or required.
 */
internal class RealAppHarness {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private var scenario: ActivityScenario<MainActivity>? = null
    var activity: Activity? = null
        private set

    fun requireDisposableEmulator() {
        val ctx = instrumentation.targetContext
        assumeTrue("real-app layout tests run only on an emulator (ranchu/goldfish)", Build.HARDWARE in setOf("ranchu", "goldfish"))
        assumeTrue(
            "real-app layout tests run only in airplane mode (no provider request can leave the device)",
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        )
    }

    val OUT_DIR = "/data/local/tmp/p10"

    fun shell(cmd: String): String {
        val pfd = automation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** Applies the configuration and (re)launches the real activity in it. */
    fun launch(fontScale: Float, density: Int, landscape: Boolean) {
        close()
        shell("settings put system accelerometer_rotation 0")
        shell("settings put system user_rotation ${if (landscape) 1 else 0}")
        shell("settings put system font_scale $fontScale")
        shell("wm density $density")
        val deadline = SystemClock.uptimeMillis() + 40_000
        var seen = ""
        while (true) {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            var ok = false
            scenario!!.onActivity {
                activity = it
                val c = it.resources.configuration
                val wide = it.resources.displayMetrics.widthPixels > it.resources.displayMetrics.heightPixels
                seen = "density=${c.densityDpi} font=${c.fontScale} size=${it.resources.displayMetrics.widthPixels}x${it.resources.displayMetrics.heightPixels}"
                ok = c.densityDpi == density && Math.abs(c.fontScale - fontScale) < 0.01f && wide == landscape
            }
            if (ok) break
            scenario!!.close(); scenario = null
            // A setting requested while the previous test was restoring can be dropped: ask again.
            shell("settings put system user_rotation ${if (landscape) 1 else 0}")
            shell("settings put system font_scale $fontScale")
            shell("wm density $density")
            check(SystemClock.uptimeMillis() < deadline) { "device did not reach font=$fontScale density=$density landscape=$landscape; last seen $seen" }
            Thread.sleep(500)
        }
        await { compose() != null && find { it.config.getOrNull(SemanticsProperties.Text) != null } != null }
    }

    fun close() { scenario?.close(); scenario = null; activity = null }

    fun restore() {
        close()
        shell("settings put system font_scale 1.0")
        shell("wm density reset")
        shell("settings put system user_rotation 0")
        shell("settings put system accelerometer_rotation 1")
    }

    // ---- semantics -------------------------------------------------------------------------

    private fun compose(): ViewRootForTest? {
        var r: ViewRootForTest? = null
        scenario?.onActivity { a -> r = rootIn(a.window.decorView) }
        return r
    }

    private fun rootIn(v: View): ViewRootForTest? = when (v) {
        is ViewRootForTest -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { rootIn(v.getChildAt(it)) }
        else -> null
    }

    fun find(pred: (SemanticsNode) -> Boolean): SemanticsNode? {
        var found: SemanticsNode? = null
        scenario?.onActivity { a ->
            val root = rootIn(a.window.decorView)
            if (root != null) {
                fun walk(n: SemanticsNode) { if (found == null && pred(n)) found = n; n.children.forEach(::walk) }
                walk(root.semanticsOwner.rootSemanticsNode)
            }
        }
        return found
    }

    fun <T> onMain(block: (Activity) -> T): T {
        var out: T? = null
        scenario!!.onActivity { out = block(it) }
        @Suppress("UNCHECKED_CAST") return out as T
    }

    fun await(timeoutMs: Long = 8_000, cond: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
        return false
    }

    /** Unclipped centre of a node in window pixels (boundsInWindow is clipped to the visible part, which hides an off-screen item). */
    fun centre(n: SemanticsNode): Offset {
        val p = n.positionInWindow
        return Offset(p.x + n.size.width / 2f, p.y + n.size.height / 2f)
    }

    fun windowSize(): Pair<Int, Int> = onMain { it.window.decorView.let { v -> v.width to v.height } }

    /** A real touch: down and up injected through the window's normal input dispatch. */
    fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val loc = IntArray(2)
        onMain { it.window.decorView.getLocationOnScreen(loc) }
        for ((i, action) in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).withIndex()) {
            val e = MotionEvent.obtain(t, t + i * 60L, action, x + loc[0], y + loc[1], 0)
            e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(e) } catch (ex: IllegalArgumentException) {
                throw AssertionError("touch at window ${x},${y} (screen ${x + loc[0]},${y + loc[1]}) hit another window (the keyboard?): imeTop=${imeTop()} imeVisible=${imeVisible()}", ex)
            } finally { e.recycle() }
        }
        instrumentation.waitForIdleSync()
    }

    /** A real swipe, injected through the window's normal input dispatch. */
    fun swipe(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 8) {
        val loc = IntArray(2); onMain { it.window.decorView.getLocationOnScreen(loc) }
        val t0 = SystemClock.uptimeMillis()
        fun ev(action: Int, i: Int, x: Float, y: Float) = MotionEvent.obtain(t0, t0 + i * 16L, action, x + loc[0], y + loc[1], 0).also { it.source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
        instrumentation.sendPointerSync(ev(MotionEvent.ACTION_DOWN, 0, x0, y0))
        for (i in 1..steps) instrumentation.sendPointerSync(ev(MotionEvent.ACTION_MOVE, i, x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps))
        instrumentation.sendPointerSync(ev(MotionEvent.ACTION_UP, steps + 1, x1, y1))
        instrumentation.waitForIdleSync()
        Thread.sleep(400)
    }

    /**
     * Gboard shows a one-off "Keyboard font size updated" banner over the top of the app after the system
     * font scale changes; it belongs to the keyboard's window and swallows touches. A user taps OK once; so does
     * this. Returns whether a banner was dismissed.
     */
    fun dismissKeyboardNotice(): Boolean {
        val info = automation.serviceInfo
        info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        var dismissed = false
        for (w in automation.windows) {
            val root = w.root ?: continue
            if (root.findAccessibilityNodeInfosByText("Keyboard font size updated").isEmpty()) continue
            root.findAccessibilityNodeInfosByText("OK").firstOrNull { it.isClickable }?.let {
                dismissed = it.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) || dismissed
            }
        }
        if (dismissed) Thread.sleep(500)
        return dismissed
    }

    fun imeVisible(): Boolean = onMain { a ->
        ViewCompat.getRootWindowInsets(a.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    /** Top of the keyboard in window pixels (window height when it is hidden). */
    fun imeTop(): Int = onMain { a ->
        val v = a.window.decorView
        v.height - (ViewCompat.getRootWindowInsets(v)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0)
    }

    /** Full-display screenshot (includes the keyboard), written by the shell user to /data/local/tmp/p10. */
    fun screenshot(name: String): String {
        shell("mkdir -p $OUT_DIR")
        shell("screencap -p $OUT_DIR/$name.png")
        return "$OUT_DIR/$name.png"
    }

    /** Records one result line in logcat under the tag P10CELL (collected by the host after the run). */
    fun appendLine(@Suppress("UNUSED_PARAMETER") file: String, line: String) {
        android.util.Log.i("P10CELL", line)
    }

    fun density(): Float = onMain { it.resources.displayMetrics.density }
}

internal fun SemanticsNode.text(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: ""
internal fun SemanticsNode.desc(): String = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: ""
