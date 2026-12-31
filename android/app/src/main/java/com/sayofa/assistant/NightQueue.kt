package com.sayofa.assistant

import java.io.File

/** One thing the user asked for while they sleep, and what happened to it. */
class NightItem(
    val id: String,
    val goal: String,
    var state: String,
    val addedAt: Long,
    var startedAt: Long = 0L,
    var endedAt: Long = 0L,
    var attempts: Int = 0,
    var result: String = "",
) {
    fun line(): String = listOf(
        id,
        goal.replace('|', '/').replace('\n', ' ').take(300),
        state,
        addedAt.toString(),
        startedAt.toString(),
        endedAt.toString(),
        attempts.toString(),
        result.replace('|', '/').replace('\n', ' ').take(300),
    ).joinToString("|")

    companion object {
        const val QUEUED = "queued"
        const val RUNNING = "running"
        const val DONE = "done"
        const val STOPPED = "stopped"
        const val FAILED = "failed"

        fun parse(line: String): NightItem? {
            val f = line.split('|')
            if (f.size < 8) return null
            val id = f[0].trim()
            val goal = f[1].trim()
            if (id.isEmpty() || goal.isEmpty()) return null
            return NightItem(
                id = id,
                goal = goal,
                state = f[2].ifEmpty { QUEUED },
                addedAt = f[3].toLongOrNull() ?: 0L,
                startedAt = f[4].toLongOrNull() ?: 0L,
                endedAt = f[5].toLongOrNull() ?: 0L,
                attempts = f[6].toIntOrNull() ?: 0,
                result = f[7],
            )
        }
    }
}

/**
 * The night queue: what to do while the user sleeps, kept on the phone so it survives the app being killed.
 *
 * The honesty rule lives here too. An item that was running when the process died is not reported as done and not
 * left looking alive: it is put back in the queue once, and if it dies again it is finished as failed with the
 * truth written on it. The morning report counts what actually happened, not what was hoped for.
 */
class NightQueue(private val file: File) {

    fun all(): List<NightItem> = runCatching {
        if (!file.isFile) return emptyList()
        file.readLines().mapNotNull { NightItem.parse(it) }
    }.getOrDefault(emptyList())

    fun pending(): List<NightItem> = all().filter { it.state == NightItem.QUEUED }.sortedBy { it.addedAt }

    fun running(): NightItem? = all().firstOrNull { it.state == NightItem.RUNNING }

    fun add(goal: String, now: Long = System.currentTimeMillis()): NightItem? {
        val clean = goal.replace('\n', ' ').trim().take(300)
        if (clean.isEmpty()) return null
        val items = all().toMutableList()
        // Asking for the same thing twice is one task, not two.
        if (items.any { it.state == NightItem.QUEUED && it.goal.equals(clean, ignoreCase = true) }) return null
        val item = NightItem(
            id = "n" + now.toString(36) + items.size,
            goal = clean,
            state = NightItem.QUEUED,
            addedAt = now,
        )
        items += item
        save(items.takeLast(MAX))
        return item
    }

    /** Takes the oldest waiting item and marks it running, so a crash mid-run is visible as such. */
    fun startNext(now: Long = System.currentTimeMillis()): NightItem? {
        val items = all().toMutableList()
        val next = items.filter { it.state == NightItem.QUEUED }.minByOrNull { it.addedAt } ?: return null
        next.state = NightItem.RUNNING
        next.startedAt = now
        next.attempts += 1
        save(items)
        return next
    }

    fun finish(id: String, state: String, result: String, now: Long = System.currentTimeMillis()) {
        val items = all().toMutableList()
        val item = items.firstOrNull { it.id == id } ?: return
        item.state = state
        item.endedAt = now
        item.result = result.replace('\n', ' ').trim().take(300)
        save(items)
    }

    /** The user stopped the run: the task that was running is closed with the truth, not left looking alive. */
    fun stopRunning(result: String, now: Long = System.currentTimeMillis()): Boolean {
        val items = all().toMutableList()
        val item = items.firstOrNull { it.state == NightItem.RUNNING } ?: return false
        item.state = NightItem.STOPPED
        item.endedAt = now
        item.result = result.replace('\n', ' ').trim().take(300)
        save(items)
        return true
    }

    fun remove(id: String) {
        save(all().filterNot { it.id == id })
    }

    /** Drops the finished items only: what is still waiting stays. */
    fun clearFinished() {
        save(all().filter { it.state == NightItem.QUEUED || it.state == NightItem.RUNNING })
    }

    fun clear() = runCatching { file.delete() }.let { }

