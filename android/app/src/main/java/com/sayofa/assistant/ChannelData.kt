package com.sayofa.assistant

import android.content.Context
import com.sayofa.assistant.dataota.DataOtaApplier
import org.json.JSONObject
import java.io.File

/**
 * The values the signed data channel can change without an APK: texts, a few numbers and colours, and
 * flags. Every getter falls back to the compiled value, so a missing file, a broken file or an unknown
 * key leaves the app on what it shipped with instead of blank.
 *
 * The files sit in the bundle the channel already verifies (`dataota/live/assets/…`): they only get
 * there after the signature, the package, the version range and every file hash matched.
 */
object ChannelData {
    private var root: File? = null
    private var loaded = false

    private var strings: Map<String, Map<String, String>> = emptyMap()
    private var theme: JSONObject? = null
    private var flags: JSONObject? = null
    private var providerTitles: Map<String, String> = emptyMap()

    /** Reads the applied bundle. Cheap: four small JSON files. Safe to call after every sync. */
    fun init(context: Context) {
        root = DataOtaApplier.liveDir(context)
        reload()
    }

    /** For tests: read a bundle folder directly instead of the app's live folder. */
    internal fun initFrom(dir: File) {
        root = dir
        reload()
    }

    fun reload() {
        val dir = root ?: return
        loaded = true
        // The kill switch: a signed bundle with "enabled": false turns every channel value off, so a bad
        // bundle can be neutralised without waiting for an APK.
        val published = readObject(File(dir, "assets/flags.json"))
        if (published?.optBoolean("enabled", true) == false) {
            strings = emptyMap(); theme = null; flags = null; providerTitles = emptyMap()
            ChannelImages.clear()
            return
        }
        strings = readObject(File(dir, "assets/strings.json"))?.let(::toStrings) ?: emptyMap()
        theme = readObject(File(dir, "assets/theme.json"))
        flags = published
        providerTitles = readObject(File(dir, "assets/providers.json"))?.optJSONObject("titles")?.let { titles ->
            buildMap { titles.keys().forEach { id -> titles.optString(id).takeIf { it.isNotBlank() }?.let { put(id, it) } } }
        } ?: emptyMap()
    }

    /** A text from the channel for this language, or null to use the compiled string. */
    fun text(lang: String, key: String): String? {
        if (!loaded) return null
        val forLang = strings[lang] ?: return null
        return forLang[key]?.takeIf { it.isNotEmpty() }
    }

    /** A number the channel can set, such as a pointer size. Null keeps the compiled value. */
    fun number(key: String): Float? {
        val value = theme?.optDouble(key, Double.NaN) ?: return null
        return if (value.isNaN()) null else value.toFloat()
    }

    /** A colour the channel can set, as #RRGGBB. Null keeps the compiled colour. */
    fun color(key: String): Int? {
        val raw = theme?.optString(key).orEmpty().trim()
        if (raw.length != 7 || !raw.startsWith("#")) return null
        val rgb = raw.substring(1).toLongOrNull(16) ?: return null
        return (0xFF000000L or rgb).toInt()
    }

    /** A flag the channel can set. Null keeps the compiled behaviour. */
    fun flag(key: String): Boolean? {
        val f = flags ?: return null
        if (!f.has(key)) return null
        return f.optBoolean(key)
    }

    /** Corrected provider titles. Ids and order stay in code; only what the user reads can change. */
    fun providerTitle(id: String): String? = providerTitles[id]

    private fun readObject(file: File): JSONObject? =
        runCatching { if (file.isFile) JSONObject(file.readText()) else null }.getOrNull()

    private fun toStrings(json: JSONObject): Map<String, Map<String, String>> = buildMap {
        json.keys().forEach { lang ->
            val table = json.optJSONObject(lang) ?: return@forEach
            put(lang, buildMap {
                table.keys().forEach { key ->
                    val value = table.optString(key)
                    if (value.isNotEmpty()) put(key, value)
                }
            })
        }
    }
}
