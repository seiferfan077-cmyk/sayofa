package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The user sees one sentence per kind of failure, in their language. The provider's raw text goes to the log,
 * not to the screen. These cases hold that mapping still.
 */
class FaultTextTest {

    private fun resFor(message: String): Int =
        FaultText.resFor(SessionFault.classify("DeepSeek", message).code)

    @Test fun aQuotaFailureSaysToWaitOrSwitch() {
        assertEquals(R.string.fault_say_65, resFor("HTTP 429 {\"error\":\"rate limit\"}"))
        assertEquals(R.string.fault_say_65, resFor("insufficient_quota"))
    }

    @Test fun aKeyFailureSaysToFixTheKey() {
        assertEquals(R.string.fault_say_60, resFor("HTTP 401 Unauthorized"))
        assertEquals(R.string.fault_say_60, resFor("invalid api key"))
    }

    @Test fun aMicrophoneFailureSaysToTypeInstead() {
        assertEquals(R.string.fault_say_62, resFor("microphone permission denied"))
    }

    @Test fun lostControlsSayToTurnThemBackOn() {
        assertEquals(R.string.fault_say_63, resFor("accessibility service unavailable"))
    }

    @Test fun aScreenFailureSaysToTryAgain() {
        assertEquals(R.string.fault_say_61, resFor("screen sharing stopped"))
    }

    @Test fun anythingElseStillGetsAPlainSentence() {
        assertEquals(R.string.fault_say_64, resFor("something odd happened"))
        assertEquals(R.string.fault_say_64, resFor(""))
    }

    @Test fun everyCodeHasItsOwnSentence() {
        val codes = listOf(60, 61, 62, 63, 64, 65)
        val sentences = codes.map { FaultText.resFor(it) }.toSet()
        assertEquals(codes.size, sentences.size)
        // A code the app does not know yet still lands on the plain sentence, never on nothing.
        assertEquals(R.string.fault_say_64, FaultText.resFor(99))
        assertNotEquals(R.string.fault_say_60, FaultText.resFor(99))
    }
}
