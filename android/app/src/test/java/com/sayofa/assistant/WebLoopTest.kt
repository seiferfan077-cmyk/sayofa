package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The loop's two small guards, pinned on their own: it notices when it is going in circles, and it never opens a
 * link that is not a page. Both used to cost the user turns and a sentence that explained nothing.
 */
class WebLoopTest {

    private fun tap(ref: String = "1") = WebStep.Tap(ref)
    private val url = "https://a.com/"

    @Test fun threeIdenticalTapsOnAPageThatDoesNotMoveIsALoop() {
        val circles = Circles()
        assertFalse(circles.record(tap(), url, pageUnchanged = true))
        assertFalse(circles.record(tap(), url, pageUnchanged = true))
        assertTrue(circles.record(tap(), url, pageUnchanged = true))
        assertEquals(3, circles.count)
    }

    @Test fun twoIdenticalTapsAreNotALoopYet() {
        val circles = Circles()
        circles.record(tap(), url, pageUnchanged = true)
        assertFalse(circles.record(tap(), url, pageUnchanged = true))
        assertEquals(2, circles.count)
    }

    @Test fun aPageThatMovedResetsTheCount() {
        val circles = Circles()
        circles.record(tap(), url, pageUnchanged = true)
        circles.record(tap(), url, pageUnchanged = true)
        assertFalse(circles.record(tap(), url, pageUnchanged = false))
        assertEquals(0, circles.count)
        // The next two are counted from one again, so a slow page is not mistaken for a loop.
        assertFalse(circles.record(tap(), url, pageUnchanged = true))
        assertFalse(circles.record(tap(), url, pageUnchanged = true))
    }

    @Test fun aDifferentStepBreaksTheStreak() {
        val circles = Circles()
        circles.record(tap("1"), url, pageUnchanged = true)
        circles.record(tap("1"), url, pageUnchanged = true)
        assertFalse(circles.record(tap("2"), url, pageUnchanged = true))
        assertEquals(1, circles.count)
    }

    @Test fun theSameTapOnAnotherPageIsNotTheSameStep() {
        val circles = Circles()
        circles.record(tap(), url, pageUnchanged = true)
        circles.record(tap(), url, pageUnchanged = true)
        assertFalse(circles.record(tap(), "https://a.com/next", pageUnchanged = true))
    }

    @Test fun scrollingRepeatedlyIsNotALoop() {
        val circles = Circles()
        repeat(5) {
            assertFalse(circles.record(WebStep.ScrollBy(480), url, pageUnchanged = true))
        }
    }

    @Test fun waitingRepeatedlyIsNotALoop() {
        val circles = Circles()
        repeat(5) {
            assertFalse(circles.record(WebStep.Wait(800), url, pageUnchanged = true))
        }
    }

    @Test fun typingDifferentWordsIsNotTheSameStep() {
        assertFalse(WebLoop.signature(WebStep.TypeInto("5", "شحن")) == WebLoop.signature(WebStep.TypeInto("5", "سعر")))
        assertEquals(WebLoop.signature(WebStep.Tap("3")), WebLoop.signature(WebStep.Tap("3")))
    }

    @Test fun aLinkThatIsNotAPageIsRefusedBeforeItIsOpened() {
        assertFalse(WebSteps.isWebUrl("mailto:help@a.com"))
        assertFalse(WebSteps.isWebUrl("tel:+201000000000"))
        assertFalse(WebSteps.isWebUrl("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(WebSteps.isWebUrl("javascript:alert(1)"))
        assertFalse(WebSteps.isWebUrl(""))
        assertTrue(WebSteps.isWebUrl("https://a.com/"))
        assertTrue(WebSteps.isWebUrl("example.com"))
    }

    @Test fun aMailLinkKeepsItsSchemeAndASiteGetsHttps() {
        val mail = WebSteps.parse("open mailto:help@a.com")
        assertEquals(WebStep.Open("mailto:help@a.com"), mail)
        val site = WebSteps.parse("open example.com")
        assertEquals(WebStep.Open("https://example.com"), site)
    }

    @Test fun aDoneWithNoWordsParsesAsAnEmptyDoneSoTheLoopCanSpeak() {
        val step = WebSteps.parse("done")
        assertEquals(WebStep.Done(""), step)
    }

    @Test fun theLastTurnsCarryTheCountLeftAndTheEarlierOnesDoNot() {
        val page = WebPage("https://a.com/", "t", "hello there", emptyList())
        assertFalse(WebPrompt.turn("t", page, "", 1, 10).contains("TURNS LEFT"))
        assertTrue(WebPrompt.turn("t", page, "", 12, 2).contains("TURNS LEFT: 2"))
        // The last turn says it is the last turn: being cut off by the limit is not a reason to say nothing.
        assertTrue(WebPrompt.turn("t", page, "", 14, 0).contains("TURNS LEFT: this is the last turn"))
    }
}
