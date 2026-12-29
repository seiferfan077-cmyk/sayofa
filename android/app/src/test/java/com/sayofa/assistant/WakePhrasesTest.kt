package com.sayofa.assistant

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The library refuses the whole engine when one keyword token is not in the model's vocabulary, so every
 * phrase is checked here against the packaged tokens.txt before a build can ship it.
 */
class WakePhrasesTest {
    private val tokens: Set<String> by lazy {
        File("src/main/assets/kws/tokens.txt").readLines()
            .mapNotNull { line -> line.trimEnd().substringBeforeLast(' ').takeIf { it.isNotEmpty() } }
            .toSet()
    }

    @Test fun everyAcceptedPhraseUsesTokensTheModelKnows() {
        assertTrue("tokens.txt is missing from the module", tokens.isNotEmpty())
        val phrases = WakeWord.PHRASES
        assertTrue("no phrases", phrases.isNotEmpty())
        for (phrase in phrases) {
            val words = phrase.tokens.trim().split(" ")
            assertTrue("empty phrase", words.isNotEmpty())
            for (token in words) {
                assertTrue("token '$token' of '${phrase.tokens}' is not in tokens.txt", token in tokens)
            }
        }
    }

    @Test fun theOriginalPhraseIsStillThere() {
        assertTrue(WakeWord.PHRASES.any { it.tokens == "▁YOU A ▁S E Y O ▁FA" })
    }

    @Test fun everyPhraseHasAThresholdWorthHaving() {
        for (phrase in WakeWord.PHRASES) {
            assertTrue("threshold out of range for '${phrase.tokens}'", phrase.threshold in 0.1f..0.9f)
            assertTrue("score out of range for '${phrase.tokens}'", phrase.score in 0.5f..5f)
        }
    }
}
