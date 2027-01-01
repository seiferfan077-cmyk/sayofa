package com.sayofa.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How a web task ended: whether the agent said it was done, what it said, and why when it did not. */
class WebOutcome(val done: Boolean, val message: String, val reason: String) {
    /** The one line the user should hear. */
    val line: String get() = message.ifEmpty { reason }
}

/** The words the loop says, so the same loop can speak from a screen or from a night run. */
interface WebWords {
    fun opening(): String
    fun reading(title: String): String
    fun siteMemory(host: String): String
    fun noPage(): String
    fun cloudTime(): String
    fun cloudFailed(): String
    fun maxTurns(): String
    fun stoppedReason(reason: String): String
    fun noStep(): String
    fun failed(message: String): String
    fun reviewStart(count: Int): String
    fun cancelled(): String
    fun bankBlocked(): String
}

/**
 * The web task loop, with no screen in it.
 *
 * Same agent as before: read the page, plan, act, check, say why it stopped. It used to live inside the screen
 * that showed the browser, which meant a task could only run while someone was looking at it. The loop itself
 * never needed the screen, only a [BrowserSession] and a planner, so it lives here now: the screen drives it
 * while the user watches, and a night run drives the same loop while the user sleeps.
 *
 * What it may do is unchanged and not negotiable here: only the numbered elements on the page, never a password or
 * a card number, and the browser it is given is the only browser it touches.
 */
