package com.aus.deutschflow.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Verifies on-device speech capability decisions and language support checks.
 *
 * Requirements:
 * - no on-device service => no factory call (NO_ON_DEVICE_SERVICE)
 * - on-device service => factory path (START_LISTENING)
 * - downloadable German language => download flow (TRIGGER_DOWNLOAD)
 * - pending German language => no second request (DOWNLOAD_IN_PROGRESS)
 * - empty or missing catalog, German not installed => NOT_INSTALLED_UNKNOWN_CATALOG, never UNSUPPORTED_LANGUAGE
 *   (Pixel 7, Android 17: installed=[en-US], pending=[], supported=[])
 * - populated catalog without the dialect => clear error (UNSUPPORTED_LANGUAGE)
 * - no cloud fallback path exists
 */
class SpeechCapabilityDeciderTest {

    @Test
    fun `no on-device service returns NO_ON_DEVICE_SERVICE and prevents factory call`() {
        val decision = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = false,
            languageTag = "de-DE",
            installedLanguages = listOf("de-DE"),
            supportedLanguages = listOf("de-DE")
        )
        assertEquals(SpeechCapabilityDecision.NO_ON_DEVICE_SERVICE, decision)
    }

    @Test
    fun `on-device service with installed language proceeds to START_LISTENING`() {
        val decision = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-DE",
            installedLanguages = listOf("de-DE", "en-US"),
            supportedLanguages = listOf("de-DE", "en-US", "fr-FR")
        )
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decision)
    }

    @Test
    fun `downloadable German language model returns TRIGGER_DOWNLOAD`() {
        val decision = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-DE",
            installedLanguages = listOf("en-US"),
            supportedLanguages = listOf("de-DE", "en-US")
        )
        assertEquals(SpeechCapabilityDecision.TRIGGER_DOWNLOAD, decision)
    }

    @Test
    fun `unsupported German language dialect returns UNSUPPORTED_LANGUAGE`() {
        val decision = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-CH",
            installedLanguages = listOf("en-US"),
            supportedLanguages = listOf("en-US", "es-ES")
        )
        assertEquals(SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE, decision)
    }

    @Test
    fun `supports Austrian and Swiss German dialect tags with underscore or hyphen`() {
        val decisionAt = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-AT",
            installedLanguages = listOf("de_AT"),
            supportedLanguages = listOf("de_AT")
        )
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decisionAt)

        val decisionCh = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-CH",
            installedLanguages = emptyList(),
            supportedLanguages = listOf("de_CH")
        )
        assertEquals(SpeechCapabilityDecision.TRIGGER_DOWNLOAD, decisionCh)
    }

    @Test
    fun `API under 33 with null language lists proceeds directly to START_LISTENING`() {
        val decision = SpeechCapabilityDecider.decide(
            isOnDeviceAvailable = true,
            languageTag = "de-DE",
            installedLanguages = null,
            supportedLanguages = null
        )
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decision)
    }

    @Test
    fun `decisions never produce a cloud fallback state`() {
        for (available in listOf(true, false)) {
            for (lang in listOf("de-DE", "de-AT", "de-CH", "unsupported")) {
                val d = SpeechCapabilityDecider.decide(
                    available,
                    lang,
                    listOf("de-DE"),
                    listOf("de-DE", "de-AT")
                )
                // The only permitted decisions are pure on-device decisions
                assertNotEquals("Should never produce a cloud fallback", "CLOUD_FALLBACK", d.name)
            }
        }
    }

    // ---- v1.2.4: the empty-catalog bug and the full decision table -------------------------------

    private fun decide(
        tag: String,
        installed: List<String>?,
        pending: List<String>?,
        supported: List<String>?
    ) = SpeechCapabilityDecider.decide(
        isOnDeviceAvailable = true,
        languageTag = tag,
        installedLanguages = installed,
        supportedLanguages = supported,
        pendingLanguages = pending
    )

    @Test
    fun `Pixel 7 Android 17 lists - German not installed and an empty catalog - is not UNSUPPORTED_LANGUAGE`() {
        val decision = decide("de-DE", installed = listOf("en-US"), pending = emptyList(), supported = emptyList())
        assertEquals(SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG, decision)
        assertNotEquals(SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE, decision)
    }

    @Test
    fun `every German dialect gets the same answer from the Pixel 7 lists`() {
        for (tag in listOf("de-DE", "de-AT", "de-CH", "de")) {
            assertEquals(
                tag,
                SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
                decide(tag, listOf("en-US"), emptyList(), emptyList())
            )
        }
    }

    @Test
    fun `all lists empty is NOT_INSTALLED_UNKNOWN_CATALOG`() {
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de-DE", emptyList(), emptyList(), emptyList())
        )
    }

    @Test
    fun `a null catalog next to answered installed and pending lists is also NOT_INSTALLED_UNKNOWN_CATALOG`() {
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de-DE", listOf("en-US"), emptyList(), null)
        )
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de-DE", null, null, emptyList())
        )
    }

    @Test
    fun `German pending download is DOWNLOAD_IN_PROGRESS`() {
        assertEquals(
            SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS,
            decide("de-DE", listOf("en-US"), listOf("de-DE"), emptyList())
        )
    }

    @Test
    fun `pending beats supported - a download already running is not asked for again`() {
        assertEquals(
            SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS,
            decide("de-DE", listOf("en-US"), listOf("de-DE"), listOf("de-DE", "fr-FR"))
        )
    }

    @Test
    fun `installed beats pending and supported`() {
        assertEquals(
            SpeechCapabilityDecision.START_LISTENING,
            decide("de-DE", listOf("de-DE"), listOf("de-DE"), listOf("de-DE"))
        )
    }

    @Test
    fun `an installed bare language pack satisfies a regional request`() {
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de-DE", listOf("de"), emptyList(), emptyList()))
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de-AT", listOf("de"), emptyList(), emptyList()))
    }

    @Test
    fun `a pending or supported bare language pack satisfies a regional request`() {
        assertEquals(
            SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS,
            decide("de-DE", listOf("en-US"), listOf("de"), emptyList())
        )
        assertEquals(
            SpeechCapabilityDecision.TRIGGER_DOWNLOAD,
            decide("de-DE", listOf("en-US"), emptyList(), listOf("de"))
        )
    }

    @Test
    fun `underscore tags and any letter case are normalised`() {
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de-DE", listOf("de_DE"), emptyList(), emptyList()))
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de-DE", listOf("DE-de"), emptyList(), emptyList()))
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de_de", listOf("de-DE"), emptyList(), emptyList()))
        assertEquals(SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS, decide("de-DE", listOf("en-US"), listOf("DE_de"), emptyList()))
        assertEquals(SpeechCapabilityDecision.TRIGGER_DOWNLOAD, decide("de-DE", listOf("en-US"), emptyList(), listOf("de_DE")))
    }

    @Test
    fun `a downloadable German catalog entry is TRIGGER_DOWNLOAD`() {
        assertEquals(
            SpeechCapabilityDecision.TRIGGER_DOWNLOAD,
            decide("de-DE", listOf("en-US"), emptyList(), listOf("de-DE"))
        )
    }

    @Test
    fun `a populated catalog without the dialect is UNSUPPORTED_LANGUAGE`() {
        assertEquals(
            SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE,
            decide("de-CH", listOf("en-US"), emptyList(), listOf("en-US", "es-ES"))
        )
    }

    @Test
    fun `a sibling dialect does not satisfy the requested one`() {
        // de-AT installed does not make de-DE available: the intent asks for the dialect the user chose.
        assertEquals(
            SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE,
            decide("de-DE", listOf("de-AT"), emptyList(), listOf("de-AT", "en-US"))
        )
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de-DE", listOf("de-AT"), emptyList(), emptyList())
        )
    }

    @Test
    fun `a regional pack does not satisfy a bare language request`() {
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de", listOf("de-DE"), emptyList(), emptyList())
        )
    }

    @Test
    fun `English does not satisfy a German request even when it is the only installed pack`() {
        assertEquals(
            SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG,
            decide("de-DE", listOf("en-US", "en-GB"), emptyList(), emptyList())
        )
    }

    @Test
    fun `all three lists null is the pre-API-33 path and starts listening`() {
        assertEquals(SpeechCapabilityDecision.START_LISTENING, decide("de-DE", null, null, null))
    }

    @Test
    fun `no on-device service wins over any list`() {
        assertEquals(
            SpeechCapabilityDecision.NO_ON_DEVICE_SERVICE,
            SpeechCapabilityDecider.decide(false, "de-DE", listOf("de-DE"), listOf("de-DE"), listOf("de-DE"))
        )
    }

    @Test
    fun `pending is optional so older call sites keep their meaning`() {
        assertEquals(
            SpeechCapabilityDecision.TRIGGER_DOWNLOAD,
            SpeechCapabilityDecider.decide(true, "de-DE", listOf("en-US"), listOf("de-DE"))
        )
    }

    @Test
    fun `every decision maps to one support result and only the populated-catalog miss is Unsupported`() {
        assertEquals(SupportResult.Supported(true), supportResultFor(SpeechCapabilityDecision.START_LISTENING))
        assertEquals(SupportResult.Supported(false), supportResultFor(SpeechCapabilityDecision.TRIGGER_DOWNLOAD))
        assertEquals(SupportResult.DownloadInProgress, supportResultFor(SpeechCapabilityDecision.DOWNLOAD_IN_PROGRESS))
        assertEquals(
            SupportResult.NotInstalledUnknownCatalog,
            supportResultFor(SpeechCapabilityDecision.NOT_INSTALLED_UNKNOWN_CATALOG)
        )
        assertEquals(SupportResult.Unsupported, supportResultFor(SpeechCapabilityDecision.UNSUPPORTED_LANGUAGE))
        assertEquals(SupportResult.Unsupported, supportResultFor(SpeechCapabilityDecision.NO_ON_DEVICE_SERVICE))
        SpeechCapabilityDecision.entries.forEach { supportResultFor(it) } // exhaustive: a new decision must be mapped
    }
}
