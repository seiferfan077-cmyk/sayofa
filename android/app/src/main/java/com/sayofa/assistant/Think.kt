package com.sayofa.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the agent was thinking while it worked: the plan it made, and why it took each step. */
data class ThinkTrace(
    val id: String,
    val goal: String,
    val plan: String = "",
    val reasons: List<String> = emptyList(),
    val at: Long = System.currentTimeMillis(),
) {
    fun toJson() = JSONObject()
        .put("id", id).put("goal", goal).put("plan", plan).put("at", at)
        .put("reasons", JSONArray().apply { reasons.forEach { put(it) } })

    companion object {
        fun fromJson(o: JSONObject) = ThinkTrace(
            id = o.optString("id"),
            goal = o.optString("goal"),
            plan = o.optString("plan"),
            reasons = runCatching {
                val array = o.optJSONArray("reasons") ?: JSONArray()
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
            }.getOrDefault(emptyList()),
            at = o.optLong("at"),
        )
    }
}

/**
 * The agent's thinking, kept on the phone: the plan it wrote before acting and the reason behind each
 * step. Not a fixed script; it is the record of what it decided this time, newest last, capped.
 */
object ThinkStore {

    private const val FILE = "sayofa_think.json"
    private const val MAX = 40

    private val traces = ArrayList<ThinkTrace>()
    private val lock = Any()
    private var loaded = false

    /** One writer thread: a plan is recorded while a task runs and must not wait for the disk. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sayofa-think-writer").apply { isDaemon = true }
    }

    fun load(ctx: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(ctx.applicationContext.filesDir, FILE)
            if (!file.exists()) return
            val parsed = runCatching {
                val array = JSONArray(file.readText())
                (0 until array.length()).map { ThinkTrace.fromJson(array.getJSONObject(it)) }
            }.getOrNull()
            if (parsed == null) {
                runCatching { file.renameTo(File(file.parentFile, file.name + ".corrupt")) }
                return
            }
            traces += parsed
        }
    }

    fun all(): List<ThinkTrace> = synchronized(lock) { traces.toList() }

    /** The trace of one task, created on first use. */
    fun of(ctx: Context, id: String, goal: String): ThinkTrace = synchronized(lock) {
        load(ctx)
        traces.lastOrNull { it.id == id } ?: ThinkTrace(id, goal).also { traces += it }
    }

    fun plan(ctx: Context, id: String, goal: String, plan: String) {
        synchronized(lock) {
            load(ctx)
            val index = traces.indexOfLast { it.id == id }
            val base = if (index >= 0) traces[index] else ThinkTrace(id, goal)
            val trace = base.copy(plan = ThinkFormat.clean(plan))
            if (index >= 0) traces[index] = trace else traces += trace
            trim(ctx)
        }
    }

    fun why(ctx: Context, id: String, goal: String, reason: String) {
        val clean = ThinkFormat.clean(reason)
        if (clean.isEmpty()) return
        synchronized(lock) {
            load(ctx)
            val index = traces.indexOfLast { it.id == id }
            val base = if (index >= 0) traces[index] else ThinkTrace(id, goal)
            val trace = base.copy(reasons = (base.reasons + clean).takeLast(ThinkFormat.MAX_REASONS))
            if (index >= 0) traces[index] = trace else traces += trace
            trim(ctx)
        }
    }

    private fun trim(ctx: Context) {
        while (traces.size > MAX) traces.removeAt(0)
        val encoded = runCatching {
            JSONArray().apply { traces.forEach { put(it.toJson()) } }.toString()
        }.getOrNull() ?: return
        val app = ctx.applicationContext
        runCatching { writer.execute { runCatching { File(app.filesDir, FILE).writeText(encoded) } } }
    }

    /** The last trace of a task about this app or goal, so the next run can start from it. */
    fun recent(): ThinkTrace? = synchronized(lock) { traces.lastOrNull() }
}

/** The pure part of the thinking store: cleaning and the line the user reads. */
object ThinkFormat {

    const val MAX_REASONS = 12
    private const val MAX_PLAN_CHARS = 400
    private const val MAX_REASON_CHARS = 200

    fun clean(text: String): String = text.replace('\n', ' ').trim().take(MAX_PLAN_CHARS)

    fun cleanReason(text: String): String = text.replace('\n', ' ').trim().take(MAX_REASON_CHARS)

    /** One line for the chat: what the plan is, in the agent's own words. */
    fun planLine(plan: String): String = "الخطة: " + clean(plan)

    /** One line for the chat: why it took the step it is about to take. */
    fun whyLine(reason: String): String = "ليه: " + cleanReason(reason)
}
