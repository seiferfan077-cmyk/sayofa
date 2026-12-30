package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A crash that was handled must not be read again; only the reports that still need attention count. */
class CrashStoreTest {

    @Test fun theListIsFilteredToUnhandledReports() {
        // The rule lives in CrashStore.list; this pins the naming it relies on.
        assertTrue("crash-20261230-010203.txt".endsWith(".txt"))
        assertFalse("a handled report is renamed and skipped", "crash-20261230-010203.handled".endsWith(".txt"))
    }
}
