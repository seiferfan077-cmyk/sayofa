package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading the screen happens on every single step, so the words it produces and the package labels it
 * looks up must be cheap and must never change meaning. These cases pin both.
 */
class ScreenReadSpeedTest {

    @Test fun labelCollapsesRunsOfWhitespace() {
        assertEquals("Settings Sound", cleanLabel("Settings \t\n  Sound"))
        assertEquals("a b", cleanLabel("   a      b   "))
    }

    @Test fun anEmptyOrMissingLabelStaysEmpty() {
        assertEquals("", cleanLabel(null))
        assertEquals("", cleanLabel(""))
        assertEquals("", cleanLabel("   \n\t "))
    }

    @Test fun arabicWordsKeepTheirLetters() {
        assertEquals("الأسماء والإشعارات", cleanLabel("  الأسماء   والإشعارات "))
        assertTrue(cleanLabel("إعدادات").startsWith("إ"))
    }

    @Test fun aVeryLongLabelIsCapped() {
        val long = "x".repeat(200)
        assertEquals(80, cleanLabel(long).length)
    }

    @Test fun theSamePackageIsLookedUpOnlyOnce() {
        AppLabelCache.clear()
        var loads = 0
        val loader: (String) -> String = { loads += 1; "Sayofa" }
        repeat(5) { assertEquals("Sayofa", AppLabelCache.get("com.sayofa.assistant", loader)) }
        assertEquals(1, loads)
    }

    @Test fun twoPackagesAreKeptApart() {
        AppLabelCache.clear()
        assertEquals("WhatsApp", AppLabelCache.get("com.whatsapp", { "WhatsApp" }))
        assertEquals("YouTube", AppLabelCache.get("com.google.android.youtube", { "YouTube" }))
        assertEquals("WhatsApp", AppLabelCache.get("com.whatsapp", { "should not run" }))
    }

    @Test fun aPackageThatWillNotResolveFallsBackToItsOwnName() {
        AppLabelCache.clear()
        assertEquals("com.gone.app", AppLabelCache.get("com.gone.app") { error("no such package") })
        assertEquals("", AppLabelCache.get("", { "never" }))
    }

    @Test fun clearingMakesTheNextReadLookAgain() {
        AppLabelCache.clear()
        AppLabelCache.get("com.example", { "Old" })
        AppLabelCache.clear()
        assertEquals("New", AppLabelCache.get("com.example", { "New" }))
    }
}
