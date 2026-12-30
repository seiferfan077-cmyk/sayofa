package com.sayofa.assistant

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Draws an assistant reply the way the old Sayofa chat did: paragraphs carrying one red run for the
 * line that matters and a green marker behind the point, one bigger line, one heading, message cards
 * and code cards. Colors are the old app's: red C0271C on light and EC8877 on dark, marker A8D08D.
 */
class RichReplyView(context: Context, private val dark: Boolean = false) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private val red = if (dark) 0xFFEC8877.toInt() else 0xFFC0271C.toInt()
    private val markerWash = if (dark) 0x593F6B3A else 0x66A8D08D
    private val markerInk = if (dark) 0xFFCFE3C6.toInt() else 0xFF2C4527.toInt()
    private val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
    private val cardFill = if (dark) 0xFF1A1A1C.toInt() else 0xFFF0F0F0.toInt()
    private val cardLine = if (dark) 0xFF303034.toInt() else 0xFFE6E6E6.toInt()
    private val codeFill = if (dark) 0xFF0E0C0B.toInt() else 0xFF1A1714.toInt()
    private val codeLine = 0xFF2A2420.toInt()
    private val codeInk = 0xFFEAE4DC.toInt()
    private val codeLang = 0xFF9A9188.toInt()

    init {
        orientation = VERTICAL
    }

    /** Replaces whatever was drawn with the blocks of [text]. */
    fun render(text: String) {
        removeAllViews()
        val blocks = SayofaRichText.enforceLimits(SayofaRichText.parse(text))
        for (block in blocks) addView(viewFor(block))
    }

    private fun viewFor(block: RichBlock): TextView = when (block) {
        is RichBlock.Paragraph -> text(annotated(block.spans), 16f, ink).apply {
            setLineSpacing(dp(7f).toFloat(), 1f)
        }
        is RichBlock.Heading -> text(block.text, 20.5f, ink).apply {
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, dp(4f), 0, dp(3f))
        }
        is RichBlock.Lead -> text(block.text, 23f, ink).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setLineSpacing(dp(8f).toFloat(), 1f)
            setPadding(0, dp(6f), 0, dp(6f))
        }
        is RichBlock.FencedBlock -> card(block.text, 15.5f, ink, cardFill, cardLine, Typeface.DEFAULT)
        is RichBlock.CodeBlock -> codeCard(block)
        is RichBlock.ItemCards -> text(
            block.items.joinToString("\n") { "•  " + it },
            15.5f,
            ink,
        ).apply {
            setLineSpacing(dp(7f).toFloat(), 1f)
            background = GradientDrawable().apply {
                setColor(cardFill)
                cornerRadius = dp(12f).toFloat()
                setStroke(dp(1f), cardLine)
            }
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
    }

    private fun text(value: CharSequence, sizeSp: Float, color: Int) = TextView(context).apply {
        text = value
        // The reply's own direction, so an answer that mixes Arabic and app names keeps its punctuation right.
        textDirection = if (Words.hasArabic(value.toString())) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        textSize = sizeSp
        setTextColor(color)
        setTextIsSelectable(true)
        setLineSpacing(dp(6f).toFloat(), 1f)
    }

    private fun card(body: String, sizeSp: Float, color: Int, fill: Int, line: Int, face: Typeface) =
        TextView(context).apply {
            text = body
            textDirection = if (Words.hasArabic(body)) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            textSize = sizeSp
            setTextColor(color)
            typeface = face
            setTextIsSelectable(true)
            setLineSpacing(dp(6f).toFloat(), 1f)
            background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(14f).toFloat()
                setStroke(dp(1f), line)
            }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }

    private fun codeCard(block: RichBlock.CodeBlock): TextView = TextView(context).apply {
        text = buildString {
            if (!block.language.isNullOrBlank()) append(block.language).append("\n")
            append(block.code)
        }
        textSize = 13.5f
        setTextColor(codeInk)
        // Code is always left-to-right, whatever the reply language.
        textDirection = View.TEXT_DIRECTION_LTR
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
        setLineSpacing(dp(5f).toFloat(), 1f)
        background = GradientDrawable().apply {
            setColor(codeFill)
            cornerRadius = dp(12f).toFloat()
            setStroke(dp(1f), codeLine)
        }
        setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
    }

    private fun RichSpan.body(): String = when (this) {
        is RichSpan.Plain -> text
        is RichSpan.Emphasis -> text
        is RichSpan.Highlight -> text
    }

    /** Turns the runs into one span: emphasis red and bold, highlight on a green wash. */
    private fun annotated(spans: List<RichSpan>): CharSequence {
        val text = SpannableString(spans.joinToString("") { it.body() })
        var at = 0
        for (span in spans) {
            val start = at
            val end = at + span.body().length
            at = end
            when (span) {
                is RichSpan.Emphasis -> {
                    text.setSpan(ForegroundColorSpan(red), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is RichSpan.Highlight -> {
                    text.setSpan(BackgroundColorSpan(markerWash), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text.setSpan(ForegroundColorSpan(markerInk), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is RichSpan.Plain -> Unit
            }
        }
        return text
    }
}
