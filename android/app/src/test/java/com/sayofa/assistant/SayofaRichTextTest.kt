package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SayofaRichTextTest {

    @Test
    fun `bold becomes red emphasis and double equals becomes marker`() {
        val spans = SayofaRichText.parseSpans("خد بالك **الموعد اتغير** والباقي ==زي ما هو== خلاص")
        assertEquals(5, spans.size)
        assertEquals(RichSpan.Plain("خد بالك "), spans[0])
        assertEquals(RichSpan.Emphasis("الموعد اتغير"), spans[1])
        assertEquals(RichSpan.Highlight("زي ما هو"), spans[3])
    }

    @Test
    fun `unclosed markers stay plain while the message is still streaming`() {
        val spans = SayofaRichText.parseSpans("الرسالة **لسه بتتكتب")
        assertEquals(listOf(RichSpan.Plain("الرسالة **لسه بتتكتب")), spans)
    }

    @Test
    fun `empty emphasis is left as plain text`() {
        assertEquals(listOf(RichSpan.Plain("****")), SayofaRichText.parseSpans("****"))
    }

    @Test
    fun `heading line becomes its own block`() {
        val blocks = SayofaRichText.parse("مقدمة\n### الخلاصة\nباقي الكلام")
        assertEquals(3, blocks.size)
        assertEquals(RichBlock.Heading("الخلاصة"), blocks[1])
    }

    @Test
    fun `closed code fence becomes a code block with its language`() {
        val blocks = SayofaRichText.parse("قبل\n```kotlin\nval x = 1\n```\nبعد")
        val code = blocks.filterIsInstance<RichBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
    }

    @Test
    fun `plain fence becomes a ready message card`() {
        val blocks = SayofaRichText.parse("اتفضل الرسالة\n```\nصباح الخير يا سارة\n```")
        val fenced = blocks.filterIsInstance<RichBlock.FencedBlock>().single()
        assertEquals("صباح الخير يا سارة", fenced.text)
    }

    @Test
    fun `unclosed fence never throws and keeps the text`() {
        val blocks = SayofaRichText.parse("```kotlin\nval x = 1", streaming = true)
        val code = blocks.filterIsInstance<RichBlock.CodeBlock>().single()
        assertEquals("val x = 1", code.code)
    }

    @Test
    fun `dash items become cards`() {
        val blocks = SayofaRichText.parse("- أول حاجة\n- تاني حاجة\n- تالت حاجة")
        val cards = blocks.filterIsInstance<RichBlock.ItemCards>().single()
        assertEquals(3, cards.items.size)
        assertEquals("تاني حاجة", cards.items[1])
    }

    @Test
    fun `numbered items become cards too`() {
        val blocks = SayofaRichText.parse("1. واحد\n2. اتنين")
        assertEquals(2, blocks.filterIsInstance<RichBlock.ItemCards>().single().items.size)
    }

    @Test
    fun `blank lines separate paragraphs`() {
        val blocks = SayofaRichText.parse("أول فقرة\n\nتاني فقرة")
        assertEquals(2, blocks.size)
    }

    @Test
    fun `markers repeat like the reference image but one heading and one big line survive`() {
        // الصورة المرجعية فيها ماركر أخضر مرتين في نفس الرد، فالحد اتظبط عليها.
        val blocks = SayofaRichText.parse("==أول== علامة\n\n==تاني== علامة\n\n### عنوان\n\n### عنوان تاني")
        val limited = SayofaRichText.enforceLimits(blocks)
        val highlights = limited.filterIsInstance<RichBlock.Paragraph>()
            .flatMap { it.spans }
            .filterIsInstance<RichSpan.Highlight>()
        assertEquals(2, highlights.size)
        assertEquals(1, limited.filterIsInstance<RichBlock.Heading>().size)
    }

    @Test
    fun `red and green can share a sentence like the reference image`() {
        val blocks = SayofaRichText.parse("**الموعد اتغير** و==الباقي زي ما هو==")
        val limited = SayofaRichText.enforceLimits(blocks)
        val spans = limited.filterIsInstance<RichBlock.Paragraph>().single().spans
        assertTrue(spans.any { it is RichSpan.Emphasis })
        assertTrue(spans.any { it is RichSpan.Highlight })
    }

    @Test
    fun `two red runs in one paragraph both survive, like the reference image`() {
        val blocks = SayofaRichText.parse("**أول** و**تاني**")
        val spans = SayofaRichText.enforceLimits(blocks).filterIsInstance<RichBlock.Paragraph>().single().spans
        assertEquals(2, spans.count { it is RichSpan.Emphasis })
    }

    @Test
    fun `empty input parses to nothing`() {
        assertTrue(SayofaRichText.parse("   ").isEmpty())
    }

    @Test
    fun leadLineIsItsOwnBlockAndOnlyOneSurvives() {
        val blocks = SayofaRichText.parse(">> أول سطر أكبر\n\nنص عادي\n\n>> سطر تاني أكبر")
        assertTrue(blocks.first() is RichBlock.Lead)
        val limited = SayofaRichText.enforceLimits(blocks)
        assertEquals(1, limited.filterIsInstance<RichBlock.Lead>().size)
    }
}
