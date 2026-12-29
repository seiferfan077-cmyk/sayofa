package com.sayofa.assistant

import org.junit.Assert.*
import org.junit.Test

class ShareRequestTest {
    @Test
    fun cancellationAndMissingGrantsDiscardTheRequest() {
        val gate = ShareRequest()
        for ((ok, grant) in listOf(false to false, false to true, true to false)) {
            assertTrue(gate.begin("sayofa", true, "private"))
            assertNull(gate.finish("sayofa", ok, grant))
            assertNull(gate.finish("sayofa", true, true))
        }
    }

    @Test
    fun authorizedResultIsSingleUseAndProviderBound() {
        val gate = ShareRequest()
        assertTrue(gate.begin("sayofa", false, "task"))
        assertFalse(gate.begin("other", true, "new"))
        assertNull(gate.finish("other", true, true))
        assertTrue(gate.begin("sayofa", false, "task"))
        assertEquals(ShareRequest.Start("sayofa", false, "task"), gate.finish("sayofa", true, true))
        assertNull(gate.finish("sayofa", true, true))
    }
}