class WebRunner(
    private val planner: Planner,
    private val system: String,
    private val arabic: Boolean,
    private val words: WebWords,
    private val say: (String) -> Unit,
    private val log: (String) -> Unit = {},
    private val onStep: (String) -> Unit = {},
    private val siteMemoryFor: (String) -> String = { "" },
    private val rememberSite: (String, String) -> Unit = { _, _ -> },
    private val isCancelled: () -> Boolean = { false },
    private val pause: suspend () -> Unit = {},
    private val startedAt: Long = System.currentTimeMillis(),
    private val maxTurns: Int = MAX_TURNS,
    private val cloudCeilingMs: Long = CLOUD_CEILING_MS,
    private val reviewTimeoutMs: Long = REVIEW_MS,
) {
    /** The pages this task read, so the reading helpers see the same evidence the agent saw. */
    private val pagesSeen = ArrayList<SubPage>()

    /** What the helpers could not confirm: it goes into the next prompt, so the task looks again. */
    private var reviewNote = ""

    /** The helpers run once per task, never in a loop. */
    private var reviewed = false

    private var lastSaid = ""

    suspend fun run(goal: String, browser: BrowserSession, firstUrl: String): WebOutcome {
        var note = ""
        var emptyTurns = 0
        var turn = 0
        var siteMemory = ""
        try {
            while (!isCancelled() && turn < maxTurns) {
                turn++
                // A paid session has a ceiling of its own: it is closed before the provider's timeout, not after.
                if (browser.kind == "cloud" && System.currentTimeMillis() - startedAt > cloudCeilingMs) {
                    return stop(words.cloudTime())
                }
                pause()
                if (isCancelled()) break
                if (turn == 1) {
                    if (BankGuard.isBankSite(firstUrl)) return stop(words.bankBlocked())
                    sayLine(words.opening())
                    browser.open(firstUrl)
                }
                browser.settle()
                var page = browser.snapshot()
                if (turn == 1 && page.elements.isEmpty() && page.text.isBlank()) {
                    // The first load on a phone network can fail quietly and leave a blank page: try the address
                    // once more before planning on nothing.
                    browser.open(firstUrl)
                    browser.settle()
                    page = browser.snapshot()
                }
                if (page.elements.isEmpty() && page.text.isBlank() && page.url.isNotBlank()) {
                    // A page that renders late looks empty for a moment: wait once more before calling it empty.
                    delay(1500)
                    page = browser.snapshot()
                }
                if (page.elements.isEmpty() && page.text.isBlank() && page.url.isBlank()) return stop(words.noPage())
                if (turn == 1) {
                    val site = runCatching { siteMemoryFor(page.url) }.getOrDefault("")
                    if (site.isNotEmpty()) sayLine(words.siteMemory(SiteMemory.hostOfUrl(page.url)))
                    siteMemory = site
                }
                sayLine(words.reading(page.title.ifEmpty { page.url }))
                rememberPage(page)
                val out = StringBuilder()
                val base = if (siteMemory.isEmpty()) WebPrompt.turn(goal, page, note, turn)
                    else siteMemory + "\n\n" + WebPrompt.turn(goal, page, note, turn)
                val prompt = if (reviewNote.isEmpty()) base else reviewNote + "\n\n" + base
                withContext(Dispatchers.IO) {
                    planner.stream(Turn(goal, system, prompt, null, thinking = false)) { chunk ->
                        out.append(chunk)
                    }
                }
                var acted = false
                var finished = false
                var doneMessage = ""
                var failures = 0
                for (line in out.toString().lines()) {
                    if (isCancelled()) break
                    val step = WebSteps.parse(line) ?: continue
                    acted = true
                    onStep(line.trim().take(120))
                    when (step) {
                        is WebStep.Done -> {
                            sayLine(step.message)
                            runCatching { rememberSite(page.url, "task done in $turn turns: ${goal.take(70)}") }
                            // A second pair of eyes, in parallel, before calling it finished: three readers over the
                            // same pages, and a reader that could not confirm something sends the task back for one
                            // more look instead of a finish that guessed.
                            var sentBack = false
                            if (!reviewed && SubAgents.worthReviewing(goal, pagesSeen)) {
                                reviewed = true
                                val reports = reviewInParallel(goal)
                                val merged = SubAgents.merge(reports, arabic)
                                if (merged.isNotEmpty()) {
                                    log(merged)
                                    sayLine(SubAgents.line(reports, arabic))
                                    if (SubAgents.needsAnotherLook(reports)) {
                                        reviewNote = merged
                                        sentBack = true
                                    }
                                }
                            }
                            if (!sentBack) {
                                doneMessage = step.message
                                finished = true
                            } else {
                                emptyTurns = 0
                            }
                        }
                        is WebStep.Stop -> {
                            val line = words.stoppedReason(step.reason)
                            sayLine(line)
                            runCatching { rememberSite(page.url, "stopped: ${step.reason.take(80)} (after $turn turns)") }
                            return WebOutcome(false, line, step.reason)
                        }
                        is WebStep.Open -> {
                            // The owner's one banned category, on the web as on the phone: a bank is not opened.
                            if (BankGuard.isBankSite(step.url)) return stop(words.bankBlocked())
                            note = "open ${step.url}"
                            browser.open(step.url)
                            browser.settle()
                        }
                        is WebStep.Tap -> {
                            note = "tap #${step.ref}"
                            if (!browser.click(step.ref)) note = failedStep(step, ++failures, browser)
                            browser.settle(3000)
                        }
                        is WebStep.TypeInto -> {
                            note = "type #${step.ref}"
                            if (!browser.type(step.ref, step.text)) note = failedStep(step, ++failures, browser)
                            browser.settle(2000)
                        }
                        is WebStep.ScrollBy -> {
                            note = if (step.dy > 0) "scroll down" else "scroll up"
                            browser.scroll(step.dy)
                            browser.settle(2000)
                        }
                        WebStep.Enter -> {
                            note = "enter"
                            browser.enter()
                            browser.settle(4000)
                        }
                        WebStep.Back -> {
                            note = "back"
                            browser.back()
                            browser.settle(3000)
                        }
                        is WebStep.Wait -> {
                            note = "wait ${step.ms}"
                            delay(step.ms.toLong())
                        }
                    }
                    if (finished) break
                }
                if (finished) return WebOutcome(true, doneMessage, "")
                // Proof, not assumption: the page is read again and the change is written into the next prompt.
                val after = browser.snapshot()
                rememberPage(after)
                note = WebStability.note(page, after)
                if (!acted) {
                    emptyTurns++
                    if (emptyTurns >= 2) return stop(words.noStep())
                } else {
                    emptyTurns = 0
                }
            }
            return stop(if (isCancelled()) words.cancelled() else words.maxTurns())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val line = words.failed(e.message ?: e.javaClass.simpleName)
            sayLine(line)
            return WebOutcome(false, line, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun sayLine(line: String) {
        lastSaid = line
        say(line)
    }

    private fun stop(line: String): WebOutcome {
        sayLine(line)
        return WebOutcome(false, line, line)
    }

    /** Keeps the pages this task read, for the reading helpers: what the page said, never what was typed into it. */
    private fun rememberPage(page: WebPage) {
        if (page.url.isBlank() || page.text.trim().length <= 40) return
        if (pagesSeen.any { it.url == page.url }) return
        pagesSeen += SubPage(page.url, page.title, page.text)
        while (pagesSeen.size > MAX_PAGES) pagesSeen.removeAt(0)
    }

    /**
     * Three readers at once over the same pages, each with its own question. One that does not answer in time is
     * reported as silent, not as agreement, and a failure here never fails the task the user asked for.
     */
    private suspend fun reviewInParallel(goal: String): List<SubReport> {
        val briefs = runCatching { SubAgents.briefs(goal, pagesSeen, arabic) }.getOrDefault(emptyList())
        if (briefs.isEmpty()) return emptyList()
        sayLine(words.reviewStart(briefs.size))
        val helperSystem = SubAgents.system(arabic)
        return runCatching {
            coroutineScope {
                briefs.map { brief ->
                    async(Dispatchers.IO) {
                        val out = StringBuilder()
                        val answered = withTimeoutOrNull(reviewTimeoutMs) {
                            runCatching {
                                planner.stream(
                                    Turn(goal, helperSystem, brief.question + "\n\n" + brief.evidence, null, thinking = false),
                                ) { chunk -> out.append(chunk) }
                            }
                            true
                        } ?: false
                        if (!answered) {
                            SubReport(brief.id, brief.lens, emptyList(), false, "", answered = false)
                        } else SubAgents.parse(brief.id, brief.lens, out.toString())
                    }
                }.awaitAll()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * A failed step is not the end: the agent tries a different step, says why, and stops with a reason when there is
     * nothing left that makes sense.
     */
    private suspend fun failedStep(step: WebStep, attempt: Int, browser: BrowserSession): String {
        val page = browser.snapshot()
        val next = Recovery.next(step, attempt, page)
        if (next == null) {
            val reason = Recovery.giveUp(arabic, step.toString())
            sayLine(reason)
            return reason
        }
        sayLine(Recovery.note(arabic, next.note))
        next.step?.let { alt ->
            when (alt) {
                is WebStep.ScrollBy -> browser.scroll(alt.dy)
                is WebStep.Open -> {
                    browser.open(alt.url)
                    browser.settle()
                }
                WebStep.Enter -> browser.enter()
                else -> {}
            }
            browser.settle(2000)
        }
        return Recovery.note(arabic, next.note)
    }

    companion object {
        const val MAX_TURNS = 14
        /** Pages kept for the reading helpers. */
        const val MAX_PAGES = 6
        /** How long a paid cloud session may stay open inside one task. */
        const val CLOUD_CEILING_MS = 8 * 60_000L
        /** How long one reading helper may take before it is reported as silent. */
        const val REVIEW_MS = 40_000L
    }
}
