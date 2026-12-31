package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The night queue is the promise that work keeps going while the phone is in a pocket. These cases pin the parts of
 * that promise that are easy to lie about: a task that died is put back, not called done; the report counts what
 * happened; the file survives a restart.
 */
class NightQueueTest {

    private fun queue(name: String = "night.log"): NightQueue {
        val file = File.createTempFile("sayofa-night-", name)
        file.delete()
        return NightQueue(file)
    }

    @Test fun aTaskIsAddedOnceAndWaitsItsTurn() {
        val q = queue()
        assertNotNull(q.add("ابحث عن أرخص لابتوب", now = 1000L))
        assertNull(q.add("ابحث عن أرخص لابتوب", now = 1100L))
        assertEquals(1, q.pending().size)
        assertEquals("ابحث عن أرخص لابتوب", q.pending().first().goal)
    }

    @Test fun startingATaskMarksItRunningSoACrashIsVisible() {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        val first = q.startNext(now = 3000L)
        assertEquals("مهمة أولى", first?.goal)
        assertEquals(NightItem.RUNNING, first?.state)
        assertEquals(1, first?.attempts)
        assertEquals(1, q.pending().size)
        assertEquals("مهمة تانية", q.pending().first().goal)
    }

    @Test fun finishingWritesTheEndingNotJustTheState() {
        val q = queue()
        val item = q.add("قارن أسعار", now = 1000L)!!
        q.startNext(now = 2000L)
        q.finish(item.id, NightItem.DONE, "أرخص سعر 12 ألف", now = 3000L)
        val back = q.all().first()
        assertEquals(NightItem.DONE, back.state)
        assertEquals("أرخص سعر 12 ألف", back.result)
        assertEquals(3000L, back.endedAt)
        assertTrue(q.pending().isEmpty())
    }

    @Test fun aTaskThatDiedWithTheAppGoesBackOnceThenFailsHonestly() {
        val q = queue()
        q.add("مهمة", now = 1000L)
        q.startNext(now = 2000L)
        assertEquals(1, q.requeueInterrupted(now = 3000L))
        assertEquals(NightItem.QUEUED, q.all().first().state)
        // It dies a second time: that is a failure, and it says so instead of staying alive forever.
        q.startNext(now = 4000L)
        assertEquals(0, q.requeueInterrupted(now = 5000L))
        val item = q.all().first()
        assertEquals(NightItem.FAILED, item.state)
        assertTrue(item.result.contains("twice"))
    }

    @Test fun theReportCountsWhatActuallyHappened() {
        val q = queue()
        val a = q.add("مهمة أ", now = 1000L)!!
        val b = q.add("مهمة ب", now = 1100L)!!
        val c = q.add("مهمة ج", now = 1200L)!!
        q.startNext(now = 2000L)
        q.finish(a.id, NightItem.DONE, "خلصت", now = 2100L)
        q.startNext(now = 2200L)
        q.finish(b.id, NightItem.STOPPED, "وقفت: الصفحة طلبت OTP", now = 2300L)
        val report = q.report(arabic = true, since = 1500L)
        assertTrue(report.contains("1 خلصوا"))
        assertTrue(report.contains("1 وقفوا"))
        assertTrue(report.contains("1 لسه مستنيين"))
        assertTrue(report.contains("خلصت"))
        assertTrue(report.contains(c.goal.take(10)) || report.contains("لسه مستنيين"))
    }

    @Test fun anEmptyNightHasNoReport() {
        assertEquals("", queue().report(arabic = true))
    }

    @Test fun theQueueSurvivesARestart() {
        val file = File.createTempFile("sayofa-night-", "restart.log")
        file.delete()
        NightQueue(file).add("مهمة بعد الريستارت", now = 1000L)
        val again = NightQueue(file)
        assertEquals(1, again.pending().size)
        assertEquals("مهمة بعد الريستارت", again.pending().first().goal)
    }

    @Test fun theFileCannotGrowWithoutLimit() {
        val q = queue()
        (1..30).forEach { i -> q.add("مهمة رقم $i", now = 1000L + i) }
        assertTrue(q.all().size <= NightQueue.MAX)
    }

    @Test fun clearingFinishedLeavesWhatIsStillWaiting() {
        val q = queue()
        val a = q.add("خلصت", now = 1000L)!!
        q.add("مستنية", now = 1100L)
        q.startNext(now = 2000L)
        q.finish(a.id, NightItem.DONE, "تمام", now = 2100L)
        q.clearFinished()
        assertEquals(listOf("مستنية"), q.all().map { it.goal })
    }

    @Test fun aGoalWithAPipeOrNewlineDoesNotBreakTheFile() {
        val q = queue()
        q.add("افتح | نون\nواقارن", now = 1000L)
        val back = q.all().first()
        assertTrue(back.goal.contains("افتح"))
        assertTrue(!back.goal.contains('\n'))
        assertEquals(1, q.all().size)
    }

    @Test fun aRunTheUserStoppedIsClosedWithTheTruth() {
        val q = queue()
        q.add("مهمة", now = 1000L)
        q.startNext(now = 2000L)
        assertTrue(q.stopRunning("إنت وقّفتها", now = 3000L))
        val item = q.all().first()
        assertEquals(NightItem.STOPPED, item.state)
        assertEquals("إنت وقّفتها", item.result)
        assertEquals(3000L, item.endedAt)
        // Nothing was running, so a second stop changes nothing.
        assertFalse(q.stopRunning("تاني", now = 4000L))
    }

    @Test fun aStoppedRunIsNotStartedAgainByItself() {
        val q = queue()
        q.add("مهمة", now = 1000L)
        q.startNext(now = 2000L)
        q.stopRunning("إنت وقّفتها", now = 3000L)
        assertFalse(
            NightPlan.shouldRun(q.all(), "key", armed = false, now = 4000L, ceilingMs = 12 * 60_000L, graceMs = 5 * 60_000L),
        )
    }
}
