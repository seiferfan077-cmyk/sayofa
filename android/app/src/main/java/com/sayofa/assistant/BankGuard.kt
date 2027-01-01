package com.sayofa.assistant

import java.util.Locale

/**
 * Banking apps are the one thing Sayofa never touches: it does not open them and does not act inside them.
 * Detection is by package name and by the visible app label, in Arabic and English, because package names
 * differ between countries and the same bank ships several.
 */
object BankGuard {
    /** Words that make an app a bank app when they appear in its visible name. */
    private val labelWords = listOf(
        "bank", "banking", "banque", "banco", "banca", "bankia", "neobank", "banking app",
        "بنك", "مصرف", "مصرفي", "بنوك", "الصراف الآلي",
    )

    /** Package segments used by banks and banking groups. Matched per dot-segment, never as a substring of another word. */
    private val packageSegments = setOf(
        "bank", "banking", "banque", "banco", "banca",
        "cib", "nbe", "qnb", "hsbc", "bmisr", "banquemisr", "alexbank", "adcb", "enbd",
        "alrajhi", "alahli", "alinma", "riyad", "sabb", "saib", "aaib", "nbk", "sib", "fab",
    )

    fun isBank(packageName: String?, label: String?): Boolean {
        label?.let { name ->
            val lower = name.lowercase(Locale.ROOT)
            if (labelWords.any { it in lower }) return true
        }
        packageName ?: return false
        val segments = packageName.lowercase(Locale.ROOT).split('.', '_', '-')
        return segments.any { it in packageSegments }
    }

    /**
     * The same rule on the web. A bank is off limits whether it is an app on the phone or a page in the browser:
     * the owner banned one category, not one delivery method, and a night task has nobody watching it.
     *
     * Matched on the host only, never on a path or a query, and only with words that mean a bank on their own.
     */
    fun isBankSite(url: String): Boolean {
        val host = SiteMemory.hostOfUrl(url)
        if (host.isEmpty()) return false
        if (BANK_DOMAINS.any { host == it || host.endsWith(".$it") }) return true
        val labels = host.split('.')
        return labels.any { label ->
            val lower = label.lowercase(Locale.ROOT)
            // "bank"/"banco"/"banque" inside a label: bankofamerica, mybank, bancosantander.
            SITE_WORDS.any { word -> lower == word || lower.startsWith(word) || lower.endsWith(word) }
        }
    }

    /** Domains whose name says nothing about banking but which are banks all the same. */
    private val BANK_DOMAINS = setOf(
        "cibeg.com", "nbe.com.eg", "banquemisr.com", "qnb.com", "qnbalahli.com",
        "hsbc.com", "hsbc.com.eg", "adcb.com", "emiratesnbd.com", "alrajhibank.com.sa", "alahli.com",
        "riyadbank.com", "alinma.com", "sabb.com", "saib.com.sa", "aaib.com", "nbk.com", "bankfab.com",
        "bmisr.com", "alexbank.com",
    )

    /** Words that make a host a bank on their own. Kept short: a wrong block is a blocked shop, not a leak. */
    private val SITE_WORDS = setOf("bank", "banking", "banque", "banco", "banca")

    /** The note the model sees, and the reason the user hears. */
    const val NOTE = "blocked: banking apps are off limits (the owner's rule). Sayofa does not open a bank app or act inside one."
}
