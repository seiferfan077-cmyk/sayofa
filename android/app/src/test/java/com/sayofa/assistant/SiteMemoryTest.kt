package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A site is not a stranger twice. These cases pin the host matching and the note that goes into the next prompt.
 */
class SiteMemoryTest {

    private fun store(): SiteMemory {
        val f = File.createTempFile("sayofa-sites-", ".log")
        f.delete()
        return SiteMemory(f)
    }

    @Test fun theHostIsTheSiteWithoutTheNoise() {
        val s = store()
        assertEquals("example.com", s.hostOf("https://www.example.com/path?x=1"))
        assertEquals("sub.example.com", s.hostOf("http://sub.example.com:8080/a"))
        assertEquals("duckduckgo.com", s.hostOf("duckduckgo.com/?q=x"))
        assertEquals("", s.hostOf(""))
        assertEquals("", s.hostOf("not a url"))
    }

    @Test fun whatHappenedOnASiteIsRememberedForIt() {
        val s = store()
        s.remember("https://www.example.com/a", "task done in 3 turns", now = 1000L)
        val notes = s.notesFor("https://example.com/b")
        assertEquals(1, notes.size)
        assertTrue(notes.first().contains("done in 3 turns"))
    }

    @Test fun anotherSiteDoesNotGetThoseNotes() {
        val s = store()
        s.remember("https://example.com", "task done", now = 1000L)
        assertTrue(s.notesFor("https://other.com").isEmpty())
        assertEquals("", s.forPrompt("https://other.com"))
    }

    @Test fun thePromptBlockNamesTheHost() {
        val s = store()
        s.remember("https://shop.example", "search then results", now = 1000L)
        val block = s.forPrompt("https://shop.example/x")
        assertTrue(block.startsWith("MEMORY for shop.example"))
        assertTrue(block.contains("search then results"))
    }

    @Test fun theSameNoteIsNotStoredTwice() {
        val s = store()
        s.remember("https://example.com", "stopped: captcha", now = 1000L)
        s.remember("https://example.com", "stopped: captcha", now = 2000L)
        assertEquals(1, s.all().size)
    }

    @Test fun theFileCannotGrowWithoutLimit() {
        val s = store()
        repeat(SiteMemory.MAX + 10) { i -> s.remember("https://example.com", "note $i", now = 1000L + i) }
        assertEquals(SiteMemory.MAX, s.all().size)
    }

    @Test fun aPipInANoteDoesNotBreakTheFile() {
        val s = store()
        s.remember("https://example.com", "a|b\nc", now = 1000L)
        val notes = s.notesFor("https://example.com")
        assertEquals(1, notes.size)
        assertTrue(!notes.first().contains("|"))
    }
}