    /**
     * A task that was running when the process died: back in the queue once, then failed with the truth.
     * Returns the number of items put back.
     */
    fun requeueInterrupted(now: Long = System.currentTimeMillis()): Int {
        val items = all().toMutableList()
        var put = 0
        items.forEach { item ->
            if (item.state != NightItem.RUNNING) return@forEach
            if (item.attempts < MAX_ATTEMPTS) {
                item.state = NightItem.QUEUED
                item.result = ""
                put++
            } else {
                item.state = NightItem.FAILED
                item.endedAt = now
                item.result = "the app stopped before this finished, twice"
            }
        }
        if (put > 0 || items.any { it.state == NightItem.FAILED }) save(items)
        return put
    }

    /** What the user reads when they wake up: counts that add up, and the ending of each task. */
    fun report(arabic: Boolean, since: Long = 0L, lines: Int = 3): String {
        val items = all().filter { it.endedAt >= since }
        if (items.isEmpty()) return ""
        val done = items.count { it.state == NightItem.DONE }
        val stopped = items.count { it.state == NightItem.STOPPED }
        val failed = items.count { it.state == NightItem.FAILED }
        val waiting = all().count { it.state == NightItem.QUEUED }
        val head = if (arabic) {
            "تقرير الليل: $done خلصوا، $stopped وقفوا، $failed فشلوا" + if (waiting > 0) "، و$waiting لسه مستنيين" else ""
        } else {
            "Night report: $done done, $stopped stopped, $failed failed" + if (waiting > 0) ", $waiting still waiting" else ""
        }
        val body = items.filter { it.result.isNotBlank() }
            .sortedByDescending { it.endedAt }
            .take(lines)
            .joinToString("\n") { "• " + it.goal.take(50) + " → " + it.result.take(90) }
        return if (body.isEmpty()) head else head + "\n" + body
    }

    private fun save(items: List<NightItem>) = runCatching {
        if (items.isEmpty()) {
            file.delete()
            return@runCatching
        }
        file.parentFile?.mkdirs()
        file.writeText(items.joinToString("\n") { it.line() })
    }.let { }

    companion object {
        /** Enough for one night, and a file that cannot grow forever. */
        const val MAX = 20

        /** Two tries: a third would just be the same failure with more of the user's time spent. */
        const val MAX_ATTEMPTS = 2

        fun of(ctx: android.content.Context): NightQueue = NightQueue(File(ctx.filesDir, "night.log"))
    }
}

/**
 * The decisions the resume path makes, with no Android in them: is a "running" task really running, and should the
 * night pick itself back up. Both are the kind of judgement that goes wrong quietly, so they are testable.
 */
object NightPlan {

    /** A task that still says it is running long after any task could be is a leftover, not work. */
    fun staleRunning(items: List<NightItem>, now: Long, ceilingMs: Long, graceMs: Long): NightItem? =
        items.firstOrNull { it.state == NightItem.RUNNING && now - it.startedAt > ceilingMs + graceMs }

    /**
     * What earlier tasks tonight did, as one small block for the next task's prompt. A queue that forgets its own
     * results makes the user repeat themselves at 3am, which is the opposite of the point.
     */
    fun carryOver(items: List<NightItem>, arabic: Boolean, limit: Int = 3, chars: Int = 700): String {
        val done = items.filter { it.endedAt > 0 && it.result.isNotBlank() }.sortedBy { it.endedAt }.takeLast(limit)
        if (done.isEmpty()) return ""
        val head = if (arabic) "اللي اتعمل قبل كده في نفس الليلة:" else "Earlier tonight:"
        return buildString {
            append(head).append('\n')
            done.forEach { append("- ").append(it.goal.take(60)).append(" → ").append(it.result.take(120)).append('\n') }
        }.take(chars)
    }

    /** A key the provider refuses is not a task failure: the rest of the night cannot run either. */
    fun rejectedKey(code: Int): Boolean = code == 401 || code == 403

    /**
     * Whether to pick the night back up: there is work waiting, there is a browser to run it on, and the user asked
     * for a night run that has not finished. A queue the user never started is not a queue we run on our own.
     */
    fun shouldRun(items: List<NightItem>, key: String?, armed: Boolean, now: Long, ceilingMs: Long, graceMs: Long): Boolean {
        if (key.isNullOrBlank()) return false
        if (items.none { it.state == NightItem.QUEUED }) return false
        val running = items.firstOrNull { it.state == NightItem.RUNNING }
        return when {
            running == null -> armed
            now - running.startedAt > ceilingMs + graceMs -> true
            else -> false
        }
    }
}
