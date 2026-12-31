package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Site memory is only useful if it is honest: the right site, the newest facts, nothing the user typed,
 * and something they can look at and delete. These cases pin all four.
 */
class SiteMemoryTest {

    private fun memory(name: String = "sites.log"): SiteMemory {
        val file = File.createTempFile("sayofa-sites-", name)
        file.delete()
        return SiteMemory(file)
    }

    @Test fun aHostIsReadFromARealAddress() {
        val m = memory()
        assertEquals("amazon.eg", m.hostOf("https://www.amazon.eg/dp/B0C?th=1#top"))
        assertEquals("m.example.com", m.hostOf("m.example.com:8080/path"))
        assertEquals("", m.hostOf("not a site"))
        assertEquals("", m.hostOf(""))
    }

    @Test fun aSubdomainBelongsToTheSameSite() {
        val m = memory()
        assertEquals("amazon.eg", m.baseOf("m.amazon.eg"))
        assertEquals("example.co.uk", m.baseOf("shop.example.co.uk"))
        assertEquals("example.com", m.baseOf("a.b.c.example.com"))
        assertEquals("localhost", m.baseOf("localhost"))
    }

    @Test fun aNoteFromOneSubdomainIsReadOnAnother() {
        val m = memory()
        m.remember("https://m.amazon.eg/order", "checkout needs the saved address", now = 10L)
        assertEquals(listOf("checkout needs the saved address"), m.notesFor("https://www.amazon.eg/"))
    }

    @Test fun theExactHostWinsOverTheSiteWideNote() {
        val m = memory()
        m.remember("https://m.amazon.eg/order", "mobile layout hides the cart", now = 20L)
        m.remember("https://www.amazon.eg/order", "desktop cart is in the header", now = 10L)
        assertEquals(listOf("desktop cart is in the header"), m.notesFor("https://www.amazon.eg/"))
    }

    @Test fun aDifferentSiteGetsNothing() {
        val m = memory()
        m.remember("https://www.amazon.eg/", "cart is in the header", now = 10L)
        assertTrue(m.notesFor("https://www.noon.com/eg/").isEmpty())
        assertTrue(m.forPrompt("https://www.noon.com/eg/").isEmpty())
    }

    @Test fun thePromptLineNamesTheHostAndItsNotes() {
        val m = memory()
        m.remember("https://www.noon.com/eg/", "search box is at the top", now = 10L)
        val prompt = m.forPrompt("https://www.noon.com/eg/deals")
        assertTrue(prompt.contains("noon.com"))
        assertTrue(prompt.contains("search box is at the top"))
    }

    @Test fun forgettingOneSiteLeavesTheOthers() {
        val m = memory()
        m.remember("https://www.noon.com/", "search is at the top", now = 10L)
        m.remember("https://www.amazon.eg/", "cart is in the header", now = 20L)
        m.forget("noon.com")
        assertTrue(m.notesFor("https://www.noon.com/").isEmpty())
        assertEquals(listOf("cart is in the header"), m.notesFor("https://www.amazon.eg/"))
    }

    @Test fun oneBusySiteCannotPushOutTheOthers() {
        val m = memory()
        repeat(30) { i -> m.remember("https://www.noon.com/p$i", "note $i", now = 100L + i) }
        m.remember("https://www.amazon.eg/", "cart is in the header", now = 500L)
        assertEquals(SiteMemory.PER_HOST, m.notesFor("https://www.noon.com/", limit = 50).size)
        assertEquals(listOf("cart is in the header"), m.notesFor("https://www.amazon.eg/"))
    }

    @Test fun theNewestNoteComesFirst() {
        val m = memory()
        m.remember("https://www.noon.com/", "old fact", now = 10L)
        m.remember("https://www.noon.com/", "new fact", now = 20L)
        assertEquals(listOf("new fact", "old fact"), m.notesFor("https://www.noon.com/"))
    }

    @Test fun aNoteIsCleanedBeforeItIsKept() {
        val m = memory()
        m.remember("https://www.noon.com/", "line one|line two\nline three", now = 10L)
        val kept = m.notesFor("https://www.noon.com/").first()
        assertTrue(kept.none { it == '|' })
        assertTrue(kept.none { it == '\n' })
        assertTrue(kept.contains("line one/line two line three"))
        assertTrue(m.notesFor("https://www.noon.com/").first().length <= 160)
    }

    @Test fun theSummaryShowsWhatIsRememberedPerSite() {
        val m = memory()
        m.remember("https://www.noon.com/a", "one", now = 10L)
        m.remember("https://www.noon.com/b", "two", now = 30L)
        m.remember("https://www.amazon.eg/", "three", now = 20L)
        val summary = m.summary()
        assertEquals(2, summary.size)
        assertEquals("noon.com", summary[0].first)
        assertEquals(2, summary[0].second)
        assertEquals(30L, summary[0].third)
        assertEquals("amazon.eg", summary[1].first)
    }

    @Test fun clearingDropsEverything() {
        val m = memory()
        m.remember("https://www.noon.com/", "one", now = 10L)
        m.clear()
        assertTrue(m.all().isEmpty())
        assertTrue(m.summary().isEmpty())
    }
}
