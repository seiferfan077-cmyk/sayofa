package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The usage ledger is the only place the phone remembers what the models cost. Each case below is a
 * real failure it must not have: a stale "today", a month that never rolls, double-counted Gemini
 * totals, a guessed price where the provider reported none, and counters that survive a new key.
 */
class UsageTallyTest {

    @Test fun aNewDayZeroesTodayButKeepsMonthAndTotal() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("deepseek", 1200, 300, null)
        t.rollTo("2026-12-31", "2026-12")
        val b = t.providers.getValue("deepseek")
        assertEquals(0, b.dayPrompt)
        assertEquals(0, b.dayCompletion)
        assertEquals(1200, b.monthPrompt)
        assertEquals(300, b.monthCompletion)
        assertEquals(1200, b.totalPrompt)
        assertEquals(300, b.totalCompletion)
        assertEquals(1, b.calls)
    }

    @Test fun aNewMonthZeroesTheMonthButKeepsTheTotal() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("gemini", 900, 100, null)
        t.rollTo("2027-01-01", "2027-01")
        val b = t.providers.getValue("gemini")
        assertEquals(0, b.monthPrompt)
        assertEquals(0, b.monthCompletion)
        assertEquals(900, b.totalPrompt)
        assertEquals(100, b.totalCompletion)
    }

    @Test fun aCallThatReportedNoTokensIsNotCounted() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("deepseek", 0, 0, null)
        assertTrue(t.isEmpty)
    }

    @Test fun tokensAddUpAcrossCallsAndProviders() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("deepseek", 100, 20, null)
        t.add("deepseek", 50, 10, null)
        t.add("openrouter", 400, 80, 0.0012)
        assertEquals(150, t.providers.getValue("deepseek").totalPrompt)
        assertEquals(2, t.providers.getValue("deepseek").calls)
        assertEquals(550, t.promptTotal())
        assertEquals(110, t.completionTotal())
        assertEquals(0.0012, t.costTotal(), 0.0000001)
    }

    @Test fun onlyARealPositiveChargeIsKept() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("openrouter", 100, 10, Double.NaN)
        t.add("openrouter", 100, 10, -1.0)
        t.add("openrouter", 100, 10, 0.0)
        assertEquals(0.0, t.costTotal(), 0.0000001)
        assertEquals(300, t.promptTotal())
    }

    @Test fun theLedgerSurvivesARestart() {
        val t = UsageTally()
        t.rollTo("2026-12-30", "2026-12")
        t.add("deepseek", 1000, 250, null)
        t.add("openrouter", 300, 60, 0.004)
        val back = UsageTally.parse(t.serialize())
        assertEquals("2026-12-30", back.day)
        assertEquals("2026-12", back.month)
        assertEquals(1000, back.providers.getValue("deepseek").totalPrompt)
        assertEquals(250, back.providers.getValue("deepseek").totalCompletion)
        assertEquals(300, back.providers.getValue("openrouter").totalPrompt)
        assertEquals(0.004, back.providers.getValue("openrouter").totalCost, 0.0000001)
    }

    @Test fun aCorruptLedgerReadsAsEmptyInsteadOfCrashing() {
        assertTrue(UsageTally.parse(null).isEmpty)
        assertTrue(UsageTally.parse("").isEmpty)
        assertTrue(UsageTally.parse("garbage without a header").isEmpty)
        assertTrue(UsageTally.parse("v1\n2026-12-30\n2026-12\ndeepseek|nonsense").isEmpty)
        // Numbers that will not read back as numbers count as zero, but the row itself survives.
        val salvaged = UsageTally.parse("v1\n2026-12-30\n2026-12\ndeepseek|1|x|x|x|x|x|x|x|x|x")
        assertEquals(1, salvaged.callsTotal())
        assertEquals(0, salvaged.promptTotal())
    }

    @Test fun theSameKeysGiveTheSameFingerprint() {
        val a = UsageTally.fingerprint("dsk-1", "gmk-1", null, null, null, null)
        val b = UsageTally.fingerprint("dsk-1", "gmk-1", "", "", null, null)
        assertEquals(a, b)
    }

    @Test fun aChangedKeyGivesADifferentFingerprint() {
        val before = UsageTally.fingerprint("dsk-1", "gmk-1", null, null, null, null)
        val after = UsageTally.fingerprint("dsk-2", "gmk-1", null, null, null, null)
        assertNotEquals(before, after)
        // The fingerprint must not contain the key itself.
        assertFalse(before.contains("dsk-1"))
        assertEquals(16, before.length)
    }

    @Test fun theProviderKeyMatchesTheAppProviderIds() {
        assertEquals("deepseek", Usage.keyFor("deepseek"))
        assertEquals("gemini", Usage.keyFor("gemini_live"))
        assertEquals("gemini", Usage.keyFor("gemini_flash"))
        assertEquals("chatgpt", Usage.keyFor("chatgpt"))
        assertEquals("openrouter", Usage.keyFor("openrouter"))
        assertEquals("claude", Usage.keyFor("claude"))
    }

    @Test fun onlyOpenRouterReportsMoney() {
        assertTrue(Usage.reportsCost("openrouter"))
        assertFalse(Usage.reportsCost("deepseek"))
        assertFalse(Usage.reportsCost("gemini_flash"))
        assertFalse(Usage.reportsCost("chatgpt"))
        assertFalse(Usage.reportsCost("claude"))
    }

    @Test fun aProviderThatNeverRanHasNoSummary() {
        assertNull(Usage.summary("nothing-recorded-in-this-test"))
    }
}
