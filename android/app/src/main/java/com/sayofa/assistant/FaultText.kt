package com.sayofa.assistant

import android.content.Context

/**
 * Turns a provider or phone failure into one sentence the user can act on.
 *
 * The raw text that comes back from a provider is written for a developer: "HTTP 429 {json}". Showing it in the
 * overlay leaves the user with a state they cannot understand. The classification already exists in
 * [SessionFault]; this is the sentence that goes with each code, and the technical text stays in the log and in
 * the fault card for whoever reads the report.
 */
object FaultText {

    /** One short line per fault code, in the language the session is using. */
    fun say(ctx: Context, arabic: Boolean, message: String, provider: String = ""): String {
        val fault = SessionFault.classify(provider, message)
        return Strings.of(ctx, arabic).getString(resFor(fault.code))
    }

    fun say(ctx: Context, arabic: Boolean, fault: SessionFault): String =
        Strings.of(ctx, arabic).getString(resFor(fault.code))

    /**
     * The sentence for a fault code. Every code has its own, and an unknown code still gets a plain "try again"
     * instead of nothing at all.
     */
    fun resFor(code: Int): Int = when (code) {
        60 -> R.string.fault_say_60
        61 -> R.string.fault_say_61
        62 -> R.string.fault_say_62
        63 -> R.string.fault_say_63
        65 -> R.string.fault_say_65
        else -> R.string.fault_say_64
    }
}
