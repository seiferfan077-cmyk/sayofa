package com.sayofa.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The web loop is the agent's body, and it now runs without a screen. These cases pin what it does when nobody is
 * watching: it stops when the user cancels, it says why it stopped, it never runs past its turns, and it still
 * checks a finished task with the reading helpers before calling it done.
 */
class WebRunnerTest {

    private class FakeBrowser(
        var pages: MutableList<WebPage> = mutableListOf(),
        override val kind: String = "local",
        /** How many of the first loads come back blank, as a phone network sometimes does. */
        var blankLoads: Int = 0,
    ) : BrowserSession {
        val opened = ArrayList<String>()
        var closed = false
        private var index = 0

        override suspend fun open(url: String) {
            opened += url
            index = 0
            if (blankLoads > 0) {
                blankLoads--
                blankUntilSecondLoad = true
            } else {
                blankUntilSecondLoad = false
            }
        }

        private var blankUntilSecondLoad = false

        override suspend fun snapshot(): WebPage {
            if (blankUntilSecondLoad) {
                // The first read after a failed load is the blank page the phone actually shows.
                blankUntilSecondLoad = false
                return emptyPage()
            }
            return pages.getOrElse(index) { pages.lastOrNull() ?: emptyPage() }
        }
        override suspend fun click(ref: String): Boolean = true
        override suspend fun type(ref: String, text: String): Boolean = true
        override suspend fun scroll(dy: Int) {}
        override suspend fun enter() {}
        override suspend fun back() {}
        override suspend fun settle(maxMs: Long) {}
        override suspend fun close() { closed = true }

        fun show(page: WebPage) {
            pages += page
            index = pages.size - 1
        }

        private fun emptyPage() = WebPage("", "", "", emptyList())
    }

    /** Answers with the next scripted reply, and records what it was asked. */
    private class FakePlanner(
        private val replies: MutableList<String>,
        private val helperReply: String = "",
    ) : Planner {
        override val name = "fake"
        val asks = ArrayList<String>()
        val helperAsks = ArrayList<String>()

        override suspend fun stream(turn: Turn, onText: (String) -> Unit) {
            if (turn.system.contains("reading helper", ignoreCase = true)) {
                helperAsks += turn.text
                onText(helperReply)
                return
            }
            asks += turn.text
            val reply = if (replies.isEmpty()) "" else replies.removeAt(0)
            onText(reply)
        }
    }

    private class Words : WebWords {
        override fun opening() = "opening"
        override fun reading(title: String) = "reading $title"
        override fun siteMemory(host: String) = "site memory $host"
        override fun noPage() = "no page"
        override fun cloudTime() = "cloud time is up"
        override fun cloudFailed() = "cloud failed"
        override fun maxTurns(host: String) = if (host.isEmpty()) "too many turns" else "too many turns $host"
        override fun stoppedReason(reason: String) = "stopped: $reason"
        override fun noStep(host: String) = if (host.isEmpty()) "no step" else "no step $host"
        override fun failed(message: String) = "failed: $message"
        override fun reviewStart(count: Int) = "review with $count"
        override fun cancelled() = "cancelled"
        override fun bankBlocked() = "bank blocked"
        override fun sameSpot(host: String) = "same spot $host"
        override fun finished() = "finished"
    }

    private fun page(url: String, text: String, title: String = "title") = WebPage(
        url = url,
        title = title,
        text = text,
        elements = listOf(WebElement("1", "a", "Go", "")),
    )

    private fun runner(
        planner: Planner,
        say: (String) -> Unit = {},
        log: (String) -> Unit = {},
        remembered: MutableList<String> = ArrayList(),
        cancelled: () -> Boolean = { false },
        maxTurns: Int = WebRunner.MAX_TURNS,
        startedAt: Long = System.currentTimeMillis(),
        cloudCeilingMs: Long = WebRunner.CLOUD_CEILING_MS,
    ) = WebRunner(
        planner = planner,
        system = "system",
        arabic = false,
        words = Words(),
        say = say,
        log = log,
        onStep = {},
        siteMemoryFor = { "MEMORY for the site" },
        rememberSite = { url, note -> remembered += "$url|$note" },
        isCancelled = cancelled,
        pause = {},
        startedAt = startedAt,
        maxTurns = maxTurns,
        cloudCeilingMs = cloudCeilingMs,
        reviewTimeoutMs = 200,
    )

