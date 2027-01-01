package com.sayofa.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.security.MessageDigest

/**
 * Finds out if a newer APK was published. It sends nothing about the user or the phone.
 *
 * The release channel is this app's own repository. The old channel also carries the 2.8.x builds of a
 * different app, and `releases/latest` answers with the newest one by date, so it cannot be shared.
 */
object Updates {
    const val REPO = "seiferfan077-cmyk/sayofa-assistant-updates"
    const val APK_URL = "https://github.com/$REPO/releases/latest/download/Sayofa.apk"

    /** The checksum published beside the APK. Every release carries it, and the app refuses an APK that does not match. */
    const val SHA_URL = "$APK_URL.sha256"

    /** The checksum file is read on every update check, so the splitter is compiled once. */
    private val WHITESPACE = Regex("\\s+")

    const val CHECK_EVERY_MS = 12 * 60 * 60_000L
    private const val LATEST_URL = "https://github.com/$REPO/releases/latest"

    /** The newest version, such as "1.0.5", or null without an answer. GitHub redirects this address to the newest tag. */
    suspend fun latest(): String? = withContext(Dispatchers.IO) {
        runCatching {
            Http.auth.newCall(Request.Builder().url(LATEST_URL).head().build()).execute().use { versionIn(it.header("location")) }
        }.getOrNull()
    }

    fun versionIn(location: String?): String? = location?.let { Regex("/releases/tag/v(\\d+(?:\\.\\d+)*)$").find(it)?.groupValues?.get(1) }

    /** The APK of one published version, addressed by its tag rather than by "latest". */
    fun apkUrl(version: String): String = "https://github.com/$REPO/releases/download/v$version/Sayofa.apk"

    /**
     * The newest version that actually has an APK to install.
     *
     * A release can exist before its file is uploaded (a publish that broke halfway), and offering that one shows
     * the user an update that cannot be downloaded. The asset is checked before the version is offered.
     */
    suspend fun latestInstallable(): String? = withContext(Dispatchers.IO) {
        val version = latest() ?: return@withContext null
        val hasApk = runCatching {
            Http.auth.newCall(Request.Builder().url(apkUrl(version)).head().build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (hasApk) version else null
    }

    fun isNewer(latest: String?, current: String): Boolean {
        val a = latest?.split('.')?.map { it.toIntOrNull() ?: return false } ?: return false
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }

    /**
     * The checksum from the published `Sayofa.apk.sha256` file, in lower case, or null when the file does not
     * hold one. `sha256sum` writes "<hash>  Sayofa.apk", and a bare hash is accepted too.
     */
    fun shaIn(text: String?): String? {
        val line = text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        val token = line.split(WHITESPACE).firstOrNull()?.lowercase() ?: return null
        return if (token.length == 64 && token.all { it in "0123456789abcdef" }) token else null
    }

    /** The sha256 of these bytes, in lower case hex. */
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** True only when both are the same real 64-character checksum. An empty or missing checksum never matches. */
    fun matches(expected: String?, actual: String?): Boolean {
        val a = expected?.trim()?.lowercase()
        val b = actual?.trim()?.lowercase()
        return a != null && b != null && a.length == 64 && a == b
    }
}
