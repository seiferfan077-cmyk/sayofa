package com.sayofa.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The night's work, end to end with fakes: the queue is drained in order, each task gets its own browser and gives it
 * back, a refused key ends the whole night instead of repeating the same failure, and what earlier tasks found reaches
 * the next task's prompt.
 */
class NightRunTest {

    private fun queue(name: String = "night-run.log"): NightQueue {
        val file = File.createTempFile("sayofa-nightrun-", name)
        file.delete()
        return NightQueue(file)
    }

    private class FakeBrowser(private val opens: Boolean, override val failureCode: Int = 0) : NightBrowser {
        var closed = false
        var page = WebPage("https://a.com/", "t", "hello there, this page says something", listOf(WebElement("1", "a", "Go", "")))
        override val session: BrowserSession = object : BrowserSession {
            override val kind = "cloud"
            override suspend fun open(url: String) {}
            override suspend fun snapshot(): WebPage = page
            override suspend fun click(ref: String) = true
            override suspend fun type(ref: String, text: String) = true
            override suspend fun scroll(dy: Int) {}
            override suspend fun enter() {}
            override suspend fun back() {}
            override suspend fun settle(maxMs: Long) {}
            override suspend fun close() {}
        }

        override suspend fun open(): Boolean = opens
        override suspend fun close() { closed = true }
    }

    private class FakePlanner(private val replies: MutableList<String>) : Planner {
        override val name = "fake"
        val systems = ArrayList<String>()
        override suspend fun stream(turn: Turn, onText: (String) -> Unit) {
            if (turn.system.contains("reading helper", ignoreCase = true)) return
            systems += turn.system
            onText(if (replies.isEmpty()) "" else replies.removeAt(0))
        }
    }

    private class Words : WebWords {
        override fun opening() = "opening"
        override fun reading(title: String) = "reading $title"
        override fun siteMemory(host: String) = "site $host"
        override fun noPage() = "no page"
        override fun cloudTime() = "cloud time"
        override fun cloudFailed() = "cloud failed"
        override fun maxTurns(host: String) = if (host.isEmpty()) "too many turns" else "too many turns $host"
        override fun stoppedReason(reason: String) = "stopped: $reason"
        override fun noStep(host: String) = if (host.isEmpty()) "no step" else "no step $host"
        override fun failed(message: String) = "failed: $message"
        override fun reviewStart(count: Int) = "review $count"
        override fun cancelled() = "cancelled"
        override fun bankBlocked() = "bank blocked"
        override fun sameSpot(host: String) = "same spot $host"
        override fun finished() = "finished"
    }

    @Test fun theQueueIsDrainedInOrderAndEveryBrowserIsClosed() = runBlocking {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        val browsers = ArrayList<FakeBrowser>()
        val planner = FakePlanner(mutableListOf("""done "خلصت الأولى"""", """done "خلصت التانية""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(true).also { browsers += it } },
            systemFor = { "system" },
        )
        val summary = run.run()
        assertEquals(2, summary.ran)
        assertEquals(2, summary.done)
        assertEquals(0, summary.failed)
        assertTrue(browsers.all { it.closed })
        assertEquals(listOf(NightItem.DONE, NightItem.DONE), q.all().map { it.state })
        assertTrue(q.all().first().result.contains("خلصت الأولى"))
    }

    @Test fun aRefusedKeyEndsTheNightAndSaysWhyForTheRest() = runBlocking {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        val planner = FakePlanner(mutableListOf())
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(false, failureCode = 401) },
            systemFor = { "system" },
            keyRefusedLine = { "المفتاح اترفض، فالمهمة دي ما اشتغلتش." },
        )
        val summary = run.run()
        assertEquals(1, summary.ran)
        assertTrue(summary.keyRefused)
        assertEquals(2, summary.failed)
        val items = q.all()
        assertTrue(items[0].result.contains("رفض المفتاح"))
        assertTrue(items[1].result.contains("المفتاح اترفض"))
        assertEquals(NightItem.FAILED, items[1].state)
    }

    @Test fun aTemporaryProviderProblemDoesNotEndTheNight() = runBlocking {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        var attempts = 0
        val planner = FakePlanner(mutableListOf("""done "تمام""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = {
                attempts++
                if (attempts == 1) FakeBrowser(false, failureCode = 503) else FakeBrowser(true)
            },
            systemFor = { "system" },
        )
        val summary = run.run()
        assertFalse(summary.keyRefused)
        assertEquals(2, summary.ran)
        assertEquals(1, summary.failed)
        assertEquals(1, summary.done)
    }

    @Test fun aTaskThatStopsIsStoppedNotDone() = runBlocking {
        val q = queue()
        q.add("مهمة", now = 1000L)
        val planner = FakePlanner(mutableListOf("""stop "الصفحة بتطلب OTP""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(true) },
            systemFor = { "system" },
        )
        val summary = run.run()
        assertEquals(1, summary.stopped)
        assertEquals(0, summary.done)
        assertEquals(NightItem.STOPPED, q.all().first().state)
        assertTrue(q.all().first().result.contains("OTP"))
    }

    @Test fun whatEarlierTasksFoundReachesTheNextPrompt() = runBlocking {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        val planner = FakePlanner(mutableListOf("""done "لقيت السعر 12 ألف"""", """done "قارنت""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(true) },
            systemFor = { item ->
                val earlier = NightPlan.carryOver(q.all(), arabic = true)
                "system" + if (earlier.isEmpty()) "" else "\n" + earlier
            },
        )
        run.run()
        assertEquals(2, planner.systems.size)
        assertFalse(planner.systems[0].contains("لقيت السعر"))
        assertTrue(planner.systems[1].contains("لقيت السعر"))
    }

    @Test fun theTaskHistoryIsWrittenAsItHappens() = runBlocking {
        val q = queue()
        q.add("مهمة", now = 1000L)
        val begun = ArrayList<String>()
        val finished = ArrayList<String>()
        val planner = FakePlanner(mutableListOf("""done "خلصت""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(true) },
            systemFor = { "system" },
            hooks = NightRun.Hooks(
                begin = { goal -> begun += goal; "rec-1" },
                finish = { id, status, line -> finished += "$id|$status|$line" },
            ),
        )
        run.run()
        assertEquals(listOf("مهمة"), begun)
        assertTrue(finished.single().startsWith("rec-1|done|"))
    }

    @Test fun aLowBatteryStopsTheNightAndSaysWhy() = runBlocking {
        val q = queue()
        q.add("مهمة أولى", now = 1000L)
        q.add("مهمة تانية", now = 2000L)
        var checks = 0
        val planner = FakePlanner(mutableListOf("""done "خلصت الأولى""""))
        val run = NightRun(
            queue = q,
            planner = planner,
            arabic = true,
            words = Words(),
            browserFor = { FakeBrowser(true) },
            systemFor = { "system" },
            canContinue = { checks++ == 0 },
            stoppedLine = { "البطارية واطية" },
        )
        val summary = run.run()
        assertEquals(1, summary.done)
        assertEquals(1, summary.stopped)
        assertEquals(1, summary.ran)
        val items = q.all()
        assertEquals(NightItem.DONE, items[0].state)
        assertEquals(NightItem.STOPPED, items[1].state)
        assertTrue(items[1].result.contains("البطارية"))
    }
}
