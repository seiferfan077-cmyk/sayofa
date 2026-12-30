package com.sayofa.assistant

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Crash reports on the device: one file per crash, newest first, capped so the folder cannot grow without limit. */
object CrashStore {
    private const val MAX_FILES = 20
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun dir(ctx: Context): File = File(ctx.filesDir, "crashes").apply { mkdirs() }

    /** Writes one report and returns its file, or null when even that fails. */
    fun save(ctx: Context, thread: Thread?, error: Throwable): File? = runCatching {
        val now = Date()
        val body = buildString {
            append("time: ").append(stamp.format(now)).append('\n')
            append("version: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
            append("thread: ").append(thread?.name ?: "-").append('\n')
            append("type: ").append(error.javaClass.name).append('\n')
            append("message: ").append(error.message ?: "-").append("\n\n")
            append(error.stackTraceToString())
        }
        val file = File(dir(ctx), "crash-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + ".txt")
        file.writeText(body)
        prune(ctx)
        file
    }.getOrNull()

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.name } ?: emptyList()

    fun latest(ctx: Context): File? = list(ctx).firstOrNull()

    fun read(file: File?): String = if (file == null) "" else runCatching { file.readText() }.getOrDefault("")

    private fun prune(ctx: Context) {
        list(ctx).drop(MAX_FILES).forEach { runCatching { it.delete() } }
        // Handled reports are kept as a record, but they are not read again, so they must not grow without limit.
        val handled = dir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".handled") }
            ?.sortedByDescending { it.name } ?: return
        val oldestKept = System.currentTimeMillis() - HANDLED_MAX_AGE_MS
        handled.drop(MAX_FILES).forEach { runCatching { it.delete() } }
        handled.take(MAX_FILES).filter { it.lastModified() < oldestKept }.forEach { runCatching { it.delete() } }
    }

    /** A handled report older than this is deleted: the newest ones are the ones worth keeping. */
    private const val HANDLED_MAX_AGE_MS = 7L * 24 * 60 * 60_000L

    /** The running log the app writes all day. It holds the timings of every session, not only crashes. */
    fun logFile(ctx: Context): File = File(ctx.filesDir, "sayofa.log")

    /**
     * What to send when something went wrong: the app version, then the newest lines of the running log,
     * cut to something a chat app will actually accept.
     */
    fun diagnosticReport(ctx: Context, maxLines: Int = 400, maxChars: Int = 24_000): String = runCatching {
        val file = logFile(ctx)
        val tail = if (file.isFile) {
            val lines = file.readLines()
            lines.takeLast(maxLines).joinToString("\n")
        } else ""
        buildString {
            append("Sayofa ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
            append("time: ").append(stamp.format(Date())).append('\n')
            append("crashes kept: ").append(list(ctx).size).append('\n')
            append("---- log ----\n")
            append(tail.ifEmpty { "(no log lines)" })
        }.let { cutSafely(it, maxChars) }
    }.getOrDefault("Sayofa " + BuildConfig.VERSION_NAME + " - no readable log")

    /**
     * Cuts a report to [maxChars] without splitting a surrogate pair. A log that ends in half an emoji is a
     * broken message, and some chat apps refuse to send it at all.
     */
    internal fun cutSafely(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        val lastKept = text[maxChars - 1]
        val cut = if (Character.isHighSurrogate(lastKept)) maxChars - 1 else maxChars
        return text.substring(0, cut)
    }
}
