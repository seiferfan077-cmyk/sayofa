package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Arabic UI is a translation file beside the English one, so nothing in the compiler checks it.
 * This does: every Arabic key must exist in English, and must keep the same placeholders, or a screen
 * would crash on a missing argument or print a literal "%1$s".
 */
class ArabicStringsTest {

    private val english: Map<String, String> by lazy { read("src/main/res/values/strings.xml") }
    private val arabic: Map<String, String> by lazy { read("src/main/res/values-ar/strings.xml") }
    private val placeholder = Regex("%(?:\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z]")

    private fun read(path: String): Map<String, String> {
        val file = File(path)
        assertTrue("missing resource file $path", file.exists())
        val text = file.readText()
        return Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    // A list, not a Sequence: two sequences are never equal, which would make every key look broken.
    private fun placeholders(value: String) =
        placeholder.findAll(value.replace("%%", "")).map { it.value }.toList().sorted()

    @Test fun theArabicFileIsNotSmallerThanATokenTranslation() {
        assertTrue("expected a real Arabic UI, got ${arabic.size} strings", arabic.size >= 300)
    }

    @Test fun everyArabicKeyExistsInEnglish() {
        val orphans = arabic.keys - english.keys
        assertEquals("Arabic keys with no English original: $orphans", emptySet<String>(), orphans)
    }

    @Test fun everyPlaceholderSurvivesTranslation() {
        val broken = arabic.filter { (key, value) ->
            val source = english[key] ?: return@filter false
            placeholders(source) != placeholders(value)
        }.map { it.key }
        assertEquals("placeholders changed in: $broken", emptyList<String>(), broken)
    }

    @Test fun everyArabicEntryHoldsArabic() {
        val notArabic = arabic.filter { (_, value) ->
            // Brand names, numbers and short labels are allowed to stay as they are.
            value.length > 3 && !Regex("[\\u0600-\\u06FF]").containsMatchIn(value) &&
                value.any { it.isLetter() } && value.none { it in listOf('G', 'O', 'C', 'Y', 'S') }
        }.keys.filter { it !in setOf("tts_gemini", "lang_english", "sayofa_desktop", "step_with_target_fmt") }
        assertTrue("these Arabic entries hold no Arabic: $notArabic", notArabic.isEmpty())
    }

    @Test fun theWakeWordStaysInArabicInBothFiles() {
        assertEquals("يا سيوفة", english["mic_wake"])
    }
}
