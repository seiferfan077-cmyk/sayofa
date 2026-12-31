package com.sayofa.assistant

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One task the agent ran, kept so the next one does not start from zero. */
class TaskRecord(
    val id: String,
    val goal: String,
    val environment: String,
    val startedAt: Long,
    var updatedAt: Long = startedAt,
    var status: String = RUNNING,
    val steps: MutableList<String> = ArrayList(),
    var lastNote: String = "",
    var ending: String = "",
) {
    val open: Boolean get() = status == RUNNING

    fun line(): String = buildString {
        append(id).append('|')
        append(goal.replace('|', '/').replace('\n', ' ')).append('|')
        append(environment).append('|')
        append(startedAt).append('|')
        append(updatedAt).append('|')
        append(status).append('|')
        append(lastNote.replace('|', '/').replace('\n', ' ')).append('|')
        append(ending.replace('|', '/').replace('\n', ' ')).append('|')
        append(steps.joinToString(";") { it.replace('|', '/').replace('\n', ' ').replace(';', ',') })
    }

    companion object {
        const val RUNNING = "running"
        const val DONE = "done"
        const val STOPPED = "stopped"
        const val FAILED = "failed"

        fun parse(line: String): TaskRecord? {
            val f = line.split('|')
            if (f.size < 9) return null
            val id = f[0].trim()
            if (id.isEmpty()) return null
            val started = f[3].toLongOrNull() ?: return null
            return TaskRecord(
                id = id,
                goal = f[1],
                environment = f[2],
                startedAt = started,
                updatedAt = f[4].toLongOrNull() ?: started,
                status = f[5].ifEmpty { RUNNING },
                lastNote = f[6],
                ending = f[7],
            ).apply {
                if (f[8].isNotBlank()) steps.addAll(f[8].split(';').filter { it.isNotBlank() })
            }
        }
    }
}

/**
 * The memory of tasks: what was asked, where it ran, what was tried, and how it ended.
 *
 * Two jobs. The first is honest continuity: a task that was running when the app died is still marked running,
 * and the user is told instead of the work quietly vanishing. The second is a head start: a new request reads the
 * nearest past tasks, so the agent does not repeat a step that already failed for a known reason.
 *
 * Plain text on the device, no database, and a hard cap so it cannot grow without limit.
 */
class TaskStore(private val file: File) {

    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun all(): List<TaskRecord> = runCatching {
        if (!file.isFile) return emptyList()
        file.readLines().mapNotNull { TaskRecord.parse(it) }
    }.getOrDefault(emptyList())

    /** Newest first, capped. */
    fun recent(count: Int = 10): List<TaskRecord> = all().sortedByDescending { it.updatedAt }.take(count)

    /** The last task that never finished, if one is recent enough to still matter. */
    fun unfinished(now: Long = System.currentTimeMillis(), withinMs: Long = 12L * 60 * 60 * 1000): TaskRecord? =
        all().filter { it.open }.maxByOrNull { it.updatedAt }?.takeIf { now - it.updatedAt <= withinMs }

    fun begin(goal: String, environment: String, now: Long = System.currentTimeMillis()): TaskRecord {
        val existing = all()
        // Two tasks can start in the same millisecond (a night task and a spoken one): an id has to stay unique,
        // or finishing one would edit the other.
        var id = "t" + now.toString(36)
        var n = 1
        while (existing.any { it.id == id }) {
            id = "t" + now.toString(36) + "-" + n
            n++
        }
        val record = TaskRecord(
            id = id,
            goal = goal.trim().take(200),
            environment = environment,
            startedAt = now,
        )
        save(existing + record)
        return record
    }

    fun step(id: String, note: String, now: Long = System.currentTimeMillis()) {
        val records = all().toMutableList()
        val record = records.firstOrNull { it.id == id } ?: return
        record.steps.add(note.take(160))
        record.lastNote = note.take(160)
        record.updatedAt = now
        save(records)
    }

    /** Marks a task as still alive, so a long task is not mistaken for a dead one. */
    fun heartbeat(id: String, now: Long = System.currentTimeMillis()) {
        val records = all().toMutableList()
        val record = records.firstOrNull { it.id == id } ?: return
        if (!record.open) return
        record.updatedAt = now
        save(records)
    }

    /**
     * Closes tasks that were running when the app died. Called at start-up after the user was told about them:
     * a task that is not running must never be shown as running.
     */
    fun closeStale(reason: String, now: Long = System.currentTimeMillis()): Int {
        val records = all().toMutableList()
        var closed = 0
        records.forEach { r ->
            if (r.open) {
                r.status = TaskRecord.STOPPED
                r.ending = reason.take(200)
                r.updatedAt = now
                closed++
            }
        }
        if (closed > 0) save(records)
        return closed
    }

    fun finish(id: String, status: String, ending: String, now: Long = System.currentTimeMillis()) {
        val records = all().toMutableList()
        val record = records.firstOrNull { it.id == id } ?: return
        record.status = status
        record.ending = ending.take(240)
        record.updatedAt = now
        save(records)
    }

    /** The nearest past tasks to this goal, as lines the prompt can carry. Empty when nothing is close. */
    fun similar(goal: String, count: Int = 2): List<String> {
        val wanted = words(goal)
        if (wanted.isEmpty()) return emptyList()
        return all()
            .map { it to overlap(wanted, words(it.goal)) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<TaskRecord, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(count)
            .map { (record, _) ->
                val when_ = stamp.format(Date(record.updatedAt))
                val how = if (record.ending.isNotBlank()) record.ending else record.lastNote
                "$when_ [${record.environment}] ${record.goal.take(80)} -> ${record.status}" +
                    (if (how.isNotBlank()) ": $how" else "")
            }
    }

    fun save(records: List<TaskRecord>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(records.sortedBy { it.startedAt }.takeLast(MAX).joinToString("\n") { it.line() })
        }
    }

    fun clear() = runCatching { file.delete() }.let { }

    private fun words(text: String): Set<String> =
        Words.norm(text).split(' ').filter { it.length >= 3 }.toSet()

    private fun overlap(a: Set<String>, b: Set<String>): Int = a.count { it in b }

    companion object {
        const val MAX = 40

        /** One mark per ending, used by every screen that lists tasks. */
        fun statusMark(status: String): String = when (status) {
            TaskRecord.DONE -> "✓"
            TaskRecord.RUNNING -> "…"
            else -> "✕"
        }

        fun of(ctx: Context): TaskStore = TaskStore(File(ctx.filesDir, "tasks.log"))
    }
}
