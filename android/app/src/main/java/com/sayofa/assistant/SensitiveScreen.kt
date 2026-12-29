package com.sayofa.assistant

/**
 * A verification code on screen must never leave the phone as a screenshot.
 * The text of the screen can still be read when it is needed; the picture of it does not go to the model.
 */
object SensitiveScreen {
    private val hint = Regex("""(?i)\b(code|otp|pin|verify|verification|passcode|2fa|one[- ]time)\b|رمز|كود|تحقق|تفعيل""")
    private val digits = Regex("""(?<!\d)\d{4,8}(?!\d)""")

    fun hasVerificationCode(obs: Observation): Boolean = obs.elements.any { el ->
        val text = el.label + " " + el.value
        hint.containsMatchIn(text) && digits.containsMatchIn(text)
    }
}
