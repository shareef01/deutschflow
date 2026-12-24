package com.aus.deutschflow.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Where "Open device settings" goes: language settings, then voice input settings, then the Settings app
 * itself. Vendors differ in which of these they implement, so the first one that resolves wins.
 *
 * Language settings come first because they lead to Speech > On-device recognition, where German is added.
 * On a Pixel 7 (Android 17) the voice input action opens "Default digital assistant app", a dead end.
 */
internal val DEVICE_SPEECH_SETTINGS_ACTIONS: List<String> = listOf(
    Settings.ACTION_LOCALE_SETTINGS,
    Settings.ACTION_VOICE_INPUT_SETTINGS,
    Settings.ACTION_SETTINGS
)

/**
 * Opens the first of [DEVICE_SPEECH_SETTINGS_ACTIONS] that resolves to an activity.
 *
 * Each step is checked with `resolveActivity` (the three actions are declared in the manifest's `<queries>`
 * so package visibility does not hide them) and started inside `runCatching`, so a vendor that lists an
 * activity it then refuses to start moves on to the next step instead of crashing the app.
 *
 * @return true if some settings screen was started.
 */
fun openDeviceSpeechSettings(context: Context): Boolean {
    val packageManager = context.packageManager
    for (action in DEVICE_SPEECH_SETTINGS_ACTIONS) {
        val intent = Intent(action).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            if (intent.resolveActivity(packageManager) != null) {
                context.startActivity(intent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (started) return true
    }
    return false
}
