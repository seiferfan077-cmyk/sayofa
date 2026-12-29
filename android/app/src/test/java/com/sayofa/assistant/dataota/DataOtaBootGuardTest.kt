package com.sayofa.assistant.dataota

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * علامة نجاح الإقلاع: أول إقلاع بيسيب فرصة للتأكيد، والإقلاع اللي بعده بيرجع لو مفيش تأكيد.
 */
class DataOtaBootGuardTest {

    @Test
    fun `no pending package means nothing to do`() {
        assertEquals(DataOtaBootGuard.Action.NONE, DataOtaBootGuard.Rule.decide(pending = false, attempts = 0))
        assertEquals(DataOtaBootGuard.Action.NONE, DataOtaBootGuard.Rule.decide(pending = false, attempts = 3))
    }

    @Test
    fun `the first start after applying gets a chance to confirm`() {
        assertEquals(DataOtaBootGuard.Action.FIRST_ATTEMPT, DataOtaBootGuard.Rule.decide(pending = true, attempts = 0))
    }

    @Test
    fun `a start that never confirmed rolls back on the next boot`() {
        assertEquals(DataOtaBootGuard.Action.ROLLBACK, DataOtaBootGuard.Rule.decide(pending = true, attempts = 1))
        assertEquals(DataOtaBootGuard.Action.ROLLBACK, DataOtaBootGuard.Rule.decide(pending = true, attempts = 2))
    }
}
