package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fault classifier must not read a fragment as a microphone problem, and "auto" must follow the phone. */
class FaultAndLanguageTest {

    @Test fun aWordThatMerelyContainsMicIsNotAMicrophoneProblem() {
        for (message in listOf("atomic write failed", "Microsoft sign in failed", "dynamic layout error")) {
            val fault = SessionFault.classify("chatgpt", message)
            assertNotEquals("$message must not be read as a microphone fault", 62, fault.code)
        }
    }

    @Test fun aRealMicrophonePermissionProblemIsStillCaught() {
        for (message in listOf("microphone permission denied", "mic permission needed", "record_audio failed")) {
            assertEquals(message, 62, SessionFault.classify("chatgpt", message).code)
        }
    }

    @Test fun autoUsesThePhonesLanguageNotEnglish() {
        val auto = VoiceLanguages.bcp47Locale("auto", fallback = "ar-EG")
        assertEquals("ar-EG", auto)
    }

    @Test fun anExplicitLanguageWinsOverTheFallback() {
        assertEquals("ar-EG", VoiceLanguages.bcp47Locale("ar-EG", fallback = "en-US"))
        assertEquals("ar-EG", VoiceLanguages.bcp47Locale("ar", fallback = "en-US"))
        assertTrue(VoiceLanguages.bcp47Locale("en", fallback = "ar-EG").startsWith("en"))
    }
}
