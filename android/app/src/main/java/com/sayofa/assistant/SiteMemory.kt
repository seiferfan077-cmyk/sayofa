package com.sayofa.assistant

import android.content.Context
import java.io.File

/**
 * What the agent learned about a website, kept per host.
 *
 * A site is not a stranger twice: the second time a task runs on it, the agent knows how the last one ended and what
 * had to be done to get there. That is the difference between starting from zero and starting from experience.
 *
 * Plain lines on the phone (`host|note|when`), capped, and never a password or anything typed into a field.
 */
class SiteMemory(private val file: File) {

    /** The host of a URL, without "www.", or an empty string when the URL is not a web address. */
    fun hostOf(url: String): String {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) return ""
        val afterScheme = cleaned.substringAfter("://", cleaned)
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringBefore(':').lowercase()
        val cleanedHost = host.removePrefix("www.")
        // A host has a dot and no spaces; anything else is not a site and must not become a memory key.
        if (cleanedHost.isEmpty() || ' ' in cleanedHost || '.' !in cleanedHost) return ""
        return cleanedHost
    }

    fun all(): List<Triple<String, String, Long>> = runCatching {
        if (!file.isFile) return emptyList()
        file.readLines().mapNotNull { line ->
            val f = line.split('|')
            if (f.size < 3) return@mapNotNull null
            val host = f[0].trim()
            val note = f[1].trim()
            if (host.isEmpty() || note.isEmpty()) return@mapNotNull null
            Triple(host, note, f[2].toLongOrNull() ?: 0L)
        }
    }.getOrDefault(emptyList())

    fun notesFor(url: String, limit: Int = 3): List<String> {
        val host = hostOf(url)
        if (host.isEmpty()) return emptyList()
        return all().filter { it.first == host }.sortedByDescending { it.third }.take(limit).map { it.second }
    }

    /** What goes into the prompt before a web task: how the last tasks on this site went. */
    fun forPrompt(url: String): String {
        val notes = notesFor(url)
        if (notes.isEmpty()) return ""
        return "MEMORY for ${hostOf(url)} (from earlier tasks):\n" + notes.joinToString("\n") { "- $it" }
    }

    fun remember(url: String, note: String, now: Long = System.currentTimeMillis()) {
        val host = hostOf(url)
        val clean = note.replace('|', '/').replace('\n', ' ').trim().take(160)
        if (host.isEmpty() || clean.isEmpty()) return
        val kept = all().filterNot { it.first == host && it.second == clean }
            .plus(Triple(host, clean, now))
            .sortedBy { it.third }
            .takeLast(MAX)
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(kept.joinToString("\n") { "${it.first}|${it.second}|${it.third}" })
        }
    }

    fun clear() = runCatching { file.delete() }.let { }

    companion object {
        const val MAX = 80

        fun of(ctx: Context): SiteMemory = SiteMemory(File(ctx.filesDir, "sites.log"))
    }
}
