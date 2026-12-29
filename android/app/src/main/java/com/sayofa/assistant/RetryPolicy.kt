package com.sayofa.assistant

/**
 * Which failures are worth one silent retry.
 *
 * A dropped connection, a timeout or a busy server says nothing about the user's account, so retrying is the
 * right move. A refused key, a spent quota or a rate limit is a real answer: retrying it would only waste the
 * user's time and money.
 */
object RetryPolicy {
    private val transient = listOf(
        "timeout", "timed out", "connection", "connect", "network", "unable to resolve host",
        "502", "503", "504", "socket", "reset by peer", "eof", "handshake", "stream closed",
        "broken pipe", "temporarily unavailable", "try again",
    )
    private val permanent = listOf(
        "401", "403", "api key", "invalid key", "unauthorized", "quota", "usage limit", "429",
        "declined", "not signed in", "sign in",
    )

    fun isTransient(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val m = message.lowercase()
        return transient.any { it in m } && permanent.none { it in m }
    }
}
