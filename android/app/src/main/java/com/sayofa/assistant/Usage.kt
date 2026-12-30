package com.sayofa.assistant

import android.content.Context
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Token and spend accounting for every model call, kept on the phone.
 *
 * The provider's own `usage` block is the only source: prompt tokens, completion tokens, and
 * (OpenRouter only) the real charge in USD. Nothing is invented from a price list, so a
 * provider that does not report spend shows its tokens and says the cost is not available
 * from it.
 *
 * The ledger lives in its own SharedPreferences file, rolls "today"/"this month" over on
 * every read, and clears itself when the API keys change: a new key is a new account's quota.
 */
class UsageTally {
    var day: String = ""
        private set
    var month: String = ""
        private set
    val providers = LinkedHashMap<String, Bucket>()

    class Bucket {
        var calls = 0
        var dayPrompt = 0
        var dayCompletion = 0
        var dayCost = 0.0
        var monthPrompt = 0
        var monthCompletion = 0
        var monthCost = 0.0
        var totalPrompt = 0
        var totalCompletion = 0
        var totalCost = 0.0
    }

    /** Zeroes the short windows that no longer apply. Safe to call on every read. */
    fun rollTo(dayKey: String, monthKey: String) {
        if (day != dayKey) {
            day = dayKey
            providers.values.forEach { it.dayPrompt = 0; it.dayCompletion = 0; it.dayCost = 0.0 }
        }
        if (month != monthKey) {
            month = monthKey
            providers.values.forEach { it.monthPrompt = 0; it.monthCompletion = 0; it.monthCost = 0.0 }
        }
    }

    /** Adds one completed model call. A call that reported no tokens is not counted. */
    fun add(provider: String, prompt: Int, completion: Int, costUsd: Double?) {
        val p = maxOf(prompt, 0)
        val c = maxOf(completion, 0)
        if (p == 0 && c == 0) return
        val cost = costUsd?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val b = providers.getOrPut(provider) { Bucket() }
        b.calls += 1
        b.dayPrompt += p; b.dayCompletion += c; b.dayCost += cost
        b.monthPrompt += p; b.monthCompletion += c; b.monthCost += cost
        b.totalPrompt += p; b.totalCompletion += c; b.totalCost += cost
    }

    fun clear() {
        providers.clear()
    }

    val isEmpty: Boolean get() = providers.isEmpty()

    fun promptTotal(): Int = providers.values.sumOf { it.totalPrompt }
    fun completionTotal(): Int = providers.values.sumOf { it.totalCompletion }
    fun costTotal(): Double = providers.values.sumOf { it.totalCost }
    fun callsTotal(): Int = providers.values.sumOf { it.calls }

    /** `provider|calls|dayP|dayC|dayCost|monthP|monthC|monthCost|totalP|totalC|totalCost` per line. */
    fun serialize(): String = buildString {
        append("v1\n").append(day).append('\n').append(month).append('\n')
        providers.forEach { (id, b) ->
            append(id).append('|').append(b.calls)
                .append('|').append(b.dayPrompt).append('|').append(b.dayCompletion).append('|').append(b.dayCost)
                .append('|').append(b.monthPrompt).append('|').append(b.monthCompletion).append('|').append(b.monthCost)
                .append('|').append(b.totalPrompt).append('|').append(b.totalCompletion).append('|').append(b.totalCost)
                .append('\n')
        }
    }

