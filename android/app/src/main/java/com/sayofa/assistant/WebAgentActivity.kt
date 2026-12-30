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
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running = false
    private var pageLoading = false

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
            setPadding(dp(18f), 0, dp(18f), dp(8f))
        }
        root.addView(statusView)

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
            webChromeClient = WebChromeClient()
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

        setContentView(root)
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
        scope.launch { runTask(task, planner) }
    }

    private fun stopEverything(reason: String) {
        running = false
        runButton.text = getString(R.string.web_start)
        say(reason)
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

    private suspend fun runTask(task: String, planner: Planner) {
        val prefs = Prefs(this)
        val arabic = prefs.languageMode != "en"
        val system = WebPrompt.system(arabic)
        var note = ""
        var emptyTurns = 0
        var turn = 0
        try {
            while (running && turn < MAX_TURNS) {
                turn++
                awaitPage()
                val page = snapshot()
                if (page.elements.isEmpty() && page.text.isBlank() && turn == 1) {
                    say(getString(R.string.web_opening))
                    if (!navigate(firstUrl(task))) {
                        stopEverything(getString(R.string.web_no_page))
                        return
                    }
                    continue
                }
                say(getString(R.string.web_reading, page.title.ifEmpty { page.url }))
                val out = StringBuilder()
                withContext(Dispatchers.IO) {
                    planner.stream(Turn(task, system, WebPrompt.turn(task, page, note, turn), null, thinking = false)) { chunk ->
                        out.append(chunk)
                    }
                }
                var acted = false
                var finished = false
                for (line in out.toString().lines()) {
                    if (!running) break
                    val step = WebSteps.parse(line) ?: continue
                    acted = true
                    when (step) {
                        is WebStep.Done -> { say(step.message); finished = true }
                        is WebStep.Stop -> { say(getString(R.string.web_stopped_reason, step.reason)); finished = true }
                        is WebStep.Open -> { note = "open ${step.url}"; navigate(step.url) }
                        is WebStep.Tap -> { note = "tap #${step.id}"; eval(WebScripts.click(step.id)); awaitPage(400) }
                        is WebStep.TypeInto -> { note = "type #${step.id}"; eval(WebScripts.type(step.id, step.text)); awaitPage(300) }
                        is WebStep.ScrollBy -> { note = if (step.dy > 0) "scroll down" else "scroll up"; eval(WebScripts.scroll(step.dy)); awaitPage(300) }
                        WebStep.Enter -> { note = "enter"; eval(WebScripts.ENTER); awaitPage(500) }
                        WebStep.Back -> { note = "back"; goBack(); awaitPage(400) }
                        is WebStep.Wait -> { note = "wait ${step.ms}"; awaitPage(step.ms.toLong()) }
                    }
                    if (finished) break
                }
                if (finished) { stopEverything(statusView.text.toString()); return }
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

    /** Where to go first: the site named in the task, or a search for the task itself. */
    private fun firstUrl(task: String): String {
        val site = Regex("(https?://\\S+|[a-z0-9-]+\\.(com|net|org|io|eg|dev|app)\\S*)", RegexOption.IGNORE_CASE)
            .find(task)?.value
        return if (site != null) WebSteps.normalizeUrl(site)
        else "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(task, "UTF-8")
    }

    private fun navigate(url: String): Boolean {
        webView.loadUrl(url)
        pageLoading = true
        return true
    }

    private fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    private suspend fun eval(script: String) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                runCatching { webView.evaluateJavascript(script) { cont.resume(Unit) } }
                    .onFailure { cont.resume(Unit) }
            }
        }
    }

    private suspend fun snapshot(): WebPage {
        val raw = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                runCatching { webView.evaluateJavascript(WebScripts.SNAPSHOT) { cont.resume(it) } }
                    .onFailure { cont.resume(null) }
            }
        }
        return WebPage.fromJson(raw)
    }

    /** Waits for the page to settle, but never forever: a page that never finishes must not freeze the agent. */
    private suspend fun awaitPage(minMs: Long = 350) {
        kotlinx.coroutines.delay(minMs)
        var waited = 0L
        while (pageLoading && waited < 6000 && running) {
            kotlinx.coroutines.delay(150)
            waited += 150
        }
        kotlinx.coroutines.delay(150)
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { webView.stopLoading(); webView.destroy() }
        super.onDestroy()
    }

    companion object {
        const val MAX_TURNS = 14
        fun intent(ctx: Context) = android.content.Intent(ctx, WebAgentActivity::class.java)
    }
}
