package com.sayofa.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Builds the same planner the app uses, wherever the work is started from: a screen, or a night run. */
object PlannerFactory {

    /** Whether a key exists at all, without building a client just to look at it. */
    fun available(prefs: Prefs): Boolean = when (prefs.provider) {
        "openrouter" -> !prefs.openrouterKey.isNullOrBlank()
        "deepseek" -> !prefs.deepseekKey.isNullOrBlank()
        "chatgpt" -> prefs.chatGptSignedIn
        "claude" -> prefs.bridgeUrl.isNotBlank()
        else -> !prefs.geminiKey.isNullOrBlank() || !prefs.deepseekKey.isNullOrBlank()
    }

    fun of(prefs: Prefs): Planner? = when (prefs.provider) {
        "openrouter" -> prefs.openrouterKey?.let { OpenRouterPlanner(it, prefs.openrouterModel) }
        "deepseek" -> prefs.deepseekKey?.let { DeepSeekPlanner(it, prefs.deepseekModel) }
        "chatgpt" -> if (prefs.chatGptSignedIn) ChatGptPlanner(ChatGptAuth(prefs), prefs.chatGptModel, prefs.chatGptEffectiveEffort(prefs.chatGptModel)) else null
        "claude" -> prefs.bridgeUrl.takeIf { it.isNotBlank() }?.let { BridgePlanner(it, prefs.claudeModel, prefs.claudeEffort) }
        else -> prefs.geminiKey?.let { GeminiFlashPlanner(it, prefs.geminiFlashModel) }
            ?: prefs.deepseekKey?.let { DeepSeekPlanner(it, prefs.deepseekModel) }
    }
}

/** The loop's words from the app's strings, with no screen behind them. */
private class ServiceWords(private val ctx: Context) : WebWords {
    private val res = Strings.of(ctx, Prefs(ctx))
    override fun opening() = res.getString(R.string.web_opening)
    override fun reading(title: String) = res.getString(R.string.web_reading, title)
    override fun siteMemory(host: String) = res.getString(R.string.web_site_memory, host)
    override fun noPage() = res.getString(R.string.web_no_page)
    override fun cloudTime() = res.getString(R.string.web_cloud_time)
    override fun cloudFailed() = res.getString(R.string.web_cloud_failed)
    override fun maxTurns() = res.getString(R.string.web_max_turns)
    override fun stoppedReason(reason: String) = res.getString(R.string.web_stopped_reason, reason)
    override fun noStep() = res.getString(R.string.web_no_step)
    override fun failed(message: String) = res.getString(R.string.web_failed, message)
    override fun reviewStart(count: Int) = res.getString(R.string.web_review_start, count)
    override fun cancelled() = res.getString(R.string.web_stopped_by_user)
}

/**
 * The night run: the queue the user filled before sleeping, worked through one task at a time on a cloud browser,
 * with a notification that says what it is doing and a report when it is over.
 *
 * Two things it will not do. It will not pretend: without the cloud browser key there is no browser running while
 * the phone is asleep, so it says that and stops instead of burning the night. And it will not leave a session
 * billing: every task closes its own browser, and a task that dies is closed before the next one starts.
 */
