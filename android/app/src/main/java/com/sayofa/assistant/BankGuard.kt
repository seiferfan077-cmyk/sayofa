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

    /** The note the model sees, and the reason the user hears. */
    const val NOTE = "blocked: banking apps are off limits (the owner's rule). Sayofa does not open a bank app or act inside one."
}
