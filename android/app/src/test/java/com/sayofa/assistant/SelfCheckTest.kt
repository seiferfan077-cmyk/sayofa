package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the self-check says about a crash, a fault and the control state, and the repair it picks. */
class SelfCheckTest {

    private fun crash(type: String, message: String) = "type: $type\nmessage: $message\n"

    @Test fun noAccountIsNamedFirst() {
        val d = SelfCheck.diagnose("", null, Access.State.ON, hasCredentials = false)
        assertEquals("no-account", d.id)
        assertTrue(d.note.contains("حساب"))
    }

    @Test fun aQuotaFaultIsClearedAndTheUserIsToldToSwitchModel() {
        val fault = SessionFault(65, "chatgpt", "rate limit", SessionFault.Fix.SWITCH_ASSISTANT)
        val d = SelfCheck.diagnose("", fault, Access.State.ON, true)
        assertEquals(Diagnosis.Repair.CLEAR_FAULT, d.repair)
        assertTrue(d.note.contains("غيّر الموديل"))
    }

    @Test fun aDroppedControlIsReArmedButNotFaked() {
        val d = SelfCheck.diagnose("", null, Access.State.DROPPED, true)
        assertEquals("access-dropped", d.id)
        assertEquals(Diagnosis.Repair.REARM_WAKE, d.repair)
        assertTrue(d.note.contains("لازم تفتح الصلاحية"))
    }

    @Test fun anOutOfMemoryCrashTrimsTheStores() {
        val d = SelfCheck.diagnose(crash("java.lang.OutOfMemoryError", "Failed to allocate"), null, Access.State.ON, true)
        assertEquals("crash-oom", d.id)
        assertEquals(Diagnosis.Repair.TRIM_STORES, d.repair)
    }

    @Test fun aNetworkCrashIsClosedAndNotRepeated() {
        val d = SelfCheck.diagnose(crash("java.net.UnknownHostException", "api.openai.com"), null, Access.State.ON, true)
        assertEquals("crash-network", d.id)
        assertEquals(Diagnosis.Repair.CLOSE_CRASH, d.repair)
    }

    @Test fun aHealthyPhoneSaysNothing() {
        val d = SelfCheck.diagnose("", null, Access.State.ON, true)
        assertEquals("healthy", d.id)
        assertEquals("", d.note)
        // Hands off when nothing is wrong: a healthy start must not delete saved crash reports.
        assertEquals(Diagnosis.Repair.NONE, d.repair)
    }

    @Test fun aPhoneThatNeverTurnedTheControlOnIsNotNagged() {
        val d = SelfCheck.diagnose("", null, Access.State.OFF, hasCredentials = true)
        assertEquals("access-off", d.id)
        assertEquals("no chat line for a fresh install", "", d.note)
    }
}
