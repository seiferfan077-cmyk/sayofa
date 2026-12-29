package com.sayofa.assistant.dataota

import android.content.Context
import java.io.File

/**
 * تخزين تحديث بيانات **بعد** التحقق منه بس، ومن غير أي تطبيق.
 *
 * المرحلة دي بتوقف عند التخزين: الحزمة بتتحفظ في مجلد مستقل، والملف الناقص أو غير المطابق
 * بيتشال. التطبيق الفعلي والرجوع (last-known-good) في المرحلة اللي بعدها.
 */
class DataOtaStaging(context: Context) {

    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "dataota").apply { mkdirs() }
    private val stagingDir = File(root, "staging")
    private val statusFile = File(root, "status.txt")

    /** يخزّن الحمولة لو التحقق قبلها. بيرجع مجلد التخزين أو null. */
    fun stage(manifest: DataOtaManifest, payload: File): File? {
        if (!payload.isFile || payload.length() != manifest.payloadBytes) {
            recordRejection("الملف اللي اتنزّل مش موجود أو حجمه مش مطابق.")
            return null
        }
        val actual = sha256Of(payload)
        if (!actual.equals(manifest.payloadSha256, ignoreCase = true)) {
            recordRejection("بصمة الملف مش مطابقة للمعلن.")
            payload.delete()
            return null
        }
        val target = File(stagingDir, manifest.payloadSha256).apply { mkdirs() }
        val stored = File(target, "payload.bin")
        val copied = runCatching { payload.copyTo(stored, overwrite = true) }.isSuccess
        if (!copied) {
            recordRejection("مش قادر أحفظ الحزمة على الجهاز.")
            return null
        }
        File(target, "files.txt").writeText(
            manifest.files.joinToString("\n") { "${it.path} ${it.sha256} ${it.bytes}" },
        )
        recordPending(manifest)
        return target
    }

    fun status(): DataOtaStatus {
        val lines = runCatching { statusFile.readLines() }.getOrDefault(emptyList())
        fun value(key: String): String? = lines.firstOrNull { it.startsWith("$key=") }?.substringAfter("=")
        return DataOtaStatus(
            stagedSha256 = value("stagedSha256"),
            stagedFileCount = value("stagedFiles")?.toIntOrNull() ?: 0,
            appliedNote = value("appliedNote"),
            appliedSha256 = value("appliedSha"),
            lastRejection = value("lastRejection"),
        )
    }

    private fun recordPending(manifest: DataOtaManifest) {
        root.mkdirs()
        statusFile.writeText(
            buildString {
                appendLine("stagedSha256=${manifest.payloadSha256}")
                appendLine("stagedFiles=${manifest.files.size}")
            },
        )
    }

    private fun recordRejection(reason: String) {
        root.mkdirs()
        val previous = runCatching { statusFile.readText() }.getOrDefault("")
        statusFile.writeText(previous + "lastRejection=$reason\n")
    }

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
