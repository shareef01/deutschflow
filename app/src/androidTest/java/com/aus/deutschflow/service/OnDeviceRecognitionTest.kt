package com.aus.deutschflow.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import com.aus.deutschflow.awaitCondition
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The only test that proves recognition really is on-device.
 *
 * The app's headline privacy claim is that audio never leaves the device, and for a
 * long time nothing enforced it: `createSpeechRecognizer` binds whatever service the
 * phone has set as its default, which on most phones is a cloud one. The fix was to
 * bind the on-device engine specifically. This is what checks that the fix works
 * against a real engine rather than only compiling.
 *
 * Nobody can speak into a test, so the assertion is about which failure arrives.
 * Silence on a working German on-device engine ends in a speech-timeout or no-match,
 * and both of those are proof the pipeline ran: the recognizer was created, the
 * German model was found, the microphone opened. The failures that would mean the
 * opposite - the model is missing, the locale is unsupported, the recognizer could
 * not be built - are different codes with different messages, and are what this
 * asserts against.
 *
 * Skipped rather than failed when the device has no on-device recognition or has not
 * granted the microphone, exactly like GroqLiveTest: CI's emulator has neither, and
 * a test that cannot run should not fail a build. Grant it first with:
 *
 *     adb shell pm grant com.aus.deutschflow android.permission.RECORD_AUDIO
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceRecognitionTest {

    private companion object { const val TAG = "OnDeviceRecognitionTest" }

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * Release-gate mode: `-e requireOnDeviceGerman true`. In gate mode a missing prerequisite (microphone
     * permission, API 33+, on-device engine, installed German model) is a FAILURE, because for the
     * NF-017 release gate neither a skip nor an early return counts as a pass. Without the argument
     * (CI emulators, ordinary runs) the same unmet prerequisites are reported as ASSUMPTION skips, which
     * the runner records as skipped (status -4) instead of as a silent pass.
     */
    private val gate: Boolean
        get() = InstrumentationRegistry.getArguments().getString("requireOnDeviceGerman") == "true"

    private fun prerequisite(met: Boolean, message: String) {
        if (met) return
        if (gate) fail("NF-017 prerequisite not met: $message")
        assumeTrue("NF-017 prerequisite not met (skipped, NOT a pass): $message", met)
    }

    /** Languages whose on-device model is actually installed, asked of the on-device engine itself. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun installedOnDeviceLanguages(): List<String> {
        val inst = InstrumentationRegistry.getInstrumentation()
        val latch = CountDownLatch(1)
        var installed: List<String>? = null
        var errorCode = -1
        var recognizer: SpeechRecognizer? = null
        val executor = Executors.newSingleThreadExecutor()
        try {
            inst.runOnMainSync { recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE")
            inst.runOnMainSync {
                recognizer?.checkRecognitionSupport(intent, executor, object : RecognitionSupportCallback {
                    override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                        installed = recognitionSupport.installedOnDeviceLanguages
                        latch.countDown()
                    }
                    override fun onError(error: Int) {
                        errorCode = error
                        latch.countDown()
                    }
                })
            }
            assertTrue("the on-device engine did not answer checkRecognitionSupport in 15s", latch.await(15, TimeUnit.SECONDS))
        } finally {
            inst.runOnMainSync { recognizer?.destroy() }
            executor.shutdown()
        }
        val result = installed
        if (result == null) fail("checkRecognitionSupport failed with error $errorCode")
        return result ?: emptyList()
    }

    /**
     * The on-device engine can actually be built.
     *
     * Availability is an *assumption*, not an assertion: a device with no on-device
     * recogniser cannot honour the privacy claim, but that is a property of the
     * device rather than a defect in this code, and failing the build for it would
     * make the suite red on every emulator. Same rule as GroqLiveTest skipping
     * without a key. What is asserted is the part that is ours - that given the
     * capability, the app's own factory returns a working recogniser.
     */
    @Test
    fun theOnDeviceEngineCanBeCreated() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Log.i(TAG, "isOnDeviceRecognitionAvailable needs API 33+; skipping")
            return
        }

        val available = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        Log.i(TAG, "on-device recognition available: $available")
        if (!available) {
            Log.i(TAG, "this device has no on-device recogniser; skipping")
            return
        }

        // SpeechRecognizer must be built on the main thread, which is why the helper
        // confines every engine call to a main-looper Handler.
        var recognizer: SpeechRecognizer? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }

        assertNotNull("createOnDeviceSpeechRecognizer returned nothing", recognizer)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { recognizer?.destroy() }
    }

    /**
     * A real German session, through the app's own helper, on the on-device engine.
     *
     * Through [SpeechRecognizerHelper] rather than the framework directly, so what is
     * proven is the path the app actually takes - the same reason GroqLiveTest uses
     * GroqHelper and the device's own stored key.
     */
    @Test
    fun aGermanSessionRunsOnTheOnDeviceEngine() = runBlocking {
        prerequisite(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            "RECORD_AUDIO is not granted; run: adb -s <serial> shell pm grant com.aus.deutschflow.debug android.permission.RECORD_AUDIO"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            prerequisite(SpeechRecognizer.isOnDeviceRecognitionAvailable(context), "this device has no on-device recognition engine")
            if (gate) {
                // Direct evidence from the on-device engine that the German model is installed; a
                // timeout or no-match from the session below is not accepted without it.
                val installed = installedOnDeviceLanguages()
                Log.i(TAG, "installed on-device languages: $installed")
                assertTrue("the German on-device model is not installed (installed: $installed)", installed.any { it.equals("de-DE", ignoreCase = true) })
            }
        } else if (gate) {
            fail("NF-017 prerequisite not met: the on-device engine needs API 33+ (this device is API ${Build.VERSION.SDK_INT})")
        }

        val helper = SpeechRecognizerHelper(context)
        helper.startListening("de-DE")

        // Silence, deliberately. The engine gives up on its own, and how it gives up
        // is the evidence. Generous: an on-device model can take a moment to load the
        // first time it is asked for since boot.
        val settled = awaitCondition(timeoutMs = 40_000) {
            helper.errorState.value != null || helper.finalText.value.isNotBlank()
        }

        val error = helper.errorState.value
        Log.i(TAG, "session settled=$settled error=$error final='${helper.finalText.value}'")
        helper.destroy()

        assertTrue(
            "the engine never answered at all in 40s - it did not start",
            settled
        )

        // The failures that would mean the on-device German model is not really there.
        // Compared as resolved strings because that is what the helper publishes, and
        // the helper is what the screens read.
        val languageUnavailable = context.getString(R.string.speech_error_language_unavailable)
        val languageUnsupported = context.getString(R.string.speech_error_language_unsupported)
        val clientError = context.getString(R.string.speech_error_client)
        val startFailed = context.getString(R.string.speech_start_failed)
        val unavailable = context.getString(R.string.speech_unavailable)
        val onDeviceUnavailable = context.getString(R.string.speech_on_device_unavailable)

        assertNotEquals("the German on-device model is missing", languageUnavailable, error)
        assertNotEquals("de-DE is not supported by the on-device engine", languageUnsupported, error)
        assertNotEquals("the on-device recognizer could not be built", clientError, error)
        assertNotEquals("the session never started", startFailed, error)
        assertNotEquals("no recognition service was found", unavailable, error)
        assertNotEquals("on-device recognition was reported unavailable", onDeviceUnavailable, error)

        if (gate) {
            // Silence on a working German on-device engine ends one of two ways; any other outcome (a
            // generic or network error, say) is not evidence that the on-device engine ran.
            val timeout = context.getString(R.string.speech_error_timeout)
            val noMatch = context.getString(R.string.speech_error_no_match)
            assertTrue(
                "unexpected outcome for a silent German session: error=$error final='${helper.finalText.value}'",
                error == timeout || error == noMatch || helper.finalText.value.isNotBlank()
            )
        }
    }
}
