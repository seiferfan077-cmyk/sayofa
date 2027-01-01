package com.sayofa.assistant

import org.junit.Assert.assertEquals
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

    @Test fun toleratesTheShapesOtherPhonesWrite() {
        assertTrue("leading and trailing spaces", Access.listedIn("  $pkg/$cls  ", pkg, cls))
        assertTrue("short class after a colon", Access.listedIn("a/b:$pkg/.AgentService", pkg, cls))
        assertTrue("package only", Access.listedIn("$pkg/", pkg, cls))
        assertTrue("newlines around entries", Access.listedIn("$pkg/$cls\n", pkg, cls))
    }

    @Test fun anotherServiceOrAnEmptyListIsNotOurs() {
        assertFalse(Access.listedIn(null, pkg, cls))
        assertFalse(Access.listedIn("", pkg, cls))
        assertFalse(Access.listedIn("com.other/com.other.SomeService", pkg, cls))
        assertFalse(Access.listedIn("com.sayofa.launcher/com.sayofa.launcher.MainService", pkg, cls))
        assertFalse(Access.listedIn("com.sayofa.assistant.other/.AgentService", pkg, cls))
    }

    @Test fun splitsBothShapes() {
        assertEquals(pkg to cls, Access.split("$pkg/$cls"))
        assertEquals(pkg to ".AgentService", Access.split(" $pkg/.AgentService "))
        assertEquals(pkg to "", Access.split(pkg))
    }

    @Test fun theShortFormTheFrameworkWritesIsFound() {
        // AccessibilityManagerService writes the list with ComponentName.flattenToShortString(),
        // so a release build's service is stored as pkg/.AgentService, never as pkg/pkg.AgentService.
        assertTrue(Access.listedIn("$pkg/.AgentService", pkg, cls))
    }

    @Test fun aClassInOurOwnSubpackageIsFound() {
        assertTrue(Access.listedIn("$pkg/$pkg.core.AgentService", pkg, cls))
        assertTrue(Access.listedIn("$pkg/core.AgentService", pkg, cls))
    }

    @Test fun aDecoratedNameInOurOwnPackageIsFound() {
        // No ROM is known to write these, but the package already matched, so tolerating them is free.
        assertTrue(Access.listedIn("$pkg/$pkg.AgentService\$Inner", pkg, cls))
        assertTrue(Access.listedIn("$pkg/AgentService2", pkg, cls))
        assertTrue(Access.listedIn("$pkg/.AgentService\$1", pkg, cls))
    }

    @Test fun aDifferentClassWithOurNameAsAPrefixIsNotOurs() {
        assertFalse(Access.listedIn("$pkg/$pkg.AgentServiceX", pkg, cls))
        assertFalse(Access.listedIn("$pkg/.AgentServiceExtra", pkg, cls))
    }

    @Test fun theWholeListIsReadNotJustTheFirstEntry() {
        val raw = "com.miui.securitycenter/.Something:$pkg/.AgentService:com.other/.Thing"
        assertTrue(Access.listedIn(raw, pkg, cls))
    }

    @Test fun aBareClassNameWithoutADotIsFound() {
        assertTrue(Access.listedIn("$pkg/AgentService", pkg, cls))
    }

    @Test fun emptyEntriesInTheColonListAreIgnored() {
        assertTrue(Access.listedIn("::$pkg/.AgentService::", pkg, cls))
        assertTrue(Access.listedIn("$pkg/.AgentService:", pkg, cls))
    }
}
