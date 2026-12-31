package com.sayofa.assistant

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.net.Uri
import android.os.Environment
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * The web section: the user writes a task, Sayofa drives the browser that sits in this screen.
 *
 * It is the same agent as on the phone screen — read the page, plan, act, check, and say why it stopped — with the
 * page's own elements as the table it reads instead of the accessibility tree. The browser is the system WebView
 * (Chromium), so there is nothing extra to install and no external app to drive.
 */
class WebAgentActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var taskInput: EditText
    private lateinit var runButton: Button
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var tasksView: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running = false
    private var pageLoading = false
    /** While true the agent stops touching the page: the user has the browser. */
    private var userHasControl = false
    private var sessionStartedAt = 0L
    /** What this site taught earlier tasks, read once at the start of the task. */
    private var siteMemory = ""
    /** The pages this task actually read, so the reading helpers see the same evidence the agent saw. */
    private val pagesSeen = ArrayList<SubPage>()
    /** What the reading helpers could not confirm: it goes into the next prompt, so the task looks again. */
    private var reviewNote = ""
    /** The helpers run once per task, never in a loop. */
    private var reviewed = false
    private lateinit var controlButton: TextView
    private lateinit var liveButton: TextView
    /** The browser this task runs on: the phone's WebView, or a real Chromium on a server. */
    private var session: BrowserSession? = null

    private val ink = 0xFF272421.toInt()
    private val muted = 0xFF77716B.toInt()
    private val paper = 0xFFFBFAF8.toInt()
    private val accent = 0xFF218DFA.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val rtl = Strings.isRtl(prefs.appLanguage)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(paper)
        }
        val bar = padding(18, 14, 18, 10)

        root.addView(TextView(this).apply {
            text = getString(R.string.web_title)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        }, bar)

        root.addView(TextView(this).apply {
            text = getString(R.string.web_lead)
            textSize = 13f
            setTextColor(muted)
            setPadding(dp(18f), 0, dp(18f), dp(10f))
        })

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), dp(10f))
        }
        taskInput = EditText(this).apply {
            hint = getString(R.string.web_task_hint)
            setHintTextColor(muted)
            setTextColor(ink)
            textSize = 15f
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) { start(); true } else false
            }
        }
        inputRow.addView(taskInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        runButton = Button(this).apply {
            text = getString(R.string.web_start)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = pillDrawable(accent)
            setOnClickListener { start() }
        }
        inputRow.addView(runButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginStart = dp(8f) })
        root.addView(inputRow)

        statusView = TextView(this).apply {
            text = getString(R.string.web_ready)
            textSize = 13f
            setTextColor(muted)
            setPadding(dp(18f), 0, dp(18f), dp(4f))
        }
        root.addView(statusView)

        val controlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), 0, dp(18f), dp(6f))
        }
        // Watching the cloud browser is the point of a cloud browser: the link is a real button, not a stored string.
        liveButton = TextView(this).apply {
            text = getString(R.string.web_watch)
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accent)
            setPadding(0, dp(4f), dp(12f), dp(4f))
            visibility = View.GONE
            setOnClickListener {
                val url = session?.liveViewUrl() ?: return@setOnClickListener
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            }
        }
        controlRow.addView(liveButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        controlButton = TextView(this).apply {
            text = getString(R.string.web_take_control)
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(muted)
            setPadding(dp(8f), dp(4f), 0, dp(4f))
            setOnClickListener {
                userHasControl = !userHasControl
                text = getString(if (userHasControl) R.string.web_give_back else R.string.web_take_control)
                say(getString(if (userHasControl) R.string.web_you_have_control else R.string.web_agent_back))
            }
        }
        controlRow.addView(controlButton)
        root.addView(controlRow)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = settings.userAgentString + " Sayofa/1.0"
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    pageLoading = true
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    pageLoading = false
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView?,
                    filePathCallback: android.webkit.ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    // A file picker needs the user's hand: cancel it and say so instead of hanging the page.
                    filePathCallback?.onReceiveValue(null)
                    say(getString(R.string.web_upload_needs_you))
                    return false
                }
            }
            setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                val name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                val target = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, name)
                // The page asked for a download: fetch it here so the agent can hand the user a real file path.
                say(getString(R.string.web_downloading, name))
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        java.net.URL(url).openStream().use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        }
                        withContext(Dispatchers.Main) { say(getString(R.string.web_downloaded, target.absolutePath)) }
                    }.onFailure { withContext(Dispatchers.Main) { say(getString(R.string.web_download_failed, name)) } }
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val logScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120f))
        }
        logView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(muted)
            setPadding(dp(18f), dp(8f), dp(18f), dp(12f))
        }
        logScroll.addView(logView)
        root.addView(logScroll)

        root.addView(TextView(this).apply {
            text = getString(R.string.web_recent_tasks)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
            setPadding(dp(18f), dp(6f), dp(18f), dp(2f))
        })
        tasksView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(muted)
            setPadding(dp(18f), 0, dp(18f), dp(14f))
        }
        root.addView(tasksView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72f)))

        setContentView(root)
        showRecentTasks()

        // The orchestrator hands a web task straight to this screen: fill it and start, the user still watches.
        intent?.getStringExtra(EXTRA_TASK)?.takeIf { it.isNotBlank() }?.let { handed ->
            taskInput.setText(handed)
            runCatching { start() }
        }
    }

    /** What ran before, so the screen is not a blank box between tasks. */
    private fun showRecentTasks() {
        val recent = runCatching { TaskStore.of(this).recent(4) }.getOrDefault(emptyList())
        if (recent.isEmpty()) {
            tasksView.text = getString(R.string.web_no_tasks_yet)
            return
        }
        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
        tasksView.text = recent.joinToString("\n") { r ->
            val when_ = fmt.format(java.util.Date(r.updatedAt))
            val status = TaskStore.statusMark(r.status)
            "$status $when_  ${r.goal.take(48)}"
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun padding(l: Int, t: Int, r: Int, b: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(l.toFloat()), dp(t.toFloat()), dp(r.toFloat()), dp(b.toFloat()))
        }

    private fun pillDrawable(color: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(22f).toFloat()
    }

    private fun say(line: String) {
        statusView.text = line
        val old = logView.text?.toString().orEmpty()
        logView.text = (old + "\n" + line).trim().takeLast(4000)
    }

    private fun start() {
        if (running) { stopEverything(getString(R.string.web_stopped_by_user)); return }
        val task = taskInput.text.toString().trim()
        if (task.isEmpty()) {
            say(getString(R.string.web_need_task))
            return
        }
        val planner = plannerFor() ?: run {
            say(getString(R.string.web_need_key))
            return
        }
        running = true
        runButton.text = getString(R.string.web_stop)
        logView.text = ""
        scope.launch {
            val s = openSession()
            if (s == null) {
                stopEverything(getString(R.string.web_cloud_failed))
                return@launch
            }
            session = s
            sessionStartedAt = System.currentTimeMillis()
            liveButton.visibility = if (s.liveViewUrl() != null) View.VISIBLE else View.GONE
            val store = TaskStore.of(this@WebAgentActivity)
            val record = runCatching { store.begin(task, if (s.kind == "cloud") "web-cloud" else "web-local") }.getOrNull()
            say(getString(if (s.kind == "cloud") R.string.web_on_cloud else R.string.web_on_phone))
            s.liveViewUrl()?.let { say(getString(R.string.web_live_at, it)) }
            try {
                runTask(task, planner, record?.id)
            } finally {
                runCatching { s.close() }
                session = null
                record?.let { r ->
                    runCatching { store.finish(r.id, TaskRecord.STOPPED, statusView.text.toString()) }
                }
            }
        }
    }

    private fun stopEverything(reason: String) {
        running = false
        runButton.text = getString(R.string.web_start)
        say(reason)
    }

    /**
     * The cloud browser is used when the user put their own key in the settings; otherwise the task runs on the
     * phone. A cloud session that cannot open says so and falls back, instead of pretending to work.
     */
    private suspend fun openSession(): BrowserSession? {
        val prefs = Prefs(this)
        val key = prefs.cloudBrowserKey
        if (!key.isNullOrBlank()) {
            val provider = CloudBrowserProvider.of(prefs.cloudBrowserProvider)
            val cloud = CloudBrowserSession(provider, key)
            // Hold it before connecting: if the screen closes while it is still opening, onDestroy can stop it.
            session = cloud
            if (cloud.connect()) return cloud
            session = null
            say(getString(R.string.web_cloud_failed))
        }
        return LocalWebSession(webView) { pageLoading = it }
    }

    /** A turn-based planner, because a realtime voice session cannot be driven by a command loop. */
    private fun plannerFor(): Planner? {
        val prefs = Prefs(this)
        return when (prefs.provider) {
            "openrouter" -> prefs.openrouterKey?.let { OpenRouterPlanner(it, prefs.openrouterModel) }
            "deepseek" -> prefs.deepseekKey?.let { DeepSeekPlanner(it, prefs.deepseekModel) }
            "chatgpt" -> if (prefs.chatGptSignedIn) ChatGptPlanner(ChatGptAuth(prefs), prefs.chatGptModel, prefs.chatGptEffectiveEffort(prefs.chatGptModel)) else null
            "claude" -> prefs.bridgeUrl.takeIf { it.isNotBlank() }?.let { BridgePlanner(it, prefs.claudeModel, prefs.claudeEffort) }
            else -> prefs.geminiKey?.let { GeminiFlashPlanner(it, prefs.geminiFlashModel) }
                ?: prefs.deepseekKey?.let { DeepSeekPlanner(it, prefs.deepseekModel) }
        }
    }

    private suspend fun runTask(task: String, planner: Planner, recordId: String? = null) {
        val prefs = Prefs(this)
        val arabic = prefs.languageMode != "en"
        // The phone's own memory (what the user told us) plus what this site did before: the agent starts informed.
        val system = WebPrompt.system(arabic) + "\n\n" + MemoryBrief.forPrompt()
        // A new task starts with its own evidence: nothing carried over from the task before it.
        pagesSeen.clear()
        reviewNote = ""
        reviewed = false
        var note = ""
        var emptyTurns = 0
        var turn = 0
        try {
            while (running && turn < MAX_TURNS) {
                turn++
                // A paid session has a ceiling of its own: it is closed before the provider's timeout, not after.
                if (session?.kind == "cloud" && System.currentTimeMillis() - sessionStartedAt > CLOUD_SESSION_MS) {
                    stopEverything(getString(R.string.web_cloud_time))
                    return
                }
                while (running && userHasControl) {
                    kotlinx.coroutines.delay(400)
                }
                val browser = session ?: run { stopEverything(getString(R.string.web_cloud_failed)); return }
                if (turn == 1) {
                    say(getString(R.string.web_opening))
                    browser.open(firstUrl(task))
                }
                browser.settle()
                var page = browser.snapshot()
                if (page.elements.isEmpty() && page.text.isBlank() && page.url.isNotBlank()) {
                    // A page that renders late looks empty for a moment: wait once more before calling it empty.
                    kotlinx.coroutines.delay(1500)
                    page = browser.snapshot()
                }
                if (page.elements.isEmpty() && page.text.isBlank() && page.url.isBlank()) {
                    stopEverything(getString(R.string.web_no_page))
                    return
                }
                if (turn == 1) {
                    val site = runCatching { SiteMemory.of(this@WebAgentActivity).forPrompt(page.url) }.getOrDefault("")
                    if (site.isNotEmpty()) say(getString(R.string.web_site_memory, SiteMemory.of(this@WebAgentActivity).hostOf(page.url)))
                    siteMemory = site
                }
                say(getString(R.string.web_reading, page.title.ifEmpty { page.url }))
                rememberPage(page)
                val out = StringBuilder()
                val base = if (siteMemory.isEmpty()) WebPrompt.turn(task, page, note, turn)
                    else siteMemory + "\n\n" + WebPrompt.turn(task, page, note, turn)
                val prompt = if (reviewNote.isEmpty()) base else reviewNote + "\n\n" + base
                withContext(Dispatchers.IO) {
                    planner.stream(Turn(task, system, prompt, null, thinking = false)) { chunk ->
                        out.append(chunk)
                    }
                }
                var acted = false
                var finished = false
                var failures = 0
                for (line in out.toString().lines()) {
                    if (!running) break
                    val step = WebSteps.parse(line) ?: continue
                    acted = true
                    recordId?.let { id -> runCatching { TaskStore.of(this@WebAgentActivity).step(id, line.trim().take(120)) } }
                    when (step) {
                        is WebStep.Done -> {
                            say(step.message)
                            runCatching {
                                SiteMemory.of(this@WebAgentActivity).remember(
                                    page.url,
                                    "task done in $turn turns: ${task.take(70)}",
                                )
                            }
                            // A second pair of eyes, in parallel, before calling it finished: three readers over the
                            // same pages, and a reader that could not confirm something sends the task back for one
                            // more look instead of a finish that guessed.
                            var sentBack = false
                            if (!reviewed && SubAgents.worthReviewing(task, pagesSeen)) {
                                reviewed = true
                                val reports = reviewInParallel(planner, task, arabic, system)
                                val merged = SubAgents.merge(reports, arabic)
                                if (merged.isNotEmpty()) {
                                    log(merged)
                                    say(SubAgents.line(reports, arabic))
                                    if (SubAgents.needsAnotherLook(reports)) {
                                        reviewNote = merged
                                        sentBack = true
                                    }
                                }
                            }
                            if (!sentBack) {
                                recordId?.let { id -> runCatching { TaskStore.of(this@WebAgentActivity).finish(id, TaskRecord.DONE, step.message) } }
                                finished = true
                            } else {
                                emptyTurns = 0
                            }
                        }
                        is WebStep.Stop -> {
                            say(getString(R.string.web_stopped_reason, step.reason))
                            runCatching {
                                SiteMemory.of(this@WebAgentActivity).remember(
                                    page.url,
                                    "stopped: ${step.reason.take(80)} (after $turn turns)",
                                )
                            }
                            finished = true
                        }
                        is WebStep.Open -> { note = "open ${step.url}"; browser.open(step.url); browser.settle() }
                        is WebStep.Tap -> {
                            note = "tap #${step.ref}"
                            if (!browser.click(step.ref)) { note = failedStep(step, ++failures, browser, arabic) }
                            browser.settle(3000)
                        }
                        is WebStep.TypeInto -> {
                            note = "type #${step.ref}"
                            if (!browser.type(step.ref, step.text)) { note = failedStep(step, ++failures, browser, arabic) }
                            browser.settle(2000)
                        }
                        is WebStep.ScrollBy -> { note = if (step.dy > 0) "scroll down" else "scroll up"; browser.scroll(step.dy); browser.settle(2000) }
                        WebStep.Enter -> { note = "enter"; browser.enter(); browser.settle(4000) }
                        WebStep.Back -> { note = "back"; browser.back(); browser.settle(3000) }
                        is WebStep.Wait -> { note = "wait ${step.ms}"; kotlinx.coroutines.delay(step.ms.toLong()) }
                    }
                    if (finished) break
                }
                if (finished) { stopEverything(statusView.text.toString()); return }
                // Proof, not assumption: the page is read again and the change is written into the next prompt.
                val after = browser.snapshot()
                rememberPage(after)
                note = WebStability.note(page, after)
                if (!acted) {
                    emptyTurns++
                    if (emptyTurns >= 2) {
                        stopEverything(getString(R.string.web_no_step))
                        return
                    }
                } else {
                    emptyTurns = 0
                }
            }
            stopEverything(getString(R.string.web_max_turns))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            say(getString(R.string.web_failed, e.message ?: e.javaClass.simpleName))
            stopEverything(statusView.text.toString())
        } finally {
            running = false
            runButton.text = getString(R.string.web_start)
        }
    }

    /**
     * A failed step is not the end: the agent tries a different step, says why, and stops with a reason when there is
     * nothing left that makes sense.
     */
    private suspend fun failedStep(step: WebStep, attempt: Int, browser: BrowserSession, arabic: Boolean): String {
        val page = browser.snapshot()
        val next = Recovery.next(step, attempt, page)
        if (next == null) {
            val reason = Recovery.giveUp(arabic, step.toString())
            say(reason)
            return reason
        }
        say(Recovery.note(arabic, next.note))
        next.step?.let { alt ->
            when (alt) {
                is WebStep.ScrollBy -> browser.scroll(alt.dy)
                is WebStep.Open -> { browser.open(alt.url); browser.settle() }
                WebStep.Enter -> browser.enter()
                else -> {}
            }
            browser.settle(2000)
        }
        return Recovery.note(arabic, next.note)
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
    private suspend fun reviewInParallel(
        planner: Planner,
        task: String,
        arabic: Boolean,
        system: String,
    ): List<SubReport> {
        val briefs = runCatching { SubAgents.briefs(task, pagesSeen, arabic) }.getOrDefault(emptyList())
        if (briefs.isEmpty()) return emptyList()
        say(getString(R.string.web_review_start, briefs.size))
        val helperSystem = SubAgents.system(arabic)
        return runCatching {
            coroutineScope {
                briefs.map { brief ->
                    async(Dispatchers.IO) {
                        val out = StringBuilder()
                        val answered = withTimeoutOrNull(SUB_AGENT_MS) {
                            runCatching {
                                planner.stream(
                                    Turn(task, helperSystem, brief.question + "\n\n" + brief.evidence, null, thinking = false),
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

    /** The running log only: the helpers' findings are worth keeping in the log without becoming the status line. */
    private fun log(line: String) {
        val old = logView.text?.toString().orEmpty()
        logView.text = (old + "\n" + line).trim().takeLast(4000)
    }

    /** Where to go first: the site named in the task, or a search for the task itself. */
    private fun firstUrl(task: String): String {
        val site = Regex("(https?://\\S+|[a-z0-9-]+\\.(com|net|org|io|eg|dev|app)\\S*)", RegexOption.IGNORE_CASE)
            .find(task)?.value
        return if (site != null) WebSteps.normalizeUrl(site)
        else "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(task, "UTF-8")
    }





    /** Waits for the page to settle, but never forever: a page that never finishes must not freeze the agent. */

    override fun onDestroy() {
        // A cloud session that outlives the screen keeps costing the user's key: close it on a plain thread,
        // because the coroutine scope is gone by the time this runs.
        val open = session
        session = null
        if (open != null) {
            Thread {
                runCatching { kotlinx.coroutines.runBlocking { open.close() } }
            }.start()
        }
        scope.cancel()
        runCatching { webView.stopLoading(); webView.destroy() }
        super.onDestroy()
    }

    companion object {
        const val MAX_TURNS = 14
        /** Pages kept for the reading helpers. */
        const val MAX_PAGES = 6
        /** How long one reading helper may take before it is reported as silent. */
        const val SUB_AGENT_MS = 40_000L
        /** How long a paid cloud session may stay open inside one task. */
        const val CLOUD_SESSION_MS = 8 * 60_000L
        const val EXTRA_TASK = "task"
        fun intent(ctx: Context, task: String? = null) =
            android.content.Intent(ctx, WebAgentActivity::class.java).apply {
                if (!task.isNullOrBlank()) putExtra(EXTRA_TASK, task)
            }
    }
}
