package com.sayofa.assistant

/**
 * Every action answers one question before the next one starts: what proves it worked?
 * Either something visible changed (that change is the proof), or the honest answer is "not sure" plus the gap to check.
 */
object ActionProof {
    /** The line that goes back to the model, and into the task log the user can see. */
    fun of(cmd: Cmd, before: Observation, after: Observation, ok: Boolean): String {
        val changed = after.pkg != before.pkg ||
            after.windowSerial != before.windowSerial ||
            after.fingerprint != before.fingerprint
        val diff = if (changed) runCatching { Observation.diff(before, after) }.getOrDefault("").replace('\n', ' ').trim() else ""
        return line(cmd.verb, ok, changed, diff)
    }

    fun line(verb: String, ok: Boolean, changed: Boolean, diff: String): String = when {
        !ok -> "not sure: the action reported failure; gap: " + gap(verb)
        changed && diff.isNotBlank() -> "proof: " + diff.take(160)
        changed -> "proof: the screen changed"
        else -> "not sure: nothing visible changed after " + verb + "; gap: " + gap(verb)
    }

    /** What a person should look at when the screen shows no proof. */
    fun gap(verb: String): String = when (verb) {
        "open", "appsearch", "default", "settings" -> "whether the app or screen really opened"
        "type", "replace", "type_enter" -> "whether the text landed in the field, and whether the right field was focused"
        "tap", "long", "double" -> "whether the tap registered — the button may be covered, disabled, or the screen frozen"
        "swipe", "scroll", "scroll_until", "drag", "stroke", "circle" -> "whether the list or page actually moved"
        "whatsapp", "sms", "mail", "call" -> "whether the message was sent — check the chat before retrying"
        "enter", "key" -> "whether the key press reached the focused field"
        "back", "home", "recents", "notifications", "quicksettings" -> "whether the system action took effect"
        else -> "whether the action did what was asked"
    }
}
