package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The task memory is what stops Sayofa starting every request from zero, and what stops a task dying with the app
 * without anyone noticing. These cases pin both.
 */
class TaskStoreTest {

    private fun store(name: String = "tasks-test.log"): TaskStore {
        val file = File.createTempFile("sayofa-", name)
        file.delete()
        return TaskStore(file)
    }

    @Test fun aTaskKeepsItsGoalStepsAndEnding() {
        val s = store("a.log")
        val t = s.begin("ابحث عن أرخص لابتوب", "phone", now = 1000L)
        s.step(t.id, "tap #4", now = 1100L)
        s.step(t.id, "type #5", now = 1200L)
        s.finish(t.id, TaskRecord.DONE, "أرخص سعر 12 ألف", now = 1300L)

        val back = s.recent(1).first()
        assertEquals("ابحث عن أرخص لابتوب", back.goal)
        assertEquals("phone", back.environment)
        assertEquals(TaskRecord.DONE, back.status)
        assertEquals(listOf("tap #4", "type #5"), back.steps)
        assertEquals("أرخص سعر 12 ألف", back.ending)
        assertTrue(!back.open)
    }

    @Test fun aRunningTaskIsFoundAfterARestart() {
        val s = store("b.log")
        s.begin("افتح يوتيوب وشغّل فيديو", "phone", now = 2000L)
        val lost = s.unfinished(now = 5000L)
        assertEquals("افتح يوتيوب وشغّل فيديو", lost?.goal)
    }

    @Test fun anOldUnfinishedTaskIsNotRaised() {
        val s = store("c.log")
        s.begin("مهمة قديمة", "phone", now = 1000L)
        // 13 hours later the phone was probably restarted for a reason: do not nag about it.
        assertNull(s.unfinished(now = 1000L + 13L * 60 * 60 * 1000))
    }

    @Test fun theNearestPastTaskComesFirst() {
        val s = store("d.log")
        s.begin("ابحث عن أرخص لابتوب في مصر", "phone", now = 1000L).also { s.finish(it.id, TaskRecord.DONE, "12 ألف", now = 1001L) }
        s.begin("ابحث عن أرخص موبايل", "web-local", now = 2000L).also { s.finish(it.id, TaskRecord.DONE, "8 آلاف", now = 2001L) }
        s.begin("افتح واتساب وابعت رسالة", "phone", now = 3000L).also { s.finish(it.id, TaskRecord.DONE, "اتبعتت", now = 3001L) }

        val hits = s.similar("ابحث عن أرخص لابتوب", count = 2)
        assertEquals(2, hits.size)
        assertTrue(hits.first().contains("لابتوب"))
        assertTrue(hits.any { it.contains("موبايل") })
    }

    @Test fun anUnrelatedRequestGetsNoMemory() {
        val s = store("e.log")
        s.begin("ابحث عن أرخص لابتوب", "phone", now = 1000L).also { s.finish(it.id, TaskRecord.DONE, "12 ألف", now = 1001L) }
        assertTrue(s.similar("اتصل بأمي").isEmpty())
    }

    @Test fun theFileCannotGrowWithoutLimit() {
        val s = store("f.log")
        repeat(TaskStore.MAX + 15) { i -> s.begin("مهمة رقم $i", "phone", now = 1000L + i) }
        assertEquals(TaskStore.MAX, s.all().size)
    }

    @Test fun aCorruptLineIsSkippedAndTheRestSurvive() {
        val s = store("g.log")
        s.begin("مهمة سليمة", "phone", now = 1000L)
        val file = File.createTempFile("sayofa-", "h.log").apply { writeText("garbage line\nanother|bad") }
        assertTrue(TaskStore(file).all().isEmpty())
        assertEquals(1, s.all().size)
    }

    @Test fun aGoalWithPipesOrNewlinesDoesNotBreakTheRecord() {
        val s = store("i.log")
        val t = s.begin("افتح الموقع | واعمل حاجة\nوسطر تاني", "phone", now = 1000L)
        val back = s.recent(1).first()
        assertEquals(t.id, back.id)
        assertTrue(back.goal.contains("افتح الموقع"))
        assertTrue(!back.goal.contains("\n"))
    }

    @Test fun everyEndingHasItsOwnMark() {
        assertEquals("✓", TaskStore.statusMark(TaskRecord.DONE))
        assertEquals("…", TaskStore.statusMark(TaskRecord.RUNNING))
        assertEquals("✕", TaskStore.statusMark(TaskRecord.STOPPED))
        assertEquals("✕", TaskStore.statusMark(TaskRecord.FAILED))
        assertEquals("✕", TaskStore.statusMark("something-else"))
    }

    @Test fun aTaskThatDiedWithTheProcessIsClosedNotLeftRunning() {
        val s = store("j.log")
        val t = s.begin("مهمة طويلة", "phone", now = 1000L)
        assertEquals(1, s.closeStale("the app stopped", now = 2000L))
        val back = s.recent(1).first()
        assertEquals(TaskRecord.STOPPED, back.status)
        assertEquals("the app stopped", back.ending)
        assertTrue(!back.open)
        assertEquals(t.id, back.id)
        // Nothing left to close on the second pass.
        assertEquals(0, s.closeStale("again", now = 3000L))
    }

    @Test fun aHeartbeatKeepsALongTaskAlive() {
        val s = store("k.log")
        val t = s.begin("مهمة طويلة", "phone", now = 1000L)
        s.heartbeat(t.id, now = 5000L)
        assertEquals(5000L, s.recent(1).first().updatedAt)
        assertTrue(s.recent(1).first().open)
    }

    @Test fun twoTasksInTheSameMillisecondDoNotShareAnId() {
        val s = store("same-ms.log")
        val a = s.begin("مهمة أولى", "phone", now = 5000L)
        val b = s.begin("مهمة تانية", "web-cloud", now = 5000L)
        assertNotEquals(a.id, b.id)
        s.finish(a.id, TaskRecord.DONE, "خلصت", now = 6000L)
        val records = s.all()
        assertEquals(TaskRecord.DONE, records.first { it.id == a.id }.status)
        assertEquals(TaskRecord.RUNNING, records.first { it.id == b.id }.status)
    }
}
