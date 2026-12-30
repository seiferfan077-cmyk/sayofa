package com.sayofa.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One line of the chat: what the user asked, what the agent answered, or a short status note. */
data class ChatEntry(
    val id: Long,
    val at: Long,
    val user: Boolean,
    val text: String,
    val kind: String = KIND_TEXT,
) {
    fun toJson() = JSONObject().put("id", id).put("at", at).put("u", user).put("t", text).put("k", kind)

    companion object {
        const val KIND_TEXT = "text"
        const val KIND_ANSWER = "answer"
        const val KIND_NOTE = "note"

        fun fromJson(o: JSONObject) = ChatEntry(
            id = o.optLong("id"),
            at = o.optLong("at"),
            user = o.optBoolean("u"),
            text = o.optString("t"),
            kind = o.optString("k", KIND_TEXT),
        )
    }
}

/**
 * The chat transcript on the phone: every task typed and every reply given, newest last, capped.
 * Leaving the chat or the app does not lose the thread, and a repeated line arriving twice in a row
 * (the overlay echoes what was just typed) is stored once.
 */
object ChatLog {
    private const val FILE = "sayofa_chat.json"
    private const val MAX = 400
    /** The overlay echoes what was just typed; only that immediate echo is dropped, not a real repeat. */
    private const val ECHO_MS = 2_000L

    private val entries = ArrayList<ChatEntry>()
    private val lock = Any()
    private var seq = 1L
    private var loaded = false

    @Volatile
    private var listener: ((ChatEntry) -> Unit)? = null

    /** One writer thread: a reply can arrive on the main thread and must not wait for the disk. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sayofa-chat-writer").apply { isDaemon = true }
    }

    fun load(ctx: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(ctx.applicationContext.filesDir, FILE)
            if (!file.exists()) return
            val parsed = runCatching {
                val array = JSONArray(file.readText())
                (0 until array.length()).map { ChatEntry.fromJson(array.getJSONObject(it)) }
            }.getOrNull()
            if (parsed == null) {
                // A file that cannot be read is kept beside the store, never retried on every start.
                runCatching { file.renameTo(File(file.parentFile, file.name + ".corrupt")) }
                return
            }
            for (entry in parsed) {
                entries += entry
                if (entry.id >= seq) seq = entry.id + 1
            }
        }
    }

    fun snapshot(): List<ChatEntry> = synchronized(lock) { entries.toList() }

    fun setListener(value: ((ChatEntry) -> Unit)?) {
        listener = value
    }

    /** Appends a line, or returns null when it repeats the previous one within [ECHO_MS]. */
    fun append(ctx: Context, user: Boolean, text: String, kind: String = ChatEntry.KIND_TEXT): ChatEntry? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val app = ctx.applicationContext
        load(app)
        val entry = synchronized(lock) {
            val last = entries.lastOrNull()
            if (last != null && last.user == user && last.text == body &&
                System.currentTimeMillis() - last.at < ECHO_MS
            ) {
                return null
            }
            val fresh = ChatEntry(seq++, System.currentTimeMillis(), user, body, kind)
            entries += fresh
            while (entries.size > MAX) entries.removeAt(0)
            val snapshot = JSONArray().apply { entries.forEach { put(it.toJson()) } }.toString()
            runCatching { writer.execute { runCatching { File(app.filesDir, FILE).writeText(snapshot) } } }
            fresh
        }
        listener?.invoke(entry)
        return entry
    }

    fun clear(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(lock) {
            entries.clear()
            // Queued on the writer, so an append already in flight cannot put the old thread back on disk.
            runCatching { writer.execute { runCatching { File(app.filesDir, FILE).delete() } } }
        }
    }
}
