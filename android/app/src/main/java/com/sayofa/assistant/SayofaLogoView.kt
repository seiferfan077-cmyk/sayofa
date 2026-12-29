package com.sayofa.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Movie
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.min

/**
 * Sayofa's own animated logo, drawn from the GIF that ships with the app (res/raw/sayofa_chat_logo.gif).
 * It takes the exact slot the engine's own emblem used to occupy, so no layout moves.
 */
class SayofaLogoView(context: Context) : View(context) {
    private val movie: Movie? = runCatching {
        context.resources.openRawResource(R.raw.sayofa_chat_logo).use { Movie.decodeStream(it) }
    }.getOrNull()

    /** Kept so callers that set the engine's live/alert state still compile; the logo dims when idle. */
    var live: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var alert: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }

    private val startedAt = SystemClock.uptimeMillis()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val m = movie ?: return
        val duration = m.duration().coerceAtLeast(1)
        val elapsed = (SystemClock.uptimeMillis() - startedAt).coerceAtLeast(0L)
        m.setTime((elapsed % duration).toInt())
        val scale = min(width.toFloat() / m.width(), height.toFloat() / m.height())
        if (!scale.isFinite() || scale <= 0f) return
        val drawnWidth = m.width() * scale
        val drawnHeight = m.height() * scale
        paint.alpha = if (live || alert) 255 else 220
        canvas.save()
        canvas.translate((width - drawnWidth) / 2f, (height - drawnHeight) / 2f)
        canvas.scale(scale, scale)
        m.draw(canvas, 0f, 0f, paint)
        canvas.restore()
        postInvalidateDelayed(66L)
    }
}