class NightService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var working = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notification(getString(R.string.night_starting), ""))
        if (intent?.action == ACTION_STOP) {
            // Stopping is the user's call: the task that was running is written down as stopped, and the night is
            // no longer armed, so it does not quietly start again later.
            val closed = NightQueue.of(this).stopRunning(getString(R.string.night_stopped_by_user))
            Prefs(this).nightArmed = false
            NightKick.schedule(this, hasWork = false)
            if (closed) notify(getString(R.string.night_stopped), getString(R.string.night_stopped_by_user))
            stopSelf()
            return START_NOT_STICKY
        }
        if (!working) {
            working = true
            Prefs(this).nightArmed = true
            scope.launch { work() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun work() {
        val queue = NightQueue.of(this)
        val prefs = Prefs(this)
        val arabic = prefs.languageMode != "en"
        val startedAt = System.currentTimeMillis()
        // Whatever was running when the app died is put back in the queue once, then failed with the truth.
        queue.requeueInterrupted()
        val key = prefs.cloudBrowserKey?.trim().orEmpty()
        if (key.isEmpty()) {
            notify(getString(R.string.night_need_key), "")
            stopSelf()
            return
        }
        val planner = PlannerFactory.of(prefs)
        if (planner == null) {
            notify(getString(R.string.night_need_provider), "")
            stopSelf()
            return
        }
        val power = getSystemService(PowerManager::class.java)
        val lock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sayofa:night")?.apply { setReferenceCounted(false) }
        val store = TaskStore.of(this)
        val sites = SiteMemory.of(this)
        try {
            while (true) {
                val item = queue.startNext() ?: break
                NightKick.schedule(this, hasWork = true)
                lock?.acquire(ITEM_CEILING_MS)
                notify(getString(R.string.night_running, item.goal.take(60)), queue.report(arabic, startedAt, lines = 1))
                val recordId = runCatching { store.begin(item.goal, "web-cloud").id }.getOrNull()
                val session = CloudBrowserSession(CloudBrowserProvider.of(prefs.cloudBrowserProvider), key)
                var state = NightItem.FAILED
                var line = getString(R.string.night_no_browser)
                try {
                    if (session.connect()) {
                        val earlier = NightPlan.carryOver(queue.all(), arabic)
                        val runner = WebRunner(
                            planner = planner,
                            system = WebPrompt.system(arabic) + "\n\n" + MemoryBrief.forPrompt() +
                                if (earlier.isEmpty()) "" else "\n\n" + earlier,
                            arabic = arabic,
                            words = ServiceWords(this),
                            say = {},
                            onStep = { step -> recordId?.let { id -> runCatching { store.step(id, step) } } },
                            siteMemoryFor = { url -> runCatching { sites.forPrompt(url) }.getOrDefault("") },
                            rememberSite = { url, note -> runCatching { sites.remember(url, note) } },
                            startedAt = System.currentTimeMillis(),
                            // A night task may need more steps than one done while the user watches, and it is
                            // still bounded by the item ceiling below.
                            maxTurns = NIGHT_TURNS,
                        )
                        val out = runner.run(item.goal, session, WebStart.firstUrl(item.goal))
                        state = if (out.done) NightItem.DONE else NightItem.STOPPED
                        line = out.line
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state = NightItem.FAILED
                    line = e.message ?: e.javaClass.simpleName
                } finally {
                    if (state == NightItem.FAILED && line == getString(R.string.night_no_browser)) {
                        // Say which refusal it was: a rejected key is something the user can fix tonight.
                        line = CloudBrowserApi.failureText(session.lastError, arabic)
                    }
                    runCatching { session.close() }
                    if (lock?.isHeld == true) lock.release()
                }
                queue.finish(item.id, state, line)
                if (state == NightItem.FAILED && NightPlan.rejectedKey(session.lastError)) {
                    // The key itself is the problem: failing every remaining task one by one would just repeat it.
                    queue.pending().forEach { rest ->
                        queue.finish(rest.id, NightItem.FAILED, getString(R.string.night_key_rejected_rest))
                    }
                    notify(getString(R.string.night_report_title), line, ongoing = false)
                    break
                }
                recordId?.let { id ->
                    runCatching {
                        store.finish(
                            id,
                            when (state) {
                                NightItem.DONE -> TaskRecord.DONE
                                NightItem.FAILED -> TaskRecord.FAILED
                                else -> TaskRecord.STOPPED
                            },
                            line,
                        )
                    }
                }
            }
            val report = queue.report(arabic, since = startedAt)
            if (report.isNotEmpty()) {
                // The run is over: the ongoing notification goes, and what is left is a normal report to read.
                stopForeground(STOP_FOREGROUND_REMOVE)
                notify(getString(R.string.night_report_title), report, ongoing = false)
            }
            // Nothing left to run: the timer goes away and the night is no longer armed.
            if (queue.pending().isEmpty()) {
                Prefs(this).nightArmed = false
                NightKick.schedule(this, hasWork = false)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            notify(getString(R.string.night_stopped), e.message ?: e.javaClass.simpleName)
        } finally {
            if (lock?.isHeld == true) lock.release()
            working = false
            stopSelf()
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel_night), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
    }

    private fun notification(title: String, text: String, ongoing: Boolean = true): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, NightService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text.ifEmpty { title }))
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.night_stop), stop).build())
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .build()
    }

    private fun notify(title: String, text: String, ongoing: Boolean = true) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, notification(title, text, ongoing))
        }
    }

    companion object {
        const val CHANNEL = "sayofa_night"
        const val NOTIF_ID = 42
        const val ACTION_STOP = "com.sayofa.assistant.NIGHT_STOP"
        /** A night task gets more steps than a watched one: nobody is waiting, and the ceiling still holds. */
        const val NIGHT_TURNS = 24

        /** One night task may not run past this: a session that hangs must not hold the phone awake all night. */
        const val ITEM_CEILING_MS = 12 * 60_000L

        /** Starts the run. Nothing happens without the cloud browser key: [work] says so and stops. */
        fun start(ctx: Context) {
            val intent = Intent(ctx, NightService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
            }
        }

        fun stop(ctx: Context) {
            // The stop travels as an intent so the service can close the running task honestly before it goes.
            val intent = Intent(ctx, NightService::class.java).setAction(ACTION_STOP)
            val sent = runCatching { ctx.startService(intent) }.isSuccess
            if (!sent) runCatching { ctx.stopService(Intent(ctx, NightService::class.java)) }
        }
    }
}

/**
 * After a restart the queue is still on the phone. If there is work waiting and a key to run it, the night
 * continues without the user having to remember anything.
 */
class NightBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val queue = NightQueue.of(context)
        if (queue.pending().isEmpty()) return
        if (Prefs(context).cloudBrowserKey.isNullOrBlank()) return
        // Android 15 refuses a data-sync service started from boot, so this is an attempt, not a promise: the
        // queue stays on the phone and the app-open path picks it up either way.
        runCatching { NightKick.kick(context) }
    }
}
