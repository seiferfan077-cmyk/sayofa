package com.sayofa.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Keeping the night going when the system interrupts it.
 *
 * Android will stop a long run: it kills the service, it restarts the phone, it holds the CPU back in Doze. The
 * queue is already on disk, so the job here is to notice that work is still waiting and pick it up again, from
 * three places: when the app is opened, when the phone finishes booting, and on a timer that the system agrees to
 * wake us for. What cannot be promised is said out loud: an inexact alarm may be late, and Android 15 refuses a
 * data-sync service started from boot, so the app-open path is the one that always works.
 */
object NightKick {

    fun staleRunning(items: List<NightItem>, now: Long, ceilingMs: Long): NightItem? =
        NightPlan.staleRunning(items, now, ceilingMs, GRACE_MS)

    fun shouldRun(items: List<NightItem>, key: String?, armed: Boolean, now: Long, ceilingMs: Long): Boolean =
        NightPlan.shouldRun(items, key, armed, now, ceilingMs, GRACE_MS)

    /** Called when the app opens: put back what died, and start the run again if the user had asked for one. */
    fun kick(ctx: Context) {
        val queue = NightQueue.of(ctx)
        val prefs = Prefs(ctx)
        val items = queue.all()
        if (items.isEmpty()) return
        val stale = staleRunning(items, System.currentTimeMillis(), NightService.ITEM_CEILING_MS)
        if (stale != null) queue.requeueInterrupted()
        if (!shouldRun(queue.all(), prefs.cloudBrowserKey, prefs.nightArmed, System.currentTimeMillis(), NightService.ITEM_CEILING_MS)) {
            return
        }
        NightService.start(ctx)
    }

    /** Keeps a timer alive while there is work, so a killed run comes back without the user opening the app. */
    fun schedule(ctx: Context, hasWork: Boolean) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            ctx, REQUEST,
            Intent(ctx, NightAlarm::class.java).setAction(NightAlarm.ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!hasWork) {
            runCatching { am.cancel(pending) }
            return
        }
        // Inexact on purpose: it needs no special permission and it is allowed through Doze.
        runCatching {
            am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + TICK_MS,
                pending,
            )
        }
    }

    /** How long a task may claim to be running before the claim is treated as a leftover. */
    const val GRACE_MS = 5 * 60_000L

    /** How often the timer tries again while there is work. */
    const val TICK_MS = 20 * 60_000L

    const val REQUEST = 7
}

/** The timer's other end: if work is waiting, start the run again. */
class NightAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_TICK) return
        runCatching { NightKick.kick(context) }
    }

    companion object {
        const val ACTION_TICK = "com.sayofa.assistant.NIGHT_TICK"
    }
}
