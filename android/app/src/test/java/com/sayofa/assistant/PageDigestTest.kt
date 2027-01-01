package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A price on a shop page is usually not in the first paragraph. These cases pin what the model is shown instead:
 * short snippets around the numbers, quoted from the page, capped and de-duplicated.
 */
class PageDigestTest {

    @Test fun aPriceDeepInThePageStillReachesTheModel() {
        val text = "عن المنتج: لابتوب خفيف للشغل اليومي. ".repeat(40) +
            "السعر: 12,499 جنيه شامل الضريبة. الشحن 50 جنيه."
        val snippets = PageDigest.numbers(text)
        assertTrue(snippets.any { it.contains("12,499") })
        assertTrue(snippets.any { it.contains("50") })
    }

    @Test fun theSnippetCarriesTheWordsAroundTheNumber() {
        val snippet = PageDigest.numbers("السعر 12,499 جنيه شامل الضريبة", max = 1, width = 20).single()
        assertTrue(snippet.contains("12,499"))
        assertTrue(snippet.contains("السعر") || snippet.contains("جنيه"))
        assertTrue(snippet.length <= 60)
    }

    @Test fun aPageWithNoNumbersAddsNothing() {
        assertTrue(PageDigest.numbers("مفيش أرقام هنا خالص").isEmpty())
        assertTrue(PageDigest.numbers("").isEmpty())
    }

    @Test fun theListStaysShortAndDoesNotRepeatItself() {
        val text = "سعر 100 جنيه. ".repeat(30)
        val snippets = PageDigest.numbers(text, max = 3)
        assertTrue(snippets.size <= 3)
        assertEquals(snippets.size, snippets.distinct().size)
    }

    @Test fun arabicDigitsAndSeparatorsAreNotLost() {
        val snippets = PageDigest.numbers("السعر ١٢٬٤٩٩ جنيه", max = 2)
        assertTrue(snippets.any { it.contains("١٢٬٤٩٩") || it.contains("١٢") })
    }

    @Test fun thePageTableShowsTheNumbersLineOnlyWhenThereAreNumbers() {
        val withNumbers = WebPage("https://a.com", "t", "السعر 12,000 جنيه", emptyList()).describe()
        assertTrue(withNumbers.contains("NUMBERS:"))
        val without = WebPage("https://a.com", "t", "مفيش أرقام", emptyList()).describe()
        assertFalse(without.contains("NUMBERS:"))
    }
}
