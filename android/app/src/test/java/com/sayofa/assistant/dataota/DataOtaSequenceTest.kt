package com.sayofa.assistant.dataota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * تسلسل الحزم: القرار بيتاخد من «أعلى رقم اتقبل» مش من «اللي شغال دلوقتي»،
 * ومفيش أي استثناء — الرجوع ما بيفتحش باب إعادة تطبيق الحزمة اللي فشلت.
 */
class DataOtaSequenceTest {

    @Test
    fun `a higher sequence applies`() {
        assertEquals(DataOtaSequence.Decision.Apply, DataOtaSequence.decide(6, 5))
    }

    @Test
    fun `the same sequence is refused`() {
        assertTrue(DataOtaSequence.decide(5, 5) is DataOtaSequence.Decision.Refuse)
    }

    @Test
    fun `an older sequence is refused`() {
        assertTrue(DataOtaSequence.decide(4, 5) is DataOtaSequence.Decision.Refuse)
    }

    @Test
    fun `after a rollback the failed sequence is refused and the next one passes`() {
        // طبّقنا ٥ (highest=5) → رجعنا لـ٤ (appliedSeq=4، highest=5) → إعادة ٥ مرفوضة، و٦ مقبولة.
        val highestAfterRollback = DataOtaSequence.nextHighest(previous = 4, accepted = 5)
        assertEquals(5L, highestAfterRollback)
        assertTrue(DataOtaSequence.decide(5, highestAfterRollback) is DataOtaSequence.Decision.Refuse)
        assertEquals(DataOtaSequence.Decision.Apply, DataOtaSequence.decide(6, highestAfterRollback))
    }

    @Test
    fun `the highest accepted sequence never goes down`() {
        assertEquals(5L, DataOtaSequence.nextHighest(5, 4))
        assertEquals(5L, DataOtaSequence.nextHighest(5, null))
        assertEquals(7L, DataOtaSequence.nextHighest(5, 7))
        assertEquals(null, DataOtaSequence.nextHighest(null, null))
        assertEquals(3L, DataOtaSequence.nextHighest(null, 3))
    }

    @Test
    fun `a manifest with no sequence falls back to the hash rule`() {
        assertEquals(DataOtaSequence.Decision.Apply, DataOtaSequence.decide(null, 5))
        assertEquals(DataOtaSequence.Decision.Apply, DataOtaSequence.decide(3, null))
    }
}
