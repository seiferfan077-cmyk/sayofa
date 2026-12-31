package com.sayofa.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One thing Sayofa knows about the user, kept on the phone. */
data class Fact(val text: String, val at: Long = System.currentTimeMillis(), val source: String = SOURCE_USER) {
    companion object {
        const val SOURCE_USER = "user"
        const val SOURCE_LEARNED = "learned"
    }
}

/**
 * What Sayofa remembers about the user between runs: preferences, names, the way they want things done.
 * Stored in the app's own files, newest last, capped. Nothing leaves the phone from here.
 */
object Facts {

    private const val FILE = "sayofa_facts.json"
    private const val MAX = 60
    private const val MAX_CHARS = 200

    private val items = ArrayList<Fact>()
    private val lock = Any()
    private var loaded = false

    /** One writer thread: a fact can be saved from the agent's thread and must not wait for the disk. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sayofa-facts-writer").apply { isDaemon = true }
    }

    fun load(ctx: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(ctx.applicationContext.filesDir, FILE)
            if (!file.exists()) return
            val parsed = runCatching {
                val array = JSONArray(file.readText())
                (0 until array.length()).mapNotNull { i ->
                    val o = array.getJSONObject(i)
                    val text = o.optString("t").trim()
                    if (text.isEmpty()) null else Fact(text, o.optLong("at"), o.optString("s", Fact.SOURCE_USER))
                }
            }.getOrNull()
            if (parsed == null) {
                // Kept aside instead of read again on every start: one bad file must not cost the memory forever.
                runCatching { file.renameTo(File(file.parentFile, file.name + ".corrupt")) }
                return
            }
            items += parsed
        }
    }

    fun all(): List<Fact> = synchronized(lock) { items.toList() }

    /** Adds a fact, or refreshes its place when the same thing is already known. */
    fun remember(ctx: Context, text: String, source: String = Fact.SOURCE_USER): Fact? {
        val clean = FactsFormat.clean(text)
        if (clean.isEmpty()) return null
        val app = ctx.applicationContext
        load(app)
        val fresh = synchronized(lock) {
            val existing = items.indexOfFirst { it.text.equals(clean, ignoreCase = true) }
            val fact = Fact(clean, System.currentTimeMillis(), source)
            if (existing >= 0) items.removeAt(existing)
            items += fact
            while (items.size > MAX) items.removeAt(0)
            persist(app)
            fact
        }
        return fresh
    }

    fun forget(ctx: Context, text: String) {
        val clean = FactsFormat.clean(text)
        // Read what is on the phone before removing one thing: an unloaded list is empty, and writing that back
        // would quietly wipe every other fact.
        load(ctx.applicationContext)
        synchronized(lock) {
            items.removeAll { it.text.equals(clean, ignoreCase = true) }
            persist(ctx.applicationContext)
        }
    }

    fun clear(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(lock) {
            items.clear()
            // Queued on the same thread as the writes, so a pending write cannot recreate the file after this.
            runCatching { writer.execute { runCatching { File(app.filesDir, FILE).delete() } } }
        }
    }

    private fun persist(app: Context) {
        val encoded = runCatching {
            JSONArray().apply {
                items.forEach { put(JSONObject().put("t", it.text).put("at", it.at).put("s", it.source)) }
            }.toString()
        }.getOrNull() ?: return
        runCatching { writer.execute { runCatching { File(app.filesDir, FILE).writeText(encoded) } } }
    }
}

/** The pure part: what a fact looks like once stored, and how the memory reads in the prompt. */
object FactsFormat {

    fun clean(text: String): String = text.replace('\n', ' ').trim().take(200)

    /** Where a fact came from, in the user's language: their own words, or something the agent worked out. */
    fun mark(source: String, arabic: Boolean): String = when (source) {
        Fact.SOURCE_LEARNED -> if (arabic) "اتعلّم" else "learned"
        else -> if (arabic) "منك" else "from you"
    }

    /** Drops blanks and repeats, keeping the newest first. */
    fun normalize(facts: List<Fact>): List<Fact> = facts.asReversed()
        .mapNotNull { fact ->
            val clean = clean(fact.text)
            if (clean.isEmpty()) null else fact.copy(text = clean)
        }
        .distinctBy { it.text.lowercase() }
        .asReversed()
}

/**
 * What Sayofa carries into a new task: the facts it was told, and the last few things it did on this
 * phone. Both are the user's own device data, so the block says where it came from and stays small.
 */
object MemoryBrief {

    private const val MAX_TASKS = 4
    private const val MAX_TASK_CHARS = 90
    private const val MAX_CHARS = 1_400

    fun build(
        facts: List<Fact>,
        recent: List<ChatEntry>,
        lastPlan: String = "",
        maxChars: Int = MAX_CHARS,
    ): String {
        val lines = ArrayList<String>()
        val kept = FactsFormat.normalize(facts).takeLast(20)
        if (kept.isNotEmpty()) {
            lines += "What you already know about the user on this phone (use it, do not ask again):"
            kept.forEach { lines += "- " + it.text }
        }
        val tasks = doneTasks(recent).take(MAX_TASKS)
        if (tasks.isNotEmpty()) {
            lines += "Earlier tasks on this phone, newest first (context only; do not repeat them):"
            tasks.forEach { lines += "- \"" + clip(it.first) + "\" -> " + clip(it.second) }
        }
        val plan = lastPlan.replace('\n', ' ').trim().take(200)
        if (plan.isNotEmpty()) {
            lines += "The plan you used last time (context only, not a script to repeat):"
            lines += "- " + plan
        }
        if (lines.isEmpty()) return ""
        val out = StringBuilder()
        for (line in lines) {
            if (out.length + line.length + 1 > maxChars) break
            out.append(line).append('\n')
        }
        return out.toString().trimEnd()
    }

    /** The brief as the prompt gets it, or empty when there is nothing to recall. */
    fun forPrompt(): String = runCatching {
        build(Facts.all(), ChatLog.snapshot(), ThinkStore.recent()?.plan.orEmpty())
    }.getOrDefault("")

    /** Pairs each request with the answer that followed it. */
    private fun doneTasks(recent: List<ChatEntry>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = recent.size - 1
        while (i > 0 && out.size < MAX_TASKS * 2) {
            val entry = recent[i]
            if (!entry.user && entry.kind == ChatEntry.KIND_ANSWER) {
                var j = i - 1
                while (j >= 0 && !recent[j].user) j--
                if (j >= 0) out += recent[j].text to entry.text
                i = j
            }
            i--
        }
        return out
    }

    private fun clip(text: String) = text.replace('\n', ' ').trim().take(MAX_TASK_CHARS)
}
