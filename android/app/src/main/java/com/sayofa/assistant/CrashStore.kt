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
    }
}
