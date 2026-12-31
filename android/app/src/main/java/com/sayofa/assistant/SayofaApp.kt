package com.sayofa.assistant

import android.app.Application
import android.content.Intent
import android.os.Process

/**
 * Installs the crash handler before anything else starts.
 * A crash is written to the device log first, then the user sees a closable screen instead of the app vanishing.
 */
class SayofaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The phone's own memory: loaded once here so a prompt can carry it without a Context.
        Facts.load(this)
        ChatLog.load(this)
        ThinkStore.load(this)
        Usage.load(this)
        // Find what broke by itself, repair what is safe to repair, and say so in the chat.
        Thread {
            runCatching {
                val prefs = Prefs(this)
                // A new key is a new account's quota: the token counters start over with it.
                Usage.syncKeys(prefs)
                // A task that was running when the app died is not silently gone: the user hears about it.
                val store = TaskStore.of(this)
                store.unfinished()?.let { lost ->
                    ChatLog.append(
                        this, user = false,
                        text = getString(R.string.task_unfinished_fmt, lost.goal.take(80)),
                        kind = ChatEntry.KIND_NOTE,
                    )
                }
                // Nothing may claim to be running once the process that ran it is gone.
                store.closeStale(getString(R.string.task_stale_reason))
                val note = SelfCheck.run(this, prefs, prefs.hasActiveCredentials)
                if (!note.isNullOrBlank()) {
                    ChatLog.append(this, user = false, text = note, kind = ChatEntry.KIND_NOTE)
                }
            }
        }.start()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val file = runCatching { CrashStore.save(this, thread, error) }.getOrNull()
            val shown = runCatching {
                startActivity(
                    Intent(this, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                        .putExtra(CrashActivity.EXTRA_FILE, file?.absolutePath)
                )
                true
            }.getOrDefault(false)
            if (shown) {
                // Give the activity time to draw before the process goes away.
                runCatching { Thread.sleep(900) }
                runCatching { Process.killProcess(Process.myPid()) }
            } else {
                if (previous != null && previous !== Thread.getDefaultUncaughtExceptionHandler()) {
                    runCatching { previous.uncaughtException(thread, error) }
                }
                runCatching { Process.killProcess(Process.myPid()) }
            }
        }
    }
}
