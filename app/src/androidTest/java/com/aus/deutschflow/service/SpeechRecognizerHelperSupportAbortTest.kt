package com.aus.deutschflow.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aus.deutschflow.R
import com.aus.deutschflow.awaitCondition
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechRecognizerHelperSupportAbortTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun stopDuringSupportCheckDoesNotWaitForPlatformCallback() = checkPendingSupport(stop = true)

    @Test
    fun missingSupportCallbackTimesOutAndLateAnswerIsIgnored() = checkPendingSupport(stop = false)

    @Test
    fun startupWaitsForReadyAndStopBeforeReadyIgnoresLateCallback() = runBlocking {
        val session = Session(holdSupport = false)
        val helper = session.helper
        try {
            instrumentation.runOnMainSync { helper.startListening("de-DE") }
            assertTrue(awaitCondition { session.listener != null && helper.isStarting.value })
            assertFalse(helper.isListening.value)

            val abandoned = requireNotNull(session.listener)
            instrumentation.runOnMainSync { helper.stopListening() }
            assertTrue(awaitCondition { !helper.isStarting.value })
            instrumentation.runOnMainSync { abandoned.onReadyForSpeech(null) }
            assertFalse(helper.isListening.value)
            assertFalse(helper.isProcessing.value)

            instrumentation.runOnMainSync { helper.startListening("de-DE") }
            assertTrue(awaitCondition { session.listener !== abandoned && helper.isStarting.value })
            instrumentation.runOnMainSync { requireNotNull(session.listener).onReadyForSpeech(null) }
            assertTrue(helper.isListening.value)
            assertFalse(helper.isStarting.value)
        } finally {
            session.close()
        }
    }

    @Test
    fun startupTimesOutWhenTheEngineNeverReportsReady() = runBlocking {
        val session = Session(holdSupport = false)
        val helper = session.helper
        try {
            instrumentation.runOnMainSync { helper.startListening("de-DE") }
            assertTrue(awaitCondition { session.listener != null && helper.isStarting.value })
            val expected = context.getString(R.string.speech_start_failed)
            assertTrue(awaitCondition(timeoutMs = 14_000) { helper.errorState.value == expected })
            instrumentation.runOnMainSync { requireNotNull(session.listener).onReadyForSpeech(null) }
            assertFalse(helper.isStarting.value)
            assertFalse(helper.isListening.value)
            assertEquals(expected, helper.errorState.value)
        } finally {
            session.close()
        }
    }

    private fun checkPendingSupport(stop: Boolean) = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        val session = Session(holdSupport = true)
        val helper = session.helper
        try {
            instrumentation.runOnMainSync { helper.startListening("de-DE") }
            assertTrue(awaitCondition { helper.isStarting.value && session.support != null })
            assertFalse(helper.isListening.value)
            if (stop) {
                instrumentation.runOnMainSync { helper.stopListening() }
                assertTrue(awaitCondition { !helper.isStarting.value && !helper.isProcessing.value })
            } else {
                val expected = context.getString(R.string.speech_start_failed)
                assertTrue(awaitCondition(timeoutMs = 14_000) { helper.errorState.value == expected })
            }

            val errorBeforeCallback = helper.errorState.value
            instrumentation.runOnMainSync { requireNotNull(session.support)(SupportResult.Unsupported) }
            assertFalse(helper.isStarting.value)
            assertFalse(helper.isListening.value)
            assertFalse(helper.isProcessing.value)
            assertEquals(errorBeforeCallback, helper.errorState.value)
        } finally {
            session.close()
        }
    }

    private inner class Session(private val holdSupport: Boolean) : SpeechRecognitionPlatformSeam {
        val helper = SpeechRecognizerHelper(context).also { it.platformSeam = this }
        @Volatile var listener: RecognitionListener? = null
        @Volatile var support: ((SupportResult) -> Unit)? = null

        override fun isOnDeviceRecognitionAvailable(context: Context) = true

        // The helper creates and destroys a real object, but the test supplies its callbacks.
        override fun createOnDeviceRecognizer(context: Context): SpeechRecognizer =
            SpeechRecognizer.createSpeechRecognizer(context)

        override fun checkRecognitionSupport(
            recognizer: SpeechRecognizer,
            intent: Intent,
            executor: Executor,
            callback: (SupportResult) -> Unit
        ) {
            if (holdSupport) support = callback else callback(SupportResult.Supported(isInstalled = true))
        }

        override fun triggerModelDownload(recognizer: SpeechRecognizer, intent: Intent) = Unit

        override fun startRecognition(recognizer: SpeechRecognizer, intent: Intent, listener: RecognitionListener) {
            this.listener = listener
        }

        fun close() {
            instrumentation.runOnMainSync { helper.destroy() }
            instrumentation.waitForIdleSync()
        }
    }
}
