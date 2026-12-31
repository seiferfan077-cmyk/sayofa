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
    fun hostOf(url: String): String = hostOfUrl(url)

    /**
     * The site a host belongs to: "m.amazon.eg" and "www.amazon.eg" are the same shop.
     * A country code behind a generic label (co.uk, com.eg, com.sa) is one suffix, not two.
     */
    fun baseOf(host: String): String {
        val parts = host.lowercase().split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return parts.joinToString(".")
        val tld = parts.last()
        val beforeTld = parts[parts.size - 2]
        val twoPart = tld.length == 2 && beforeTld in GENERIC_LABELS
        val take = if (twoPart) 3 else 2
        return parts.takeLast(take).joinToString(".")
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
        val all = all()
        val exact = all.filter { it.first == host }
        // A note learned on m.amazon.eg is still worth reading on www.amazon.eg, but the exact host wins.
        val same = if (exact.isNotEmpty()) exact else {
            val base = baseOf(host)
            all.filter { baseOf(it.first) == base }
        }
        return same.sortedByDescending { it.third }.take(limit).map { it.second }
    }

    /** Every host that has something remembered, with how much and how recent. For the settings list. */
    fun summary(): List<Triple<String, Int, Long>> = all()
        .groupBy { it.first }
        .map { (host, rows) -> Triple(host, rows.size, rows.maxOf { it.third }) }
        .sortedByDescending { it.third }

    /** Forget one site completely: what happened there is dropped, not hidden. */
    fun forget(host: String) {
        val key = host.trim().lowercase()
        if (key.isEmpty()) return
        write(all().filterNot { it.first == key })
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
        val withoutOld = all().filterNot { it.first == host && it.second == clean }
            .plus(Triple(host, clean, now))
            .sortedBy { it.third }
        // One busy site must not push every other site out of the memory.
        val perHost = withoutOld.groupBy { it.first }
            .flatMap { (_, rows) -> rows.takeLast(PER_HOST) }
            .sortedBy { it.third }
        write(perHost.takeLast(MAX))
    }

    private fun write(rows: List<Triple<String, String, Long>>) = runCatching {
        if (rows.isEmpty()) {
            file.delete()
            return@runCatching
        }
        file.parentFile?.mkdirs()
        file.writeText(rows.joinToString("\n") { "${it.first}|${it.second}|${it.third}" })
    }.let { }

    fun clear() = runCatching { file.delete() }.let { }

    companion object {
        const val MAX = 80

        /** The same rule without a memory behind it, for the places that only need to name the site. */
        fun hostOfUrl(url: String): String {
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

        /** Notes kept per site, newest last. */
        const val PER_HOST = 8

        /** Labels that a country code hangs off to make one suffix: co.uk, com.eg, net.sa. */
        private val GENERIC_LABELS = setOf(
            "co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "mil", "sch", "ltd", "plc",
        )

        fun of(ctx: Context): SiteMemory = SiteMemory(File(ctx.filesDir, "sites.log"))
    }
}
