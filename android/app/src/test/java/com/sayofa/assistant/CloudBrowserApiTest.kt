package com.sayofa.assistant

import org.junit.Assert.assertEquals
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
}