    companion object {
        /** Never throws: a ledger that will not parse is simply empty. */
        fun parse(raw: String?): UsageTally {
            val t = UsageTally()
            if (raw.isNullOrBlank()) return t
            val lines = raw.split('\n')
            if (lines.firstOrNull() != "v1") return t
            t.day = lines.getOrNull(1).orEmpty()
            t.month = lines.getOrNull(2).orEmpty()
            for (i in 3 until lines.size) {
                val f = lines[i].split('|')
                if (f.size < 11) continue
                val id = f[0].trim()
                if (id.isEmpty()) continue
                val b = Bucket()
                b.calls = f[1].toIntOrNull() ?: 0
                b.dayPrompt = f[2].toIntOrNull() ?: 0
                b.dayCompletion = f[3].toIntOrNull() ?: 0
                b.dayCost = f[4].toDoubleOrNull() ?: 0.0
                b.monthPrompt = f[5].toIntOrNull() ?: 0
                b.monthCompletion = f[6].toIntOrNull() ?: 0
                b.monthCost = f[7].toDoubleOrNull() ?: 0.0
                b.totalPrompt = f[8].toIntOrNull() ?: 0
                b.totalCompletion = f[9].toIntOrNull() ?: 0
                b.totalCost = f[10].toDoubleOrNull() ?: 0.0
                t.providers[id] = b
            }
            return t
        }

        /**
         * A short, non-reversible fingerprint of the keys in use, so a changed key can be
         * noticed without ever storing the key itself.
         */
        fun fingerprint(vararg keys: String?): String {
            val joined = keys.joinToString("\u0000") { it?.trim().orEmpty() }
            val digest = MessageDigest.getInstance("SHA-256").digest(joined.toByteArray())
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}

/** One provider's numbers, ready for the settings screen. */
class UsageSummary(
    val calls: Int,
    val dayPrompt: Int,
    val dayCompletion: Int,
    val dayCost: Double,
    val monthPrompt: Int,
    val monthCompletion: Int,
    val monthCost: Double,
    val totalPrompt: Int,
    val totalCompletion: Int,
    val totalCost: Double,
)

/** Process-wide holder: reads the ledger once, then records and persists each call. */
object Usage {
    private const val SP = "sayofa_usage"
    private const val K_LEDGER = "ledger"
    private const val K_KEYS = "keys_fingerprint"

    private val lock = Any()
    private var tally = UsageTally()
    private var app: Context? = null
    private var loaded = false

    fun load(context: Context) {
        synchronized(lock) {
            app = context.applicationContext
            ensureLoadedLocked()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        val c = app ?: return
        val sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE)
        tally = UsageTally.parse(sp.getString(K_LEDGER, null))
        loaded = true
    }

    private fun persistLocked() {
        val c = app ?: return
        runCatching {
            c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString(K_LEDGER, tally.serialize()).apply()
        }
    }

    private fun rollLocked() {
        val now = Date()
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)
        val monthKey = SimpleDateFormat("yyyy-MM", Locale.US).format(now)
        tally.rollTo(dayKey, monthKey)
    }

    /** One finished model call. Never throws, never blocks the caller for long. */
    fun record(provider: String, prompt: Int, completion: Int, costUsd: Double? = null) {
        if (prompt <= 0 && completion <= 0) return
        synchronized(lock) {
            if (!loaded) {
                // Recording can happen before the app loaded the ledger (a warm-up call).
                runCatching { ensureLoadedLocked() }
            }
            rollLocked()
            tally.add(provider, prompt, completion, costUsd)
            persistLocked()
        }
    }

    /**
     * Clears the counters when the keys in use changed since the last time they were seen.
     * Returns true when a reset happened.
     */
    fun syncKeys(prefs: Prefs): Boolean {
        val fp = UsageTally.fingerprint(
            prefs.deepseekKey, prefs.geminiKey, prefs.openaiKey,
            prefs.openrouterKey, prefs.chatGptAccessToken, prefs.sayofaAccessToken
        )
        synchronized(lock) {
            val c = app ?: return false
            val sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE)
            val previous = sp.getString(K_KEYS, null)
            if (previous == fp) return false
            val firstTime = previous == null
            sp.edit().putString(K_KEYS, fp).apply()
            if (firstTime) return false
            runCatching { ensureLoadedLocked() }
            tally.clear()
            persistLocked()
            L.i("Sayofa", "usage ledger cleared: the API keys changed")
            return true
        }
    }

    fun summary(provider: String): UsageSummary? {
        synchronized(lock) {
            if (!loaded) runCatching { ensureLoadedLocked() }
            rollLocked()
            val b = tally.providers[provider] ?: return null
            return UsageSummary(
                b.calls, b.dayPrompt, b.dayCompletion, b.dayCost,
                b.monthPrompt, b.monthCompletion, b.monthCost,
                b.totalPrompt, b.totalCompletion, b.totalCost,
            )
        }
    }

    fun totals(): UsageSummary {
        synchronized(lock) {
            if (!loaded) runCatching { ensureLoadedLocked() }
            rollLocked()
            var calls = 0; var dp = 0; var dc = 0; var dCost = 0.0
            var mp = 0; var mc = 0; var mCost = 0.0
            var tp = 0; var tc = 0; var tCost = 0.0
            tally.providers.values.forEach {
                calls += it.calls
                dp += it.dayPrompt; dc += it.dayCompletion; dCost += it.dayCost
                mp += it.monthPrompt; mc += it.monthCompletion; mCost += it.monthCost
                tp += it.totalPrompt; tc += it.totalCompletion; tCost += it.totalCost
            }
            return UsageSummary(calls, dp, dc, dCost, mp, mc, mCost, tp, tc, tCost)
        }
    }

    fun clear() {
        synchronized(lock) {
            runCatching { ensureLoadedLocked() }
            tally.clear()
            persistLocked()
        }
    }

    /** The provider id the planners record under, from the app's provider id. */
    fun keyFor(providerId: String): String = when (providerId) {
        "deepseek" -> "deepseek"
        "gemini_live", "gemini_flash" -> "gemini"
        "openai_realtime" -> "openai"
        "chatgpt" -> "chatgpt"
        "openrouter" -> "openrouter"
        "claude" -> "claude"
        else -> providerId
    }

    /** Whether this provider's API reports the money it charged. Only OpenRouter does. */
    fun reportsCost(providerId: String): Boolean = keyFor(providerId) == "openrouter"
}
