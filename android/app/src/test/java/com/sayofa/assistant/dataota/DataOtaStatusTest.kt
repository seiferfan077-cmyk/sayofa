package com.sayofa.assistant.dataota

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** حالة القناة في الإعدادات: بتقول فيه إيه مستني، أو آخر رفض، أو إن مفيش حاجة. */
class DataOtaStatusTest {

    @Test
    fun `an empty channel says so plainly`() {
        val status = DataOtaStatus()
        assertFalse(status.pending)
        assertTrue(status.summary().contains("مفيش"))
    }

    @Test
    fun `a staged update is announced as pending`() {
        val status = DataOtaStatus(stagedSha256 = "d".repeat(64), stagedFileCount = 3)
        assertTrue(status.pending)
        assertTrue(status.summary().contains("3"))
    }

    @Test
    fun `a rejection is shown with its reason`() {
        val status = DataOtaStatus(lastRejection = "بصمة الملف مش مطابقة للمعلن.")
        assertTrue(status.summary().contains("بصمة"))
    }
}
