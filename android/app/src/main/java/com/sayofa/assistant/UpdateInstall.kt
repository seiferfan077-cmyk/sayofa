package com.sayofa.assistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Downloads the published APK, checks it against the sha256 published beside it, and only then hands it to the
 * installer. A download that does not match is deleted and never offered to the system.
 */
object UpdateInstall {
    sealed class Result {
        /** The file is downloaded and its checksum matched. */
        data class Ready(val file: File) : Result()

        /** The release has no checksum file, so nothing was installed. */
        object NoChecksum : Result()

        /** The download did not match the published checksum. The file was deleted. */
        object BadChecksum : Result()

        /** The download did not finish. */
        object Failed : Result()
    }

    private fun dir(ctx: Context) =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "updates").apply { mkdirs() }

    /** The published checksum, or null when it cannot be read. */
    private fun publishedSha(): String? = runCatching {
        Http.cloud.newCall(Request.Builder().url(Updates.SHA_URL).build()).execute().use { r ->
            if (!r.isSuccessful) null else Updates.shaIn(r.body.string())
        }
    }.getOrNull()

    suspend fun fetch(ctx: Context, onBytes: (Long) -> Unit = {}): Result = withContext(Dispatchers.IO) {
        runCatching {
            val expected = publishedSha() ?: return@withContext Result.NoChecksum
            val folder = dir(ctx)
            val part = File(folder, "Sayofa.apk.part")
            val apk = File(folder, "Sayofa.apk")
            part.delete()
            apk.delete()

            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            Http.cloud.newCall(Request.Builder().url(Updates.APK_URL).build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext Result.Failed
                part.outputStream().use { out ->
                    r.body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            total += n
                            onBytes(total)
                        }
                    }
                }
            }
            if (total == 0L) {
                part.delete()
                return@withContext Result.Failed
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!Updates.matches(expected, actual)) {
                part.delete()
                return@withContext Result.BadChecksum
            }
            if (!part.renameTo(apk)) {
                part.delete()
                return@withContext Result.Failed
            }
            Result.Ready(apk)
        }.getOrElse { Result.Failed }
    }
}
