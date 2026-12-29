package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    private val pkg = "com.sayofa.assistant"
    private val cls = "com.sayofa.assistant.AgentService"

    @Test fun findsTheServiceInTheSystemList() {
        assertTrue(Access.listedIn("$pkg/$cls", pkg, cls))
        assertTrue(Access.listedIn("com.other/.Thing:$pkg/$cls", pkg, cls))
        assertTrue(Access.listedIn("$pkg/.AgentService", pkg, cls))
        assertTrue(Access.listedIn("COM.SAYOFA.ASSISTANT/COM.SAYOFA.ASSISTANT.AGENTSERVICE", pkg, cls))
    }

    @Test fun anotherServiceOrAnEmptyListIsNotOurs() {
        assertFalse(Access.listedIn(null, pkg, cls))
        assertFalse(Access.listedIn("", pkg, cls))
        assertFalse(Access.listedIn("com.other/com.other.SomeService", pkg, cls))
        assertFalse(Access.listedIn("com.sayofa.launcher/com.sayofa.launcher.MainService", pkg, cls))
    }
}
