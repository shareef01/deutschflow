package com.aus.deutschflow.ui.screens

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The AI data-flow disclosure shown beside the API key field must exist in every
 * shipped language and must state the three facts a user needs: what is sent, to whom,
 * and that nothing is sent until a feature is used. Reads the resource files directly
 * (JVM test, no device); that the text is drawn on screen is covered by SettingsScreen
 * using this resource name, checked below.
 */
class AiDisclosureResourceTest {
    private fun disclosure(path: String): String {
        val xml = File(path).readText()
        return Regex("""<string name="settings_ai_privacy">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: error("settings_ai_privacy missing in $path")
    }

    @Test
    fun englishDisclosureStatesWhatIsSentToWhomAndWhen() {
        val t = disclosure("src/main/res/values/strings.xml")
        assertTrue(t.contains("transcript"))
        assertTrue(t.contains("Groq"))
        assertTrue(t.contains("Nothing is sent to Groq until"))
    }

    @Test
    fun germanDisclosureStatesTheSame() {
        val t = disclosure("src/main/res/values-de/strings.xml")
        assertTrue(t.contains("Transkript"))
        assertTrue(t.contains("Groq"))
        assertTrue(t.contains("Ohne diese Funktionen wird nichts an Groq gesendet"))
    }

    @Test
    fun settingsScreenActuallyShowsIt() {
        val src = File("src/main/java/com/aus/deutschflow/ui/screens/SettingsScreen.kt").readText()
        assertTrue(src.contains("R.string.settings_ai_privacy"))
    }
}
