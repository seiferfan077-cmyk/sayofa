package com.sayofa.assistant

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The chat. A task typed here is handed to the agent and runs in the background: leaving the screen or
 * the app does not stop it, and the thread stays on the phone.
 *
 * The look follows the old Sayofa chat: a soft raised bubble on the right for the user, plain rich text
 * on the left for the agent, with one red run for the line that matters and a green marker behind the
 * point, and the same spacing the old screen used.
 */
class ChatActivity : Activity() {

    private lateinit var column: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private var rendered = -1
    private var visible = false
    /** The "working on it" line, shown between a request and its answer. */
    private var pendingView: View? = null

    private companion object {
        /** How many of the newest lines are drawn when the chat opens. */
        const val RENDER_TAIL = 80

        /** A request older than this is not "in progress" any more; the working line would be a lie. */
        const val PENDING_SHOWN_MS = 10 * 60_000L
    }

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private var dark = false
    private var bg = 0
    private var surface = 0
    private var bubble = 0
    private var ink = 0
    private var muted = 0
    private var line = 0

    /** The chat follows the app's interface language, the same way the home screen does. */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(Strings.localizedContext(newBase, Prefs(newBase).appLanguage))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (dark) {
            bg = 0xFF0F0F10.toInt(); surface = 0xFF1A1A1C.toInt(); bubble = 0xFF2A2A2D.toInt()
            ink = 0xFFF2F2F2.toInt(); muted = 0xFFA6A6AB.toInt(); line = 0xFF303034.toInt()
        } else {
            bg = 0xFFF9F9F9.toInt(); surface = 0xFFFEFEFE.toInt(); bubble = 0xFFF0F0F0.toInt()
            ink = 0xFF111111.toInt(); muted = 0xFF5A5A5A.toInt(); line = 0xFFE6E6E6.toInt()
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        ChatLog.load(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        root.addView(header(), LinearLayout.LayoutParams(-1, -2))
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(inputBar(), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        renderAll()
        ChatLog.setListener { entry ->
            runOnUiThread {
                if (!entry.user) hidePending()
                if (!visible) return@runOnUiThread
                addEntry(entry)
                rendered = ChatLog.snapshot().size
                scrollDown()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (ChatLog.snapshot().size != rendered) renderAll()
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    override fun onDestroy() {
        ChatLog.setListener(null)
        super.onDestroy()
    }

    // ---- sending ---------------------------------------------------------------------------

    private fun send() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        input.setText("")
        ChatLog.append(this, user = true, text = text)
        showPending()
        val svc = AgentService.instance
        if (svc == null) {
            ChatLog.append(this, false, getString(R.string.chat_need_service), ChatEntry.KIND_NOTE)
            return
        }
        if (svc.sessionOn) {
            svc.agent.handle(text)
            return
        }
        // No session yet: queue the task, start the session, and hand it over as soon as it is up.
        // If the session needs the screen-sharing permission, MainActivity opens and delivers it.
        MainActivity.pendingRequest = text
        MainActivity.pendingAt = System.currentTimeMillis()
        svc.startSession(listenNow = false)
        if (svc.sessionOn) MainActivity.takePending()?.let { svc.agent.handle(it) }
    }

    // ---- drawing ---------------------------------------------------------------------------

    private fun renderAll() {
        hidePending()
        column.removeAllViews()
        val entries = ChatLog.snapshot()
        if (entries.isEmpty()) {
            column.addView(note(getString(R.string.chat_welcome)))
            rendered = 0
            return
        }
        // A long thread opens on its tail: 400 rich replies would make the screen take a second to draw.
        for (entry in entries.takeLast(RENDER_TAIL)) addEntry(entry)
        rendered = entries.size
        val last = entries.last()
        if (last.user && System.currentTimeMillis() - last.at < PENDING_SHOWN_MS) showPending()
        scrollDown()
    }

    /** A quiet line while the agent works, so a typed task is never met with silence. */
    private fun showPending() {
        if (pendingView != null) return
        val view = TextView(this).apply {
            text = getString(R.string.chat_working)
            textDirection = if (Words.hasArabic(getString(R.string.chat_working))) View.TEXT_DIRECTION_RTL
            else View.TEXT_DIRECTION_LTR
            setTextColor(muted)
            textSize = 13f
            setPadding(dp(2f), dp(4f), dp(2f), dp(4f))
        }
        pendingView = view
        column.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        scrollDown()
    }

    private fun hidePending() {
        pendingView?.let { column.removeView(it) }
        pendingView = null
    }

    private fun addEntry(entry: ChatEntry) {
        val view = when {
            entry.user -> userBubble(entry.text)
            entry.kind == ChatEntry.KIND_ANSWER -> RichReplyView(this, dark).apply { render(entry.text) }
            else -> note(entry.text)
        }
        column.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) })
    }

    private fun userBubble(text: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val widest = (resources.displayMetrics.widthPixels * 0.86f).toInt()
        val view = TextView(this).apply {
            this.text = text
            // Base direction from the message itself: an English line inside an Arabic app would otherwise
            // lay out right-to-left and put its punctuation on the wrong side.
            textDirection = if (Words.hasArabic(text)) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            setTextColor(ink)
            textSize = 15.5f
            setLineSpacing(dp(6f).toFloat(), 1f)
            maxWidth = widest
            setTextIsSelectable(true)
            background = GradientDrawable().apply {
                setColor(bubble)
                cornerRadius = dp(20f).toFloat()
            }
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        row.addView(view, LinearLayout.LayoutParams(-2, -2))
        return row
    }

    private fun note(text: String): View = TextView(this).apply {
        this.text = text
        textDirection = if (Words.hasArabic(text)) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        setTextColor(muted)
        textSize = 13f
        setLineSpacing(dp(5f).toFloat(), 1f)
        setPadding(dp(2f), dp(4f), dp(2f), dp(4f))
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun header(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(surface)
            setPadding(dp(18f), dp(14f), dp(18f), dp(12f))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = getString(R.string.chat_title)
            setTextColor(ink)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
        })
        titles.addView(TextView(this).apply {
            text = getString(R.string.chat_subtitle)
            setTextColor(muted)
            textSize = 12f
        })
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = getString(R.string.chat_close)
            setTextColor(muted)
            textSize = 14f
            setPadding(dp(10f), dp(8f), dp(2f), dp(8f))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-2, -2))
        val divider = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
        }
        divider.addView(row, LinearLayout.LayoutParams(-1, -2))
        divider.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1f)))
        return divider
    }

    private fun inputBar(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(surface)
            setPadding(dp(12f), dp(10f), dp(12f), dp(12f))
        }
        input = EditText(this).apply {
            hint = getString(R.string.chat_hint)
            setHintTextColor(muted)
            setTextColor(ink)
            textSize = 15.5f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 5
            background = GradientDrawable().apply {
                setColor(bubble)
                cornerRadius = dp(22f).toFloat()
            }
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        wrap.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        val send = ImageButton(this).apply {
            setImageResource(R.drawable.ic_send)
            setColorFilter(bg)
            contentDescription = getString(R.string.chat_send)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ink)
            }
            setPadding(dp(13f), dp(13f), dp(13f), dp(13f))
            setOnClickListener { send() }
        }
        wrap.addView(send, LinearLayout.LayoutParams(dp(46f), dp(46f)))
        send.isEnabled = false
        send.alpha = 0.4f
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val ready = !s.isNullOrBlank()
                send.isEnabled = ready
                send.alpha = if (ready) 1f else 0.4f
            }
        })
        return wrap
    }
}
