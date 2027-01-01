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
    private lateinit var controlButton: TextView
    private lateinit var liveButton: TextView
    /** The browser this task runs on: the phone's WebView, or a real Chromium on a server. */
    private var session: BrowserSession? = null

    /** The running task, so a second one cannot start on the same browser while the first is still stopping. */
    private var job: kotlinx.coroutines.Job? = null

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
            visibility = View.GONE
            setOnClickListener {
                userHasControl = !userHasControl
                text = getString(if (userHasControl) R.string.web_give_back else R.string.web_take_control)
                say(getString(if (userHasControl) R.string.web_you_have_control else R.string.web_agent_back))
                // Taking over a cloud browser without seeing it is not taking over anything: open the live view.
                if (userHasControl) session?.liveViewUrl()?.let { url ->
                    runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                }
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
                // The page asked for a download: fetch it here so the agent can hand the user a real file path.
                // The name is cleaned and made unique, and the file is written through a ".part" file with a size
                // limit, so a broken download never leaves something on the phone that looks like a real file.
                val name = WebDownload.safeName(
                    android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType),
                )
                val folder = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                val target = WebDownload.freeName(folder, name)
                say(getString(R.string.web_downloading, target.name))
                scope.launch(Dispatchers.IO) {
                    val saved = runCatching { WebDownload.fetch(url, target) }
                    withContext(Dispatchers.Main) {
                        saved
                            .onSuccess { say(getString(R.string.web_downloaded, target.absolutePath, WebDownload.human(it))) }
                            .onFailure { say(getString(R.string.web_download_failed, target.name)) }
                    }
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
        if (running) {
            // The loop stops between steps, not instantly, so the button says so instead of claiming it stopped:
            // the real line ("Stopped by you") comes when the loop has actually stopped.
            running = false
            runButton.text = getString(R.string.web_start)
            say(getString(R.string.web_stopping))
            updateControls()
            return
        }
        // The last task is still finishing its step: starting a second one here would take its browser from under
        // it, and the two would write over each other's session.
        if (job?.isActive == true) {
            say(getString(R.string.web_still_stopping))
            return
        }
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
        job = scope.launch {
            val s = openSession()
            if (s == null) {
                stopEverything(getString(R.string.web_cloud_failed))
                return@launch
            }
            session = s
            sessionStartedAt = System.currentTimeMillis()
            updateControls()
            val store = TaskStore.of(this@WebAgentActivity)
            val record = runCatching { store.begin(task, if (s.kind == "cloud") "web-cloud" else "web-local") }.getOrNull()
            say(getString(if (s.kind == "cloud") R.string.web_on_cloud else R.string.web_on_phone))
            s.liveViewUrl()?.let { say(getString(R.string.web_live_at, it)) }
            try {
                runTask(task, planner, record?.id)
            } finally {
                runCatching { s.close() }
                session = null
                updateControls()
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
        updateControls()
        // The list under the browser is what ran before: after a task it is out of date unless it is read again.
        runCatching { showRecentTasks() }
    }

    /**
     * What the two buttons may offer right now. A live view exists only while a session is open, and taking control
     * only means something when the user can see the browser: the phone's own screen, or a cloud live view.
     */
    private fun updateControls() {
        val s = session
        val live = s?.liveViewUrl()
        liveButton.visibility = if (s != null && live != null) View.VISIBLE else View.GONE
        val canTakeOver = running && s != null && (s.kind == "local" || live != null)
        controlButton.visibility = if (canTakeOver) View.VISIBLE else View.GONE
        if (!canTakeOver && userHasControl) {
            userHasControl = false
            controlButton.text = getString(R.string.web_take_control)
        }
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
    private fun plannerFor(): Planner? = PlannerFactory.of(Prefs(this))

    private suspend fun runTask(task: String, planner: Planner, recordId: String? = null) {
        val prefs = Prefs(this)
        val arabic = prefs.languageMode != "en"
        // The phone's own memory (what the user told us) plus what this site did before: the agent starts informed.
        val system = WebPrompt.system(arabic) + "\n\n" + MemoryBrief.forPrompt()
        val browser = session ?: run {
            stopEverything(getString(R.string.web_cloud_failed))
            return
        }
        val runner = WebRunner(
            planner = planner,
            system = system,
            arabic = arabic,
            words = ScreenWords(),
            say = { say(it) },
            log = { log(it) },
            onStep = { line -> recordId?.let { id -> runCatching { TaskStore.of(this@WebAgentActivity).step(id, line) } } },
            siteMemoryFor = { url -> runCatching { SiteMemory.of(this@WebAgentActivity).forPrompt(url) }.getOrDefault("") },
            rememberSite = { url, note -> runCatching { SiteMemory.of(this@WebAgentActivity).remember(url, note) } },
            isCancelled = { !running },
            pause = { while (running && userHasControl) kotlinx.coroutines.delay(400) },
            startedAt = sessionStartedAt,
            maxTurns = MAX_TURNS,
            cloudCeilingMs = CLOUD_SESSION_MS,
            reviewTimeoutMs = SUB_AGENT_MS,
        )
        val outcome = runner.run(task, browser, WebStart.firstUrl(task))
        recordId?.let { id ->
            runCatching {
                if (outcome.done) TaskStore.of(this@WebAgentActivity).finish(id, TaskRecord.DONE, outcome.message)
                else TaskStore.of(this@WebAgentActivity).finish(id, TaskRecord.STOPPED, outcome.line)
            }
        }
        stopEverything(outcome.line)
        if (outcome.done && outcome.message.isNotBlank()) {
            // An answer that scrolls out of a log is an answer lost: keep it in the shade, and in the memory the
            // next task reads, so "and what was the price?" does not start from zero again.
            runCatching { AnswerNotify.show(this, task, outcome.message) }
            runCatching {
                ChatLog.append(this, user = true, text = task.take(200))
                ChatLog.append(this, user = false, text = outcome.message.take(300), kind = ChatEntry.KIND_ANSWER)
            }
        }
    }

    /** The loop's words from the strings, so the same loop speaks the app's language wherever it runs. */
    private inner class ScreenWords : WebWords {
        override fun opening() = getString(R.string.web_opening)
        override fun reading(title: String) = getString(R.string.web_reading, title)
        override fun siteMemory(host: String) = getString(R.string.web_site_memory, host)
        override fun noPage() = getString(R.string.web_no_page)
        override fun cloudTime() = getString(R.string.web_cloud_time)
        override fun cloudFailed() = getString(R.string.web_cloud_failed)
        override fun maxTurns(host: String) = if (host.isBlank()) getString(R.string.web_max_turns)
            else getString(R.string.web_max_turns_at, host)
        override fun stoppedReason(reason: String) = getString(R.string.web_stopped_reason, reason)
        override fun noStep(host: String) = if (host.isBlank()) getString(R.string.web_no_step)
            else getString(R.string.web_no_step_at, host)
        override fun failed(message: String) = getString(R.string.web_failed, message)
        override fun reviewStart(count: Int) = getString(R.string.web_review_start, count)
        override fun cancelled() = getString(R.string.web_stopped_by_user)
        override fun bankBlocked() = getString(R.string.web_bank_blocked)
        override fun sameSpot(host: String) = getString(R.string.web_same_spot, host)
        override fun finished() = getString(R.string.web_finished)
    }

    /** The running log only: the helpers' findings are worth keeping in the log without becoming the status line. */
    private fun log(line: String) {
        val old = logView.text?.toString().orEmpty()
        logView.text = (old + "\n" + line).trim().takeLast(4000)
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
