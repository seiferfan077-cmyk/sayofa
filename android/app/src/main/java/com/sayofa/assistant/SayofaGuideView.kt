package com.sayofa.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/**
 * The drawing that replaces the old app's setup screenshots: Sayofa's own animated mark next to a drawn
 * accessibility switch, with an arrow that keeps pointing at it. It is a drawing, not a picture of another app,
 * so nothing of the previous product shows on the setup screen.
 */
class SayofaGuideView(context: Context) : View(context) {
    private val movie: Movie? = runCatching {
        context.resources.openRawResource(R.raw.sayofa_chat_logo).use { Movie.decodeStream(it) }
    }.getOrNull()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(13f)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val startedAt = SystemClock.uptimeMillis()
    private val switchRect = RectF()
    private val arrow = Path()

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // card
        fill.color = Color.WHITE
        canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(14f), dp(14f), fill)
        stroke.color = 0xFFE5E0DC.toInt()
        stroke.strokeWidth = dp(1f)
        canvas.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), dp(14f), dp(14f), stroke)

        // Sayofa's animated mark on the left
        val logoSize = min(h * 0.52f, w * 0.34f)
        val logoLeft = dp(14f)
        val logoTop = (h - logoSize) / 2f
        val m = movie
        if (m != null) {
            val duration = m.duration().coerceAtLeast(1)
            m.setTime(((SystemClock.uptimeMillis() - startedAt) % duration).toInt())
            val scale = min(logoSize / m.width(), logoSize / m.height())
            canvas.save()
            canvas.translate(logoLeft, logoTop)
            canvas.scale(scale, scale)
            m.draw(canvas, 0f, 0f, paint)
            canvas.restore()
        } else {
            fill.color = 0xFF715E52.toInt()
            canvas.drawCircle(logoLeft + logoSize / 2f, logoTop + logoSize / 2f, logoSize / 2f, fill)
        }

        // the switch the user has to turn on
        val swW = min(w * 0.26f, dp(96f))
        val swH = swW * 0.46f
        val swLeft = w - swW - dp(22f)
        val swTop = h / 2f - swH / 2f
        switchRect.set(swLeft, swTop, swLeft + swW, swTop + swH)
        fill.color = 0xFF715E52.toInt()
        canvas.drawRoundRect(switchRect, swH / 2f, swH / 2f, fill)
        fill.color = Color.WHITE
        canvas.drawCircle(switchRect.right - swH / 2f, switchRect.centerY(), swH * 0.36f, fill)

        // the arrow that points at it, bobbing gently
        val bob = (sin(SystemClock.uptimeMillis() / 420.0) * dp(4f)).toFloat()
        val tipX = swLeft - dp(10f)
        val tipY = swTop + swH / 2f + bob
        arrow.reset()
        arrow.moveTo(tipX, tipY)
        arrow.lineTo(tipX - dp(16f), tipY - dp(9f))
        arrow.lineTo(tipX - dp(16f), tipY + dp(9f))
        arrow.close()
        fill.color = 0xFF715E52.toInt()
        canvas.drawPath(arrow, fill)

        // the name, so the drawing says whose switch this is
        label.color = 0xFF272421.toInt()
        val guideLang = if (resources.configuration.locales[0].language == "ar") "ar" else "en"
        canvas.drawText(ChannelData.text(guideLang, "guide_title") ?: "تحكم سيوفة", logoLeft + logoSize + dp(10f), h / 2f + dp(5f), label)

        postInvalidateDelayed(66L)
    }
}