    @Test fun aTaskThatSaysDoneEndsWithItsMessage() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("""done "السعر 12 ألف""""))
        val out = runner(planner).run("بكام؟", browser, "https://a.com/")
        assertTrue(out.done)
        assertEquals("السعر 12 ألف", out.message)
        assertEquals(listOf("https://a.com/"), browser.opened)
        assertTrue(planner.asks.first().contains("MEMORY for the site"))
    }

    @Test fun aStopIsReportedAsAStopNotAsADone() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("""stop "الصفحة بتطلب OTP""""))
        val out = runner(planner).run("اشترِ", browser, "https://a.com/")
        assertFalse(out.done)
        assertTrue(out.line.contains("OTP"))
        assertTrue(out.reason.contains("OTP"))
    }

    @Test fun cancellingStopsBeforeTheNextTurn() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        var calls = 0
        val planner = FakePlanner(mutableListOf("scroll down", "scroll down", "scroll down"))
        val out = runner(planner, cancelled = { calls++ > 0 }).run("دوّر", browser, "https://a.com/")
        assertFalse(out.done)
        assertEquals("cancelled", out.reason)
        assertEquals(0, planner.asks.size)
    }

    @Test fun theLoopNeverRunsPastItsTurns() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("scroll down", "scroll down", "scroll down", "scroll down"))
        val out = runner(planner, maxTurns = 3).run("دوّر", browser, "https://a.com/")
        assertFalse(out.done)
        assertEquals("too many turns a.com", out.reason)
        assertEquals(3, planner.asks.size)
    }

    @Test fun aReplyWithNoStepAtAllStopsInsteadOfSpinning() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("", ""))
        val out = runner(planner).run("دوّر", browser, "https://a.com/")
        assertEquals("no step a.com", out.reason)
        assertEquals(2, planner.asks.size)
    }

    @Test fun aCloudSessionStopsAtItsOwnCeiling() = runBlocking {
        val browser = FakeBrowser(kind = "cloud").apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("scroll down"))
        val out = runner(planner, startedAt = System.currentTimeMillis() - 10 * 60_000L)
            .run("دوّر", browser, "https://a.com/")
        assertEquals("cloud time is up", out.reason)
        assertTrue(planner.asks.isEmpty())
    }

    @Test fun whatTheSiteTaughtIsRememberedAndReadBack() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://www.noon.com/eg/", "hello")) }
        val planner = FakePlanner(mutableListOf("""done "تمام""""))
        val remembered = ArrayList<String>()
        val said = ArrayList<String>()
        runner(planner, say = { said += it }, remembered = remembered)
            .run("افتح نون", browser, "https://www.noon.com/eg/")
        assertTrue(remembered.any { it.startsWith("https://www.noon.com/eg/|task done") })
        assertTrue(said.contains("site memory noon.com"))
    }

    @Test fun aFinishedTaskIsCheckedByTheHelpersAndSentBackOnceWhenTheyCannotConfirm() = runBlocking {
        val long = "سعر اللابتوب 12,000 جنيه والشحن 50 جنيه. ".repeat(4)
        val browser = FakeBrowser().apply {
            show(page("https://a.com/1", long))
            show(page("https://a.com/2", long))
        }
        // First reply finishes on page one, the helper cannot confirm, the second reply finishes for real.
        val planner = FakePlanner(
            mutableListOf(
                """done "السعر 12 ألف"""",
                """done "السعر 12 ألف والشحن 50"""",
            ),
            helperReply = "FIND: none\nVERDICT: missing\nNOTE: مفيش شحن مكتوب",
        )
        val logs = ArrayList<String>()
        val out = runner(planner, log = { logs += it }).run("بكام اللابتوب والشحن؟", browser, "https://a.com/1")
        assertTrue(out.done)
        assertTrue(out.message.contains("الشحن"))
        assertEquals(2, planner.asks.size)
        assertTrue(planner.helperAsks.isNotEmpty())
        assertTrue(logs.any { it.contains("PARALLEL REVIEW") })
        // The second real turn carries the helpers' finding into its prompt.
        assertTrue(planner.asks[1].contains("PARALLEL REVIEW"))
    }

    @Test fun aBankSiteIsNeverOpened() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://www.cibeg.com/", "login")) }
        val planner = FakePlanner(mutableListOf("""done "x""""))
        val out = runner(planner).run("افتح حسابي في البنك", browser, "https://www.cibeg.com/")
        assertEquals("bank blocked", out.reason)
        assertTrue(browser.opened.isEmpty())
        assertTrue(planner.asks.isEmpty())
    }

    @Test fun aStepThatOpensABankIsRefusedMidTask() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello")) }
        val planner = FakePlanner(mutableListOf("open https://www.hsbc.com.eg/login"))
        val out = runner(planner).run("دوّر على حاجة", browser, "https://a.com/")
        assertEquals("bank blocked", out.reason)
        assertEquals(listOf("https://a.com/"), browser.opened)
    }

    @Test fun aBlankFirstLoadIsTriedOnceMoreBeforeGivingUp() = runBlocking {
        val browser = FakeBrowser(blankLoads = 1).apply { show(page("https://a.com/", "hello there")) }
        val planner = FakePlanner(mutableListOf("""done "وصلت"""", """done "تمام""""))
        val out = runner(planner).run("افتح الموقع", browser, "https://a.com/")
        assertTrue(out.done)
        // The address was opened twice: once that came back blank, once that worked.
        assertEquals(listOf("https://a.com/", "https://a.com/"), browser.opened)
    }

    @Test fun aButtonThatDoesNothingStopsTheLoopWithTheTruth() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello there")) }
        val planner = FakePlanner(mutableListOf("tap #1", "tap #1", "tap #1", "tap #1", "tap #1", "tap #1"))
        val out = runner(planner).run("اشتري الحاجة", browser, "https://a.com/")
        assertFalse(out.done)
        assertEquals("same spot a.com", out.reason)
        // Three turns, not fourteen: the loop noticed instead of spending the rest of its turns.
        assertEquals(3, planner.asks.size)
    }

    @Test fun aDoneWithNoWordsStillSaysALine() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello there")) }
        val planner = FakePlanner(mutableListOf("done"))
        val out = runner(planner).run("بكام؟", browser, "https://a.com/")
        assertTrue(out.done)
        assertEquals("finished", out.line)
    }

    @Test fun aLinkThatIsNotAPageIsNotOpened() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello there")) }
        val planner = FakePlanner(mutableListOf("open mailto:help@a.com", """done "خلاص""""))
        val out = runner(planner).run("راسل الدعم", browser, "https://a.com/")
        assertTrue(out.done)
        // Only the real page was opened: the mail link was refused, not turned into an https address.
        assertEquals(listOf("https://a.com/"), browser.opened)
        assertTrue(planner.asks[1].contains("not a page"))
        // The step's own reason is kept, not overwritten by the check of the page.
        assertTrue(planner.asks[1].contains("page unchanged"))
    }

    @Test fun theLastTurnsTellTheModelToWrapUp() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://a.com/", "hello there")) }
        val planner = FakePlanner(MutableList(6) { "scroll down" })
        runner(planner, maxTurns = 6).run("دوّر", browser, "https://a.com/")
        // Five turns left is not the end of anything; three and fewer are, and the last one says so.
        assertFalse(planner.asks[0].contains("TURNS LEFT"))
        assertFalse(planner.asks[1].contains("TURNS LEFT"))
        assertTrue(planner.asks[2].contains("TURNS LEFT: 3"))
        assertTrue(planner.asks[3].contains("TURNS LEFT: 2"))
        assertTrue(planner.asks[5].contains("TURNS LEFT: this is the last turn"))
    }

    @Test fun aStopAtTheStepLimitNamesTheSiteAndIsRemembered() = runBlocking {
        val browser = FakeBrowser().apply { show(page("https://www.noon.com/eg/", "hello there")) }
        val planner = FakePlanner(MutableList(3) { "scroll down" })
        val remembered = ArrayList<String>()
        val out = runner(planner, remembered = remembered, maxTurns = 3)
            .run("دوّر", browser, "https://www.noon.com/eg/")
        assertFalse(out.done)
        assertEquals("too many turns noon.com", out.reason)
        assertTrue(remembered.any { it.contains("stopped: the step limit was reached") })
    }
}
