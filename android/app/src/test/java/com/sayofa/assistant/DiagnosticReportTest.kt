package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The log the user sends is the only way to see what happened on their phone. These cases keep that message
 * whole: the right length, and never ending in half a character.
 */
class DiagnosticReportTest {

    @Test fun aShortTextIsLeftAlone() {
        assertEquals("Sayofa", CrashStore.cutSafely("Sayofa", 50))
        assertEquals("Sayofa", CrashStore.cutSafely("Sayofa", 6))
    }

    @Test fun aLongTextIsCutToTheLimit() {
        assertEquals(10, CrashStore.cutSafely("0123456789abcdef", 10).length)
    }

    @Test fun anEmptyLimitGivesNothing() {
        assertEquals("", CrashStore.cutSafely("something", 0))
        assertEquals("", CrashStore.cutSafely("something", -5))
    }

    @Test fun aCutNeverSplitsAnEmoji() {
        // The emoji is two chars; cutting between them would send a broken message.
        val text = "log line \uD83D\uDE00 end"
        val cut = CrashStore.cutSafely(text, 10)
        assertEquals("log line ", cut)
        assertEquals(9, cut.length)
    }

    @Test fun arabicTextSurvivesTheCut() {
        val text = "السجل الجاري للمهمة"
        assertEquals(text, CrashStore.cutSafely(text, 100))
        assertEquals(5, CrashStore.cutSafely(text, 5).length)
    }
}
