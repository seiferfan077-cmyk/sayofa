package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wrong address or a wrong header here is a silent failure: the session never opens and the user only sees
 * "did not work". These cases pin the contract of both providers.
 */
class CloudBrowserApiTest {

    @Test fun hyperbrowserSessionEndpoints() {
        assertEquals("https://api.hyperbrowser.ai/api/session", CloudBrowserApi.createUrl(CloudBrowserProvider.HYPERBROWSER))
        assertEquals(
            "https://api.hyperbrowser.ai/api/session/abc-123/stop",
            CloudBrowserApi.stopUrl(CloudBrowserProvider.HYPERBROWSER, "abc-123"),
        )
        assertEquals("PUT", CloudBrowserApi.stopMethod(CloudBrowserProvider.HYPERBROWSER))
        assertEquals("x-api-key", CloudBrowserApi.authHeader(CloudBrowserProvider.HYPERBROWSER))
    }

    @Test fun browserbaseSessionEndpoints() {
        assertEquals("https://api.browserbase.com/v1/sessions", CloudBrowserApi.createUrl(CloudBrowserProvider.BROWSERBASE))
        assertEquals(
            "https://api.browserbase.com/v1/sessions/abc-123",
            CloudBrowserApi.stopUrl(CloudBrowserProvider.BROWSERBASE, "abc-123"),
        )
        assertEquals("POST", CloudBrowserApi.stopMethod(CloudBrowserProvider.BROWSERBASE))
        assertEquals("x-bb-api-key", CloudBrowserApi.authHeader(CloudBrowserProvider.BROWSERBASE))
    }

    @Test fun theProviderComesFromTheSettingAndDefaultsSafely() {
        assertEquals(CloudBrowserProvider.HYPERBROWSER, CloudBrowserProvider.of("hyperbrowser"))
        assertEquals(CloudBrowserProvider.BROWSERBASE, CloudBrowserProvider.of("browserbase"))
        assertEquals(CloudBrowserProvider.HYPERBROWSER, CloudBrowserProvider.of(null))
        assertEquals(CloudBrowserProvider.HYPERBROWSER, CloudBrowserProvider.of(""))
        assertEquals(CloudBrowserProvider.HYPERBROWSER, CloudBrowserProvider.of("something-else"))
    }

    @Test fun aRefusalSaysWhatTheUserCanActOn() {
        // A refused key is the user's to fix; a provider outage is not. The words must not blur them.
        assertTrue(CloudBrowserApi.failureText(401, arabic = true).contains("رفض المفتاح"))
        assertTrue(CloudBrowserApi.failureText(403, arabic = false).contains("rejected the key"))
        assertTrue(CloudBrowserApi.failureText(402, arabic = true).contains("رافض الشغل"))
        assertTrue(CloudBrowserApi.failureText(429, arabic = false).contains("refusing work"))
        assertTrue(CloudBrowserApi.failureText(503, arabic = true).contains("مشكلة"))
        assertTrue(CloudBrowserApi.failureText(0, arabic = false).contains("no connection"))
        assertTrue(CloudBrowserApi.failureText(418, arabic = true).contains("418"))
        // Every code produces something, never an empty line where a reason should be.
        listOf(0, 400, 401, 402, 403, 429, 500, 503, 999).forEach {
            assertTrue(CloudBrowserApi.failureText(it, arabic = true).isNotBlank())
            assertTrue(CloudBrowserApi.failureText(it, arabic = false).isNotBlank())
        }
    }
}
