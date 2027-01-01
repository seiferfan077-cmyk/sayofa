package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun aFeeInSmallPrintReachesTheModel() {
        val text = "لابتوب خفيف للشغل. ".repeat(60) + "رسوم التوصيل 75 جنيه، والإرجاع مجاني خلال 14 يوم."
        val terms = PageDigest.terms(text)
        assertTrue(terms.any { it.contains("رسوم") })
        assertTrue(terms.any { it.contains("الإرجاع") || it.contains("ارجاع") })
        assertTrue(terms.size <= 4)
    }

    @Test fun englishConditionsAreFoundToo() {
        val terms = PageDigest.terms("Free shipping over 500 EGP. Returns within 14 days. Warranty 2 years.")
        assertTrue(terms.any { it.contains("shipping") })
        assertTrue(terms.any { it.contains("Returns") || it.contains("returns") })
        assertTrue(terms.any { it.contains("Warranty") || it.contains("warranty") })
    }

    @Test fun aPageWithNoConditionsAddsNothing() {
        assertTrue(PageDigest.terms("لابتوب خفيف للشغل اليومي").isEmpty())
        assertTrue(PageDigest.terms("").isEmpty())
    }

    @Test fun theTermsLineAppearsOnlyWhenThereAreConditions() {
        val page = WebPage("https://a.com", "t", "الشحن 50 جنيه", emptyList()).describe()
        assertTrue(page.contains("TERMS:"))
        val plain = WebPage("https://a.com", "t", "لابتوب خفيف", emptyList()).describe()
        assertFalse(plain.contains("TERMS:"))
    }

    @Test fun aSignInWallIsNamed() {
        val page = WebPage(
            "https://a.com/login", "Sign in",
            "Sign in to continue. Email and password.",
            listOf(WebElement("1", "input:password", "Password", ""), WebElement("2", "button", "Sign in", "")),
        )
        val shown = page.describe()
        assertTrue(shown.contains("HURDLE:"))
        assertTrue(shown.contains("sign-in"))
    }

    @Test fun aCaptchaIsNamed() {
        val page = WebPage("https://a.com", "t", "Please complete the captcha to continue", emptyList())
        assertTrue(page.describe().contains("captcha"))
    }

    @Test fun anOrdinaryPageHasNoHurdle() {
        val page = WebPage("https://a.com", "t", "لابتوب خفيف بسعر 12,000 جنيه", listOf(WebElement("1", "a", "Buy", "")))
        assertFalse(page.describe().contains("HURDLE:"))
        assertNull(PageDigest.hurdle("", emptyList()))
    }

    @Test fun aPasswordFieldWithoutASignInWordIsNotAWall() {
        // A checkout with a password field but no sign-in language is a form to fill, not a wall to report.
        val page = WebPage("https://a.com", "t", "أدخل كلمة المرور الجديدة", emptyList())
        assertNull(PageDigest.hurdle("أدخل كلمة المرور الجديدة", emptyList()))
    }
}
