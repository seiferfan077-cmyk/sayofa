package com.sayofa.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * The ongoing notification in the status bar. It says what the session is doing right now and stays until
 * the session ends, the way Gemini and Manus keep theirs: low importance, silent, and with the two actions
 * that matter (stop, keep listening).
 */
object SessionNotify {
    const val ID = 1
    const val CHANNEL = VoiceService.CHANNEL
    const val ACTION_END = "com.sayofa.assistant.END"
    const val ACTION_CONTINUE = "com.sayofa.assistant.CONTINUE"

    /** The channel: low importance, no sound, no badge, no head-up. It is a status line, not an alert. */
    fun channel(ctx: Context): NotificationManager? {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return null
        val res = Strings.of(ctx, Prefs(ctx))
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, res.getString(R.string.notif_channel_session), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        return nm
    }

    /** The state as one short line the user can read from the notch without opening anything. */
    private fun stateLine(ctx: Context, state: AgentState?): String {
        val res = Strings.of(ctx, Prefs(ctx))
        val id = when (state) {
            AgentState.WAKE -> R.string.notif_state_wake
            AgentState.LISTENING, AgentState.HEARING, AgentState.FOLLOW_UP -> R.string.notif_state_listening
            AgentState.THINKING, AgentState.FINISHING -> R.string.notif_state_thinking
            AgentState.ACTING -> R.string.notif_state_acting
            AgentState.WAITING -> R.string.notif_state_waiting
            AgentState.RECORDING -> R.string.notif_state_recording
            else -> R.string.notif_state_idle
        }
        return res.getString(id)
    }

    fun build(ctx: Context, state: AgentState?, detail: String? = null): Notification {
        val res = Strings.of(ctx, Prefs(ctx))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val end = PendingIntent.getService(
            ctx, 1, Intent(ctx, VoiceService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE,
        )
        val cont = PendingIntent.getService(
            ctx, 2, Intent(ctx, VoiceService::class.java).setAction(ACTION_CONTINUE), PendingIntent.FLAG_IMMUTABLE,
        )
        val line = detail?.takeIf { it.isNotBlank() } ?: stateLine(ctx, state)
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.sayofa_mark_monochrome)
            .setContentTitle(res.getString(R.string.app_name))
            .setContentText(line)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, res.getString(R.string.notif_action_end), end).build())
            .addAction(Notification.Action.Builder(null, res.getString(R.string.notif_action_continue), cont).build())
            .build()
    }

    /** Rebuilds the notification for a new state. Silent: it replaces the same notification id. */
    fun post(ctx: Context, state: AgentState?, detail: String? = null) {
        val nm = channel(ctx) ?: return
        runCatching { nm.notify(ID, build(ctx, state, detail)) }
    }

    /**
     * Posted when the accessibility service disappears without the user asking. It is the only way he learns
     * about a drop the settings screen still shows as on.
     */
    fun serviceDropped(ctx: Context) {
        val res = Strings.of(ctx, Prefs(ctx))
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val channel = "service_state"
        nm.createNotificationChannel(
            NotificationChannel(channel, res.getString(R.string.notif_channel_session), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(true)
            },
        )
        val open = PendingIntent.getActivity(
            ctx, 3,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.sayofa_mark_monochrome)
            .setContentTitle(res.getString(R.string.notif_service_dropped_title))
            .setContentText(res.getString(R.string.notif_service_dropped_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(2, notification) }
    }

    fun cancel(ctx: Context) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }
}
