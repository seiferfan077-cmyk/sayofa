package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test fun networkTroubleIsWorthARetry() {
        assertTrue(RetryPolicy.isTransient("java.net.SocketTimeoutException: timeout"))
        assertTrue(RetryPolicy.isTransient("unable to resolve host api.example.com"))
        assertTrue(RetryPolicy.isTransient("HTTP 503 Service Unavailable"))
        assertTrue(RetryPolicy.isTransient("stream closed"))
    }

    @Test fun aRefusedAccountIsNot() {
        assertFalse(RetryPolicy.isTransient("HTTP 401 Unauthorized"))
        assertFalse(RetryPolicy.isTransient("invalid api key"))
        assertFalse(RetryPolicy.isTransient("usage limit reached for this plan"))
        assertFalse(RetryPolicy.isTransient("429 Too Many Requests"))
        assertFalse(RetryPolicy.isTransient(null))
        assertFalse(RetryPolicy.isTransient(""))
    }
}
