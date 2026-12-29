package com.aus.deutschflow.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import com.aus.deutschflow.awaitCondition
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.2.4: what the helper does with each answer to "is German available on-device?".
 *
 * The support query only runs on API 33+, so these drive [SpeechRecognizerHelper.handleSupportResult] directly:
 * the mapping from an answer to the message, the download request and the device-settings action is then
 * checked on every API level instead of being skipped below 33. No recording, no network.
 */
@RunWith(AndroidJUnit4::class)
class SpeechRecognizerHelperSupportResultTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private lateinit var seam: FakeSeam
    private lateinit var helper: SpeechRecognizerHelper
    private var recognizer: SpeechRecognizer? = null
    private val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

    private class FakeSeam : SpeechRecognitionPlatformSeam {
        val downloads = AtomicInteger(0)
        val starts = AtomicInteger(0)
        val created = CopyOnWriteArrayList<SpeechRecognizer>()
        val released = CopyOnWriteArrayList<SpeechRecognizer>()
        val events = CopyOnWriteArrayList<String>()
        @Volatile var downloadThrows = false
        override fun isOnDeviceRecognitionAvailable(context: Context) = true
        override fun createOnDeviceRecognizer(context: Context): SpeechRecognizer =
            SpeechRecognizer.createSpeechRecognizer(context).also { created += it }
        override fun checkRecognitionSupport(recognizer: SpeechRecognizer, intent: Intent, executor: Executor, callback: (SupportResult) -> Unit) = Unit
        override fun triggerModelDownload(recognizer: SpeechRecognizer, intent: Intent) {
            downloads.incrementAndGet()
            events += "requested"
            // Like SpeechRecognizer itself, which only queues the request on the main thread.
            Handler(Looper.getMainLooper()).post { events += "handled" }
            if (downloadThrows) throw IllegalStateException("platform refused the download request")
        }
        override fun startRecognition(recognizer: SpeechRecognizer, intent: Intent, listener: RecognitionListener) {
            starts.incrementAndGet()
        }
        override fun release(recognizer: SpeechRecognizer) {
            events += "released"
            released += recognizer
            super.release(recognizer)
        }
    }

    @Before
    fun setUp() {
        seam = FakeSeam()
        helper = SpeechRecognizerHelper(context).also { it.platformSeam = seam }
        instrumentation.runOnMainSync { recognizer = SpeechRecognizer.createSpeechRecognizer(context) }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync {
            runCatching { recognizer?.destroy() }
            helper.destroy()
        }
        instrumentation.waitForIdleSync()
    }

    private fun handle(result: SupportResult) {
        instrumentation.runOnMainSync { helper.handleSupportResult(recognizer!!, intent, helper.currentGeneration, result) }
    }

    /** Starts an attempt that owns a recognizer, and forgets what happened before it. */
    private fun startSession(): SpeechRecognizer {
        instrumentation.runOnMainSync { helper.startListening("de-DE") }
        instrumentation.waitForIdleSync()
        seam.events.clear()
        seam.released.clear()
        return seam.created.last()
    }

    private fun s(id: Int) = context.getString(id)

    @Test
    fun downloadInProgress_saysSo_andDoesNotAskForTheDownloadAgain() {
        handle(SupportResult.DownloadInProgress)
        assertEquals(s(R.string.speech_error_language_downloading), helper.errorState.value)
        assertEquals("a download already running must not be requested a second time", 0, seam.downloads.get())
        assertEquals(0, seam.starts.get())
        assertNull("no device-settings action while the download is already on its way", helper.deviceSettingsMessage.value)
        assertFalse(helper.isListening.value)
        assertFalse(helper.isStarting.value)
    }

    @Test
    fun notInstalledUnknownCatalog_explainsTheFix_nudgesOnce_andOffersDeviceSettings() {
        handle(SupportResult.NotInstalledUnknownCatalog)
        val message = s(R.string.speech_error_language_not_installed)
        assertEquals(message, helper.errorState.value)
        assertEquals("the message must be the one the action belongs to", message, helper.deviceSettingsMessage.value)
        assertEquals("one best-effort download nudge", 1, seam.downloads.get())
        assertEquals("never records without the language", 0, seam.starts.get())
        assertNotEquals(s(R.string.speech_error_language_unsupported), helper.errorState.value)
        assertFalse(helper.isListening.value)
    }

    @Test
    fun notInstalledUnknownCatalog_survivesAPlatformThatThrowsOnTheDownloadRequest() {
        seam.downloadThrows = true
        handle(SupportResult.NotInstalledUnknownCatalog)
        assertEquals(s(R.string.speech_error_language_not_installed), helper.errorState.value)
        assertEquals(1, seam.downloads.get())
        assertNotEquals("a refused nudge is not a failed start", s(R.string.speech_start_failed), helper.errorState.value)
    }

    @Test
    fun downloadableLanguage_requestsTheDownload_andOffersDeviceSettings() {
        handle(SupportResult.Supported(isInstalled = false))
        val message = s(R.string.speech_error_language_unavailable)
        assertEquals(message, helper.errorState.value)
        assertEquals(message, helper.deviceSettingsMessage.value)
        assertEquals(1, seam.downloads.get())
        assertEquals(0, seam.starts.get())
    }

    /**
     * On Android 13 a recognizer destroyed before it has handled a queued download request crashes the app;
     * early Android 14 releases drop the request.
     */
    @Test
    fun theRecognizerIsReleasedOnlyAfterItHandledTheDownloadRequest() {
        listOf(SupportResult.Supported(isInstalled = false), SupportResult.NotInstalledUnknownCatalog).forEach { result ->
            val recognizer = startSession()
            instrumentation.runOnMainSync {
                helper.handleSupportResult(recognizer, intent, helper.currentGeneration, result)
            }
            instrumentation.waitForIdleSync()
            assertEquals("$result", listOf("requested", "handled", "released"), seam.events.toList())
            assertEquals("$result", listOf(recognizer), seam.released.toList())
            assertFalse(helper.isStarting.value)
        }
    }

    @Test
    fun aNewAttemptRightAfterADownloadRequest_keepsItsOwnRecognizer() {
        val first = startSession()
        instrumentation.runOnMainSync {
            helper.handleSupportResult(first, intent, helper.currentGeneration, SupportResult.NotInstalledUnknownCatalog)
            helper.startListening("de-DE")
        }
        instrumentation.waitForIdleSync()
        assertEquals(2, seam.created.size)
        assertEquals("only the first attempt's recognizer is released", listOf(first), seam.released.toList())
        assertTrue(helper.isStarting.value)
    }

    @Test
    fun populatedCatalogWithoutTheDialect_isTheOnlyCaseThatSaysUnsupported() {
        handle(SupportResult.Unsupported)
        val message = s(R.string.speech_error_language_unsupported)
        assertEquals(message, helper.errorState.value)
        assertNull("another dialect is the fix, not device settings", helper.deviceSettingsMessage.value)
        assertEquals(0, seam.downloads.get())
        assertEquals(0, seam.starts.get())
        // DF-1.2.4: the dialect selector is on the Transcript screen itself, so the banner no longer
        // sends people to Settings for it.
        assertFalse(message, message.contains("Settings", ignoreCase = true))
    }

    @Test
    fun installedLanguage_startsRecognition_withoutAnError() {
        handle(SupportResult.Supported(isInstalled = true))
        assertEquals(1, seam.starts.get())
        assertNull(helper.errorState.value)
        assertNull(helper.deviceSettingsMessage.value)
        assertEquals(0, seam.downloads.get())
    }

    @Test
    fun aFailedSupportQuery_stillTriesToStart_andReportsItsOwnError() {
        handle(SupportResult.Error)
        assertEquals(1, seam.starts.get())
        assertNull(helper.deviceSettingsMessage.value)
    }

    @Test
    fun startingANewAttempt_clearsTheDeviceSettingsOffer() {
        handle(SupportResult.NotInstalledUnknownCatalog)
        assertNotNull(helper.deviceSettingsMessage.value)
        instrumentation.runOnMainSync { helper.startListening("de-DE") }
        instrumentation.waitForIdleSync()
        assertTrue(
            "the stale offer was not cleared",
            runBlocking { awaitCondition { helper.deviceSettingsMessage.value == null } }
        )
    }

    @Test
    fun engineErrorLanguageUnavailable_offersDeviceSettings() {
        val listener = instrumentationListener()
        instrumentation.runOnMainSync { listener.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) }
        val message = s(R.string.speech_error_language_unavailable)
        assertEquals(message, helper.errorState.value)
        assertEquals(message, helper.deviceSettingsMessage.value)
    }

    /** Leaving the screen queues a cancel(); if the engine's error arrives first, that runs before the request. */
    @Test
    fun engineErrorLanguageUnavailable_whileLeaving_stillHandlesTheRequestBeforeTheRelease() {
        val recognizer = startSession()
        val listener = instrumentationListener()
        instrumentation.runOnMainSync {
            helper.cancel()
            listener.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        }
        instrumentation.waitForIdleSync()
        assertEquals(listOf("requested", "handled", "released"), seam.events.toList())
        assertEquals(listOf(recognizer), seam.released.toList())
    }

    @Test
    fun engineErrorLanguageNotSupported_isUnsupportedWithoutDeviceSettings() {
        val listener = instrumentationListener()
        instrumentation.runOnMainSync { listener.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) }
        assertEquals(s(R.string.speech_error_language_unsupported), helper.errorState.value)
        assertNull(helper.deviceSettingsMessage.value)
    }

    @Test
    fun theHelperNeverFallsBackToAGenericRecognizer() {
        // The seam is the only way the helper obtains a recognizer, and the platform implementation of
        // createOnDeviceRecognizer is createOnDeviceSpeechRecognizer; no handled result may create another one.
        var created = 0
        val counting = object : SpeechRecognitionPlatformSeam by seam {
            override fun createOnDeviceRecognizer(context: Context): SpeechRecognizer { created++; return seam.createOnDeviceRecognizer(context) }
        }
        helper.platformSeam = counting
        listOf(
            SupportResult.DownloadInProgress, SupportResult.NotInstalledUnknownCatalog,
            SupportResult.Unsupported, SupportResult.Supported(false)
        ).forEach { handle(it) }
        assertEquals("handling a support answer must not create a recognizer", 0, created)
    }

    private fun instrumentationListener(): RecognitionListener {
        var listener: RecognitionListener? = null
        instrumentation.runOnMainSync { listener = helper.buildRecognitionListener(helper.currentGeneration) }
        return listener!!
    }
}
