package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three verbs the agent uses to remember, plan and explain must parse, and must not touch the phone. */
class MemoryCommandTest {

    @Test fun rememberParsesWithItsText() {
        val cmd = Grammar.parse("remember \"بيحب القهوة السادة\"")
        assertNotNull("remember must parse", cmd)
        assertEquals("remember", cmd!!.verb)
        assertEquals("بيحب القهوة السادة", cmd.text)
        assertFalse("remembering must never count as a device action", cmd.mutating)
    }

    @Test fun planParsesWithItsText() {
        val cmd = Grammar.parse("plan \"افتح يوتيوب واكتب الاسم\"")
        assertNotNull("plan must parse", cmd)
        assertEquals("plan", cmd!!.verb)
        assertFalse(cmd.mutating)
    }

    @Test fun whyParsesWithItsText() {
        val cmd = Grammar.parse("why \"الزرار ده هو اللي بيفتح الشات\"")
        assertNotNull("why must parse", cmd)
        assertEquals("why", cmd!!.verb)
        assertFalse(cmd.mutating)
    }

    @Test fun anEmptyRememberIsNotACommand() {
        assertNull(Grammar.parse("remember \"\""))
    }

    @Test fun theThreeVerbsDoNotCollideWithRealActions() {
        val tap = Grammar.parse("tap 500 900")
        assertTrue(tap!!.mutating)
        assertEquals("tap", tap.verb)
    }

    @Test fun anUnquotedArabicFactStillParses() {
        // The model often writes Arabic without quotes; the whole line is the fact.
        val cmd = Grammar.parse("remember بيحب القهوة السادة")
        assertNotNull(cmd)
        assertEquals("remember", cmd!!.verb)
        assertEquals("بيحب القهوة السادة", cmd.text)
    }

    @Test fun anUnquotedPlanAndWhyStillParse() {
        val plan = Grammar.parse("plan افتح يوتيوب واكتب الاسم")
        assertEquals("plan", plan!!.verb)
        assertEquals("افتح يوتيوب واكتب الاسم", plan.text)
        val why = Grammar.parse("why الزرار ده بيفتح الشات")
        assertEquals("why", why!!.verb)
    }
}
