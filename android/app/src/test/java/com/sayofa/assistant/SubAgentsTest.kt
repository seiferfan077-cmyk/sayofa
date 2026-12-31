package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reading helpers are only worth having if their rules hold: they see the pages and nothing else, a helper that
 * said nothing proves nothing, a timeout is not a finding, and one chatty helper cannot flood the parent.
 */
class SubAgentsTest {

    private fun page(url: String, text: String, title: String = "") = SubPage(url, title, text)

    private val long = "سعر اللابتوب 12,000 جنيه والشحن 50 جنيه ومدة التوصيل 3 أيام. ".repeat(4)

    @Test fun oneThinPageIsNotWorthAReview() {
        assertFalse(SubAgents.worthReviewing("افتح حسابي", listOf(page("https://a.com", "short"))))
    }

    @Test fun twoReadPagesAreWorthAReview() {
        val pages = listOf(page("https://a.com/1", long), page("https://a.com/2", long))
        assertTrue(SubAgents.worthReviewing("دوّر على لابتوب", pages))
    }

    @Test fun aQuestionAboutAPriceIsWorthAReviewEvenOnOnePage() {
        assertTrue(SubAgents.worthReviewing("بكام اللابتوب ده؟", listOf(page("https://a.com", long))))
        assertTrue(SubAgents.worthReviewing("how much is this laptop", listOf(page("https://a.com", long))))
    }

    @Test fun theHelpersGetThePagesAndNeverAnEmptyBrief() {
        val briefs = SubAgents.briefs("قارن الأسعار", listOf(page("https://a.com/1", long), page("https://a.com/2", long)), arabic = true)
        assertEquals(SubAgents.MAX, briefs.size)
        briefs.forEach { b ->
            assertTrue(b.evidence.contains("https://a.com/1"))
            assertTrue(b.evidence.contains("https://a.com/2"))
            assertTrue(b.question.contains("قارن الأسعار"))
            assertTrue(b.evidence.length <= SubAgents.EVIDENCE)
        }
        assertTrue(SubAgents.briefs("x", listOf(page("https://a.com", "too short")), arabic = true).isEmpty())
    }

    @Test fun theSamePageIsNeverHandedTwiceAndOldPagesDropOut() {
        val pages = (1..9).map { page("https://a.com/$it", long) } + page("https://a.com/9", long)
        val evidence = SubAgents.evidenceOf(pages, arabic = false)
        assertEquals(SubAgents.PAGES, Regex("URL: ").findAll(evidence).count())
        assertTrue(evidence.contains("https://a.com/9"))
        assertFalse(evidence.contains("https://a.com/1\n"))
    }

    @Test fun aReplyIsReadIntoFindingsWithTheirSource() {
        val raw = """
            FIND: السعر 12,000 جنيه
            SOURCE: https://a.com/laptop
            FIND: الشحن 50 جنيه
            VERDICT: covered
        """.trimIndent()
        val r = SubAgents.parse("numbers", "الأرقام", raw)
        assertEquals(2, r.findings.size)
        assertTrue(r.findings[0].contains("12,000"))
        assertTrue(r.findings[0].contains("https://a.com/laptop"))
        assertTrue(r.covered)
        assertTrue(r.answered)
    }

    @Test fun aReplyThatNeverSaysCoveredIsNotCovered() {
        val r = SubAgents.parse("gaps", "الناقص", "FIND: مفيش سعر في الصفحة")
        assertFalse(r.covered)
        assertTrue(SubAgents.needsAnotherLook(listOf(r)))
    }

    @Test fun nothingFoundIsAFindingOfNoneNotASource() {
        val r = SubAgents.parse("numbers", "الأرقام", "FIND: none\nVERDICT: missing\nNOTE: الصفحة مفيش فيها أسعار")
        assertTrue(r.findings.isEmpty())
        assertEquals("الصفحة مفيش فيها أسعار", r.note)
        assertFalse(r.covered)
        assertTrue(SubAgents.needsAnotherLook(listOf(r)))
    }

    @Test fun aSilentHelperChangesNothing() {
        val silent = SubReport("numbers", "الأرقام", emptyList(), false, "", answered = false)
        assertFalse(SubAgents.needsAnotherLook(listOf(silent)))
        val merged = SubAgents.merge(listOf(silent), arabic = true)
        assertTrue(merged.contains("مردش"))
        assertFalse(merged.contains("ناقص"))
    }

    @Test fun aChattyHelperCannotFloodTheParent() {
        val raw = (1..20).joinToString("\n") { "FIND: ${"كلام كتير ".repeat(30)} $it\nSOURCE: https://a.com/$it" }
        val r = SubAgents.parse("numbers", "الأرقام", raw)
        assertTrue(r.findings.size <= 4)
        r.findings.forEach { assertTrue(it.length <= SubAgents.FINDING + 60) }
        val merged = SubAgents.merge(listOf(r, r, r), arabic = true)
        assertTrue(merged.length <= SubAgents.MERGED)
    }

    @Test fun theMergedBlockNamesEveryHelperAndItsVerdict() {
        val covered = SubReport("numbers", "الأرقام", listOf("السعر 12,000"), true, "")
        val missing = SubReport("conditions", "الشروط", emptyList(), false, "مفيش شروط إرجاع")
        val merged = SubAgents.merge(listOf(covered, missing), arabic = true)
        assertTrue(merged.contains("الأرقام"))
        assertTrue(merged.contains("غطّى"))
        assertTrue(merged.contains("الشروط"))
        assertTrue(merged.contains("ناقص"))
        assertTrue(merged.contains("مفيش شروط إرجاع"))
    }

    @Test fun theLineTellsTheUserWhatTheHelpersDid() {
        val reports = listOf(
            SubReport("a", "الأرقام", listOf("x"), true, ""),
            SubReport("b", "الشروط", emptyList(), false, ""),
            SubReport("c", "الناقص", emptyList(), false, "", answered = false),
        )
        assertEquals("مراجعة: 1 من 2 لقوا حاجة في الصفحات.", SubAgents.line(reports, arabic = true))
    }

    @Test fun theHelperPromptForbidsInventingNumbers() {
        assertTrue(SubAgents.system(arabic = true).contains("مفيش رقم مش مكتوب"))
        assertTrue(SubAgents.system(arabic = false).contains("never a number that is not written"))
    }
}
