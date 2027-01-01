package com.sayofa.assistant

/**
 * One browser a night task can be given. It either opens, or it says why it could not: the difference between a
 * refused key and a provider that is down decides whether the rest of the night is worth trying.
 */
interface NightBrowser {
    /** True when the browser is ready to be driven. */
    suspend fun open(): Boolean

    /** The HTTP code behind a refusal, 0 when there was no answer at all. */
    val failureCode: Int

    /** The browser itself, only valid after [open] returned true. */
    val session: BrowserSession

    suspend fun close()
}

/** What a night run did, in numbers the report and the tests can both use. */
class NightSummary(
    val ran: Int,
    val done: Int,
    val failed: Int,
    val stopped: Int,
    val keyRefused: Boolean,
)

/**
 * The night's work, with no Android in it.
 *
 * The service owns the notification, the wake lock and the queue file's lifecycle; this owns the part that must be
 * right: take the next task, open one browser for it, run the same loop the screen runs, write down how it ended,
 * close the browser, and stop the whole night when the key itself is the problem.
 */
class NightRun(
    private val queue: NightQueue,
    private val planner: Planner,
    private val arabic: Boolean,
    private val words: WebWords,
    private val browserFor: (NightItem) -> NightBrowser,
    /** The prompt's fixed part for a task, including what earlier tasks tonight found. */
    private val systemFor: (NightItem) -> String,
    private val onLine: (String) -> Unit = {},
    private val siteMemoryFor: (String) -> String = { "" },
    private val rememberSite: (String, String) -> Unit = { _, _ -> },
    /** What a task says when the key itself was refused, so the rest of the queue is not left unexplained. */
    private val keyRefusedLine: () -> String = { "" },
    /** Whether the phone can still carry on: a night that runs it flat is not a night the user asked for. */
    private val canContinue: () -> Boolean = { true },
    /** What the rest of the queue says when it had to stop for that reason. */
    private val stoppedLine: () -> String = { "" },
    private val hooks: Hooks = Hooks(),
    private val maxTurns: Int = NIGHT_TURNS,
) {
    /** What the app does with a night task besides the queue: the task history, so the morning is readable there too. */
    class Hooks(
        val begin: (String) -> String? = { null },
        val step: (String, String) -> Unit = { _, _ -> },
        val finish: (String, String, String) -> Unit = { _, _, _ -> },
    )

    suspend fun run(): NightSummary {
        var ran = 0
        var done = 0
        var failed = 0
        var stopped = 0
        var keyRefused = false
        while (true) {
            if (!canContinue()) {
                // The phone itself said no (a low battery): what is left waits, and the report says why.
                val reason = stoppedLine()
                val waiting = queue.pending()
                waiting.forEach { rest -> queue.finish(rest.id, NightItem.STOPPED, reason) }
                stopped += waiting.size
                break
            }
            val item = queue.startNext() ?: break
            ran++
            val recordId = runCatching { hooks.begin(item.goal) }.getOrNull()
            val browser = browserFor(item)
            var state = NightItem.FAILED
            var line = ""
            try {
                if (browser.open()) {
                    val runner = WebRunner(
                        planner = planner,
                        system = systemFor(item),
                        arabic = arabic,
                        words = words,
                        say = { onLine(it) },
                        onStep = { step -> recordId?.let { id -> runCatching { hooks.step(id, step) } } },
                        siteMemoryFor = { url -> runCatching { siteMemoryFor(url) }.getOrDefault("") },
                        rememberSite = { url, note -> runCatching { rememberSite(url, note) } },
                        startedAt = System.currentTimeMillis(),
                        maxTurns = maxTurns,
                    )
                    val out = runner.run(item.goal, browser.session, WebStart.firstUrl(item.goal))
                    state = if (out.done) NightItem.DONE else NightItem.STOPPED
                    line = out.line
                } else {
                    line = CloudBrowserApi.failureText(browser.failureCode, arabic)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state = NightItem.FAILED
                line = e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { browser.close() }
            }
            queue.finish(item.id, state, line)
            recordId?.let { id ->
                runCatching {
                    hooks.finish(
                        id,
                        when (state) {
                            NightItem.DONE -> TaskRecord.DONE
                            NightItem.FAILED -> TaskRecord.FAILED
                            else -> TaskRecord.STOPPED
                        },
                        line,
                    )
                }
            }
            when (state) {
                NightItem.DONE -> done++
                NightItem.FAILED -> failed++
                else -> stopped++
            }
            if (state == NightItem.FAILED && NightPlan.rejectedKey(browser.failureCode)) {
                // The key is the problem: failing every remaining task one by one would only repeat the same line.
                keyRefused = true
                queue.pending().forEach { rest ->
                    queue.finish(rest.id, NightItem.FAILED, keyRefusedLine())
                    failed++
                }
                break
            }
        }
        return NightSummary(ran, done, failed, stopped, keyRefused)
    }

    companion object {
        /** A night task gets more steps than a watched one: nobody is waiting, and the item ceiling still holds. */
        const val NIGHT_TURNS = 24
    }
}
