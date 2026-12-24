package com.aus.deutschflow.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSpeechSettingsTest {
    @Test
    fun `the fallback chain is voice input, then language, then the Settings app`() {
        assertEquals(
            listOf(
                "android.settings.VOICE_INPUT_SETTINGS",
                "android.settings.LOCALE_SETTINGS",
                "android.settings.SETTINGS"
            ),
            DEVICE_SPEECH_SETTINGS_ACTIONS
        )
    }
}
