package com.sayofa.assistant

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shown when the app crashes: the report stays on the device and the user can close it, copy it, or open the log.
 * Nothing here needs the accessibility service or a session, so it still works when everything else is broken.
 */
class CrashActivity : Activity() {
    companion object {
        const val EXTRA_FILE = "file"
        /** Open straight on the running log, for a user who asked to send it. */
        const val EXTRA_LOG_ONLY = "log_only"
    }

    private var showingLog = false
    private var openedFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightEdgeToEdge(this)
        openedFile = (intent?.getStringExtra(EXTRA_FILE))?.let { File(it) }?.takeIf { it.isFile }
        if (intent?.getBooleanExtra(EXTRA_LOG_ONLY, false) == true) showingLog = true
        render()
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun render() {
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(20f), dp(36f), dp(20f), dp(24f))
            setBackgroundColor(0xFFFBFAF8.toInt())
        }

        val title = TextView(this).apply {
            text = getString(if (showingLog) R.string.crash_log_title else R.string.crash_title)
            textSize = 22f
            setTextColor(0xFF272421.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(title)

        val lead = TextView(this).apply {
            text = getString(if (showingLog) R.string.crash_log_lead else R.string.crash_lead)
            textSize = 14f
            setTextColor(0xFF77716B.toInt())
            setPadding(0, dp(6f), 0, dp(14f))
        }
        root.addView(lead)

        val body = TextView(this).apply {
            text = when {
                showingLog -> ""
                openedFile != null -> CrashStore.read(openedFile)
                else -> getString(R.string.crash_log_empty)
            }
            textSize = 12f
            setTextColor(0xFF272421.toInt())
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14f), 0, 0)
        }
        if (showingLog) {
            row.addView(button(getString(R.string.diag_share)) { shareDiagnostics() })
            row.addView(button(getString(R.string.crash_back)) { showingLog = false; openedFile = null; render() })
            row.addView(button(getString(R.string.crash_restart)) { restart() })
        } else {
            row.addView(button(getString(R.string.crash_log)) { showingLog = true; render() })
            row.addView(button(getString(R.string.crash_copy)) {
                val text = if (openedFile != null) CrashStore.read(openedFile) else CrashStore.read(CrashStore.latest(this))
                val clip = getSystemService(ClipboardManager::class.java)
                clip?.setPrimaryClip(ClipData.newPlainText("crash", text))
                Toast.makeText(this, getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
            })
            row.addView(button(getString(R.string.crash_restart)) { restart() })
            row.addView(button(getString(R.string.crash_close)) { close() })
        }
        root.addView(row)

        setContentView(root)
        if (showingLog) renderLogInto(scroll)
    }

    /** The log is a plain list of the saved reports; tapping one shows it. */
    private fun renderLogInto(scroll: ScrollView) {
        val files = CrashStore.list(this)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (files.isEmpty()) {
            container.addView(TextView(this).apply {
                text = getString(R.string.crash_log_empty)
                textSize = 14f
                setTextColor(0xFF77716B.toInt())
            })
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val running = CrashStore.logFile(this)
        if (running.isFile && running.length() > 0) {
            container.addView(TextView(this).apply {
                text = getString(R.string.diag_running_log) + "  ·  " + (running.length() / 1024).coerceAtLeast(1) + " KB"
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(12f), 0, dp(12f))
                setTextColor(0xFF272421.toInt())
                setOnClickListener { openedFile = running; showingLog = false; render() }
            })
        }
        files.forEach { f ->
            container.addView(TextView(this).apply {
                text = fmt.format(Date(f.lastModified())) + "  ·  " + (f.length() / 1024).coerceAtLeast(1) + " KB"
                textSize = 15f
                setPadding(0, dp(12f), 0, dp(12f))
                setTextColor(0xFF715E52.toInt())
                setOnClickListener { openedFile = f; showingLog = false; render() }
            })
        }
        scroll.removeAllViews()
        scroll.addView(container)
    }

    /** Hands the version and the newest log lines to whatever app the user picks, so a problem can be read. */
    private fun shareDiagnostics() {
        val report = CrashStore.diagnosticReport(this)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.diag_share_subject))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        val chosen = runCatching { Intent.createChooser(send, getString(R.string.diag_share)) }.getOrNull()
        if (chosen == null || runCatching { startActivity(chosen) }.isFailure) {
            // No app to share with: the text still reaches the clipboard instead of vanishing.
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("sayofa log", report))
            Toast.makeText(this, getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
        }
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(0xFF272421.toInt())
        setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        background = GradientDrawable().apply {
            cornerRadius = dp(14f).toFloat()
            setColor(0xFFFFFFFF.toInt())
            setStroke(dp(1f), 0xFFE5E0DC.toInt())
        }
        setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = dp(8f)
        layoutParams = lp
    }

    private fun restart() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun close() {
        finishAffinity()
        Process.killProcess(Process.myPid())
    }

    override fun onBackPressed() {
        if (showingLog) { showingLog = false; openedFile = null; render() } else close()
    }
}
