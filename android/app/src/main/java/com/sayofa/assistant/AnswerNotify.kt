package com.sayofa.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * The answer to a web task, where the user can still find it.
 *
 * A task can take minutes, and the user will not always be looking at the screen when it ends. Saying the answer
 * into a log line that scrolls away is the same as losing it, so the one line the agent finished with also goes to
 * the shade, and tapping it opens the app.
 */
object AnswerNotify {
    const val CHANNEL = "sayofa_answers"
    const val ID = 43

    fun show(ctx: Context, goal: String, answer: String) {
        val text = answer.trim()
        if (text.isEmpty()) return
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_answers), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(true)
                },
            )
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL)
            else @Suppress("DEPRECATION") Notification.Builder(ctx)
            val note = builder
                .setContentTitle(goal.replace('\n', ' ').trim().take(60))
                .setContentText(text.take(120))
                .setStyle(Notification.BigTextStyle().bigText(text.take(600)))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(ID, note)
        }
    }
}
