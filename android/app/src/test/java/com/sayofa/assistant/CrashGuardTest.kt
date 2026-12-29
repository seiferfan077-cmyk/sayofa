package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The places that used to be able to crash the app on bad input, now pinned down by a test. */
class CrashGuardTest {

    @Test fun aLabelWithAQuoteStillGivesAnOpenCommand() {
        val cmd = Grammar.openCommand("Ahmed \"the boss\" Ali")
        assertNotNull(cmd)
        assertEquals("open", cmd.verb)
        assertTrue("the label is kept for the caller", cmd.text!!.contains("Ahmed"))
    }

    @Test fun aPlainLabelOpensThroughTheGrammar() {
        val cmd = Grammar.openCommand("YouTube")
        assertEquals("open", cmd.verb)
        assertEquals("YouTube", cmd.text)
    }

    @Test fun anEmptyLabelStillGivesACommandAndNeverNull() {
        val cmd = Grammar.openCommand("")
        assertEquals("open", cmd.verb)
    }

    @Test fun anEmptyNameIsNotAValidAssistantName() {
        // This used to call name.first() and throw on an empty string.
        assertTrue(!SayofaLaunchName.valid(""))
        assertTrue(!SayofaLaunchName.valid("   "))
        assertTrue(SayofaLaunchName.valid("سيوفة"))
    }
}
