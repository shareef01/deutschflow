package com.aus.deutschflow.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The title bar yields only when the window, the keyboard and the status bar together leave less than the 48dp the
 * typed row needs under the 64dp bar. Figures are the real-app measurements taken on the emulator (dp = px / density).
 */
class TopBarYieldTest {
    @Test fun neverYieldsWithoutAKeyboard() {
        assertFalse(topBarMustYield(imeVisible = false, windowHeight = 411.dp, imeHeight = 0.dp, statusBarHeight = 24.dp))
    }

    @Test fun landscapeAt420dpiKeepsItsBar() {
        // 1080px window, keyboard top at 394px: 2.625 px/dp -> 411dp window, 150dp keyboard, 24dp status bar.
        assertFalse(topBarMustYield(imeVisible = true, windowHeight = 411.dp, imeHeight = 261.dp, statusBarHeight = 24.dp))
    }

    @Test fun landscapeAt560dpiYieldsWhenTheKeyboardLeavesNoRoom() {
        // 1080px window, keyboard top at 371px: 3.5 px/dp -> 308dp window, 202dp keyboard, 24dp status bar.
        assertTrue(topBarMustYield(imeVisible = true, windowHeight = 308.dp, imeHeight = 202.dp, statusBarHeight = 24.dp))
    }

    @Test fun portraitNeverYields() {
        assertFalse(topBarMustYield(imeVisible = true, windowHeight = 640.dp, imeHeight = 300.dp, statusBarHeight = 24.dp))
    }

    @Test fun theBoundaryIsExactlyTheTypedRowHeight() {
        // window - ime - status - 64 == 48 -> still enough room, no yield; one dp less -> yield.
        assertFalse(topBarMustYield(imeVisible = true, windowHeight = 300.dp, imeHeight = 164.dp, statusBarHeight = 24.dp))
        assertTrue(topBarMustYield(imeVisible = true, windowHeight = 300.dp, imeHeight = 165.dp, statusBarHeight = 24.dp))
    }
}
