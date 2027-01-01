package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The web section lives or dies on one thing: the model writes a short line and the app must understand exactly
 * that, never something near it. Each case is a line a model really writes.
 */
class WebStepsTest {

    @Test fun openingASite() {
        assertEquals(WebStep.Open("https://example.com"), WebSteps.parse("open https://example.com"))
        assertEquals(WebStep.Open("https://example.com"), WebSteps.parse("goto example.com"))
    }

    @Test fun aBareDomainGetsHttps() {
        assertEquals("https://duckduckgo.com", WebSteps.normalizeUrl("duckduckgo.com"))
        assertEquals("http://example.com", WebSteps.normalizeUrl("http://example.com"))
        assertEquals("https://example.com", WebSteps.normalizeUrl("  https://example.com "))
    }

    @Test fun tappingAnElement() {
        assertEquals(WebStep.Tap("7"), WebSteps.parse("tap #7"))
        assertEquals(WebStep.Tap("12"), WebSteps.parse("click #12"))
        assertNull(WebSteps.parse("tap the search box"))
    }

    @Test fun typingIntoAField() {
        assertEquals(WebStep.TypeInto("3", "أرخص لابتوب"), WebSteps.parse("type #3 \"أرخص لابتوب\""))
        assertEquals(WebStep.TypeInto("5", "hello world"), WebSteps.parse("fill #5 'hello world'"))
        assertNull(WebSteps.parse("type #5 hello"))
        assertNull(WebSteps.parse("type hello"))
    }

    @Test fun scrollingGoesBothWays() {
        assertEquals(WebStep.ScrollBy(480), WebSteps.parse("scroll down"))
        assertEquals(WebStep.ScrollBy(-480), WebSteps.parse("scroll up"))
        assertEquals(WebStep.ScrollBy(900), WebSteps.parse("scroll down 900"))
    }

    @Test fun enterAndBack() {
        assertEquals(WebStep.Enter, WebSteps.parse("enter"))
        assertEquals(WebStep.Enter, WebSteps.parse("press enter"))
        assertEquals(WebStep.Back, WebSteps.parse("back"))
    }

    @Test fun waitingIsBounded() {
        assertEquals(WebStep.Wait(800), WebSteps.parse("wait 800"))
        assertEquals(WebStep.Wait(200), WebSteps.parse("wait 10"))
        assertEquals(WebStep.Wait(5000), WebSteps.parse("wait 99999"))
    }

    @Test fun finishingAndStoppingCarryTheirSentence() {
        assertEquals(WebStep.Done("أرخص سعر 12 ألف"), WebSteps.parse("done \"أرخص سعر 12 ألف\""))
        assertEquals(WebStep.Stop("الصفحة عايزة OTP"), WebSteps.parse("stop \"الصفحة عايزة OTP\""))
    }

    @Test fun proseIsNotAStep() {
        assertNull(WebSteps.parse("I will now search for the cheapest laptop"))
        assertNull(WebSteps.parse(""))
        assertNull(WebSteps.parse("```"))
    }

    @Test fun onlyRealStepsCountAsDoingSomething() {
        assertTrue(WebStep.Tap("1").mutating)
        assertTrue(WebStep.Open("https://a.com").mutating)
        assertTrue(!WebStep.Done("x").mutating)
        assertTrue(!WebStep.Stop("x").mutating)
        assertTrue(!WebStep.Wait(300).mutating)
    }

    @Test fun thePageTableShowsNumbersRolesAndWords() {
        val page = WebPage(
            url = "https://example.com",
            title = "Example",
            text = "Welcome",
            elements = listOf(
                WebElement("1", "a", "Search", ""),
                WebElement("2", "input:text", "query", "laptop"),
            ),
        )
        val table = page.describe()
        assertTrue(table.contains("URL: https://example.com"))
        assertTrue(table.contains("#1 a \"Search\""))
        assertTrue(table.contains("#2 input:text \"query\" = \"laptop\""))
    }

    @Test fun anEmptyPageSaysSoInsteadOfLookingBroken() {
        val table = WebPage("", "", "", emptyList()).describe()
        assertTrue(table.contains("no elements"))
    }

    @Test fun anElementInsideAFrameKeepsItsFrameInTheReference() {
        val tap = WebSteps.parse("tap #f2-7")
        assertEquals(WebStep.Tap("f2-7"), tap)
        val typed = WebSteps.parse("type #f1-3 \"hello\"")
        assertEquals(WebStep.TypeInto("f1-3", "hello"), typed)
    }

    @Test fun aPageThatCannotReadAFrameSaysSo() {
        val page = WebPage("https://a.com", "A", "text", emptyList(), unreadableFrames = 2)
        assertTrue(page.describe().contains("2 frame(s) from another site cannot be read"))
    }

    @Test fun aSettledPageLooksTheSameTwice() {
        val a = WebPage("https://a.com", "A", "t", listOf(WebElement("1", "a", "x", ""), WebElement("2", "b", "y", "")))
        val b = WebPage("https://a.com", "A", "t", listOf(WebElement("1", "a", "x", ""), WebElement("2", "b", "y", "")))
        assertTrue(WebStability.same(a, b))
        assertEquals("page unchanged", WebStability.note(a, b))
    }

    @Test fun aStepThatMovedThePageIsProven() {
        val before = WebPage("https://a.com", "A", "t", listOf(WebElement("1", "a", "x", "")))
        val samePage = WebPage("https://a.com", "A", "t", listOf(WebElement("1", "a", "x", ""), WebElement("2", "b", "y", "")))
        val otherPage = WebPage("https://a.com/results", "Results", "t", listOf(WebElement("1", "a", "x", "")))
        assertTrue(WebStability.note(before, samePage).startsWith("page changed"))
        assertTrue(WebStability.note(before, otherPage).startsWith("page ->"))
    }

    @Test fun aSiteWrittenInASentenceLosesTheSentencePunctuation() {
        assertEquals("https://amazon.eg", WebStart.firstUrl("افتح amazon.eg."))
        assertEquals("https://noon.com", WebStart.firstUrl("بص على noon.com, وقولي السعر"))
        assertEquals("https://example.com/a?b=1", WebStart.firstUrl("(شوف https://example.com/a?b=1)"))
    }

    @Test fun aWordThatOnlyLooksLikeASiteBecomesASearch() {
        val url = WebStart.firstUrl("اشتري com.")
        assertTrue(url.startsWith("https://duckduckgo.com/?q="))
    }
}
