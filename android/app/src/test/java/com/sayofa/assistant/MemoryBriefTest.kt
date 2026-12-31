package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The memory block that rides along with every prompt: the facts, and the last tasks. */
class MemoryBriefTest {

    @Test fun factsAreCleanedAndRepeatsDropped() {
        val facts = listOf(
            Fact("بيحب القهوة السادة"),
            Fact("  بيحب القهوة السادة  "),
            Fact(""),
            Fact("الشغل بيبدأ ٩"),
        )
        val normalized = FactsFormat.normalize(facts)
        assertEquals(2, normalized.size)
        assertEquals("بيحب القهوة السادة", normalized[0].text)
        assertEquals("الشغل بيبدأ ٩", normalized[1].text)
    }

    @Test fun newlinesAreFlattenedAndLongFactsClipped() {
        assertEquals("سطر اول سطر تاني", FactsFormat.clean("سطر اول\nسطر تاني"))
        assertEquals(200, FactsFormat.clean("ا".repeat(300)).length)
    }

    @Test fun theBriefCarriesFactsAndRecentTasks() {
        val entries = listOf(
            ChatEntry(1, 0, user = true, text = "افتح يوتيوب"),
            ChatEntry(2, 0, user = false, text = "فتحت يوتيوب", kind = ChatEntry.KIND_ANSWER),
            ChatEntry(3, 0, user = true, text = "ابعت رسالة لأحمد"),
            ChatEntry(4, 0, user = false, text = "بعتت", kind = ChatEntry.KIND_ANSWER),
        )
        val brief = MemoryBrief.build(listOf(Fact("اسمه سايوفا")), entries)
        assertTrue(brief.contains("What you already know"))
        assertTrue(brief.contains("اسمه سايوفا"))
        assertTrue(brief.contains("ابعت رسالة لأحمد"))
        // Newest task comes first.
        assertTrue(brief.indexOf("ابعت رسالة") < brief.indexOf("افتح يوتيوب"))
    }

    @Test fun notesAreNotTasks() {
        val entries = listOf(
            ChatEntry(1, 0, user = true, text = "افتح يوتيوب"),
            ChatEntry(2, 0, user = false, text = "التحكم مقفول", kind = ChatEntry.KIND_NOTE),
        )
        val brief = MemoryBrief.build(emptyList(), entries)
        assertFalse(brief.contains("التحكم مقفول"))
    }

    @Test fun anEmptyMemoryAddsNothingToThePrompt() {
        assertEquals("", MemoryBrief.build(emptyList(), emptyList()))
    }

    @Test fun theBriefStaysInsideItsLimit() {
        val facts = (1..40).map { Fact("معلومة رقم $it " + "ط".repeat(100)) }
        val brief = MemoryBrief.build(facts, emptyList(), maxChars = 500)
        assertTrue(brief.length <= 500)
    }

    @Test fun theLastPlanRidesAlongWithoutBecomingAScript() {
        val brief = MemoryBrief.build(emptyList(), emptyList(), lastPlan = "افتح يوتيوب واكتب الاسم")
        assertTrue(brief.contains("context only, not a script"))
        assertTrue(brief.contains("افتح يوتيوب واكتب الاسم"))
    }

    @Test fun noPlanAddsNothing() {
        assertEquals("", MemoryBrief.build(emptyList(), emptyList(), lastPlan = "  "))
    }

    @Test fun aFactSaysWhereItCameFrom() {
        assertEquals("منك", FactsFormat.mark(Fact.SOURCE_USER, arabic = true))
        assertEquals("اتعلّم", FactsFormat.mark(Fact.SOURCE_LEARNED, arabic = true))
        assertEquals("from you", FactsFormat.mark(Fact.SOURCE_USER, arabic = false))
        assertEquals("learned", FactsFormat.mark(Fact.SOURCE_LEARNED, arabic = false))
        // An old fact saved before sources existed still reads as the user's own words, never as invented.
        assertEquals("منك", FactsFormat.mark("", arabic = true))
    }
}
