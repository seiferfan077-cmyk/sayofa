package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Identity and dialect have to reach every provider, and only the Arabic prompt carries Arabic script. */
class PersonaTest {
    private val arabic = Regex("[\\u0600-\\u06FF]")

    @Test fun everyProviderPromptHasThePersona() {
        for (profile in ModelPromptProfile.entries) {
            val prompt = ModelPrompts.systemPrompt(profile, languageMode = "ar-EG")
            assertTrue("$profile lost the name", prompt.contains("SAYOFA"))
            assertTrue("$profile lost the agent framing", prompt.contains("an agent, not a chatbot"))
            assertTrue("$profile lost the dialect block", prompt.contains("لهجة مصرية"))
            assertTrue("$profile lost the self-introduction", prompt.contains("سيوفة، وكيلك على الموبايل"))
            assertTrue("$profile lost the Gulf ban", prompt.contains("ممنوع الخليجي"))
        }
    }

    @Test fun anEnglishReplyGetsNoArabicScript() {
        for (profile in ModelPromptProfile.entries) {
            val prompt = ModelPrompts.systemPrompt(profile, languageMode = "en")
            assertFalse("$profile leaked Arabic into the English prompt", arabic.containsMatchIn(prompt))
            assertTrue(prompt.contains("SAYOFA"))
        }
    }

    @Test fun egyptianIsTheDefaultArabicVoice() {
        val arabicOption = VoiceLanguages.presets.first { it.code == "ar" }
        assertTrue(arabicOption.bcp47 == "ar-EG")
        assertTrue(VoiceLanguages.normalize("ar") == "ar")
    }
}
