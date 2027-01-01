package com.sayofa.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * A file a page offered to download.
 *
 * The handler used to open the address with no timeout, no size limit and no proof the file arrived: a stream that
 * never ends could hang the task, a huge file could fill the phone, a half-written file stayed on disk looking real,
 * and a second download of the same name silently replaced the first. These are the rules that fix that, kept out of
 * the screen so they can be tested without one.
 */
object WebDownload {
    /** The most a page may save to the phone from one link. */
    const val MAX_BYTES = 200L * 1024 * 1024

    /** The name the page suggested, cut down to something a file system accepts and never a path. */
    fun safeName(guess: String): String {
        val base = guess.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(':')
        val cleaned = buildString {
            for (c in base) append(if (c.isLetterOrDigit() || c in " ._-()[]+") c else '_')
        }.trim().trim('.')
        val cut = if (cleaned.length > 80) cleaned.takeLast(80) else cleaned
        return if (cut.isBlank() || cut == "." || cut == "..") "download" else cut
    }

    /** A name that is free in [dir]: a second "invoice.pdf" becomes "invoice (2).pdf" instead of replacing it. */
    fun freeName(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (n in 2..999) {
            val next = File(dir, "$stem ($n)$ext")
            if (!next.exists()) return next
        }
        return File(dir, "$stem-${System.currentTimeMillis()}$ext")
    }

    /** Why what arrived is not a file to hand over, or null when it is. */
    fun problem(bytes: Long): String? = when {
        bytes <= 0L -> "empty"
        bytes > MAX_BYTES -> "too big"
        else -> null
    }

    /** A size a person reads: 820 B, 12.4 KB, 3.1 MB. The same in both languages, so it needs no translation. */
    fun human(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Fetches [url] into [target] through a ".part" file, so a download that broke halfway leaves nothing behind that
     * looks like a finished file. Returns the size, and throws with the reason when there is no file to hand over.
     */
    fun fetch(url: String, target: File, max: Long = MAX_BYTES, http: OkHttpClient = client): Long {
        val part = File(target.parentFile, target.name + ".part")
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("http ${res.code}")
                val body = res.body
                if (body.contentLength() > max) throw IllegalStateException("too big")
                var total = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > max) throw IllegalStateException("too big")
                            out.write(buffer, 0, read)
                        }
                    }
                }
                problem(total)?.let { throw IllegalStateException(it) }
                if (!part.renameTo(target)) throw IllegalStateException("could not save")
                return total
            }
        } catch (e: Throwable) {
            runCatching { part.delete() }
            runCatching { target.delete() }
            throw e
        }
    }
}
