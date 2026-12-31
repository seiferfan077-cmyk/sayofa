package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Recovery is the difference between "tried again" and "tried something else". These cases pin the ladder: a
 * different step each time, and an honest stop when nothing sensible is left.
 */
class RecoveryTest {

    private fun page(title: String = "Cheapest laptops 2026") =
        WebPage("https://shop.example/phones", title, "text", listOf(WebElement("1", "a", "Search", "")))

    @Test fun aMissingElementIsLookedForFurtherDown() {
        val next = Recovery.next(WebStep.Tap("7"), attempt = 1, page = page())
        assertTrue(next != null)
        assertTrue(next!!.step is WebStep.ScrollBy)
        assertTrue(next.note.contains("further down"))
    }

    @Test fun aSecondFailureSearchesInsteadOfTappingAgain() {
        val next = Recovery.next(WebStep.Tap("7"), attempt = 2, page = page())
        val step = next?.step
        assertTrue(step is WebStep.Open)
        assertTrue((step as WebStep.Open).url.startsWith("https://duckduckgo.com/?q="))
    }

    @Test fun aThirdFailureStopsInsteadOfLooping() {
        assertNull(Recovery.next(WebStep.Tap("7"), attempt = 3, page = page()))
    }

    @Test fun aFieldThatDidNotTakeTheTextPressesEnter() {
        val next = Recovery.next(WebStep.TypeInto("3", "laptop"), attempt = 1, page = page())
        assertEquals(WebStep.Enter, next?.step)
    }

    @Test fun aDeadAddressFallsBackToSearchingForTheName() {
        val next = Recovery.next(WebStep.Open("https://gone.example"), attempt = 1, page = page("أرخص لابتوب"))
        assertTrue(next?.step is WebStep.Open)
        assertTrue((next!!.step as WebStep.Open).url.contains("duckduckgo"))
    }

    @Test fun anUnknownStepHasNoRecovery() {
        assertNull(Recovery.next(WebStep.Back, attempt = 1, page = page()))
        assertNull(Recovery.next(WebStep.Wait(300), attempt = 1, page = page()))
    }

    @Test fun theUserHearsWhatChangedAndWhyItStopped() {
        assertTrue(Recovery.note(arabic = true, why = "x").contains("طريقة تانية"))
        assertTrue(Recovery.giveUp(arabic = true, step = "tap").contains("وقفت"))
        assertTrue(Recovery.giveUp(arabic = false, step = "tap").startsWith("stopped"))
    }
}
