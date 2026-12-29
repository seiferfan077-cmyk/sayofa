package com.sayofa.assistant.dataota

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * تطبيق حزمة بيانات متحققة، مع رجوع لآخر نسخة شغالة.
 *
 * القواعد:
 * - التطبيق بيتبني في مجلد جانب (`live.next`) وبيتحقق منه ملف ملف **قبل** أي تبديل.
 * - التبديل بـ`rename`: إما النسخة القديمة كاملة أو الجديدة كاملة — مفيش نص-نص.
 * - قبل التبديل، النسخة الشغالة بتتنقل لـ`lkg` (آخر نسخة شغالة) — مش بتتمسح.
 * - أي فشل: `live.next` بيتشال والنسخة الشغالة زي ما هي.
 * - الرجوع بيرجّع `lkg` مكان `live` لو الجديد طلع بايظ.
 * - **مش بيلمس** الشات ولا المفاتيح ولا الإعدادات: كله جوه مجلد `dataota` بس.
 */
class DataOtaApplier(context: Context) {

    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "dataota").apply { mkdirs() }
    private val live = liveDir(appContext)
    private val lkg = File(root, "lkg")
    private val statusFile = File(root, "status.txt")
    /** هوية آخر نسخة سليمة (رقمها وبصمتها) عشان الرجوع يكتب الحقيقة مش بتاعة اللي فشل. */
    private val lkgFile = File(root, "lkg.txt")

    sealed interface Result {
        data object Applied : Result
        data class Refused(val reason: String) : Result
    }

    fun apply(stagedDir: File, manifest: DataOtaManifest): Result {
        val payload = File(stagedDir, "payload.bin")
        if (!payload.isFile) return refuse("مفيش حزمة مخزّنة أطبقها.")
        val next = File(root, "live.next")
        next.deleteRecursively()
        next.mkdirs()
        val extracted = runCatching { extract(payload, next) }.getOrElse { error ->
            next.deleteRecursively()
            return refuse("فك الحزمة فشل: ${error.javaClass.simpleName}")
        }
        val check = DataOtaPayloadCheck.verify(
            expected = manifest.files,
            actualSha256 = { path -> File(next, path).takeIf { it.isFile }?.let(::sha256Of) },
            actualPaths = extracted,
        )
        if (check is DataOtaPayloadCheck.Result.Bad) {
            next.deleteRecursively()
            return refuse(check.reason)
        }
        if (live.isDirectory) {
            rememberLastGood()
            lkg.deleteRecursively()
            if (!live.renameTo(lkg)) {
                next.deleteRecursively()
                return refuse("مش قادر أحتفظ بالنسخة الشغالة قبل التبديل، فوقفت من غير ما أطبّق.")
            }
        }
        if (!next.renameTo(live)) {
            if (lkg.isDirectory && !live.exists()) lkg.renameTo(live)
            next.deleteRecursively()
            return refuse("التبديل فشل، والنسخة القديمة رجعت مكانها.")
        }
        recordApplied(manifest)
        return Result.Applied
    }

    /** رجوع لآخر نسخة شغالة. بيرجع true لو رجع فعلًا. */
    fun rollback(): Boolean {
        if (!lkg.isDirectory) return false
        val broken = File(root, "live.broken")
        broken.deleteRecursively()
        if (live.isDirectory && !live.renameTo(broken)) return false
        if (!lkg.renameTo(live)) {
            if (broken.isDirectory) broken.renameTo(live)
            return false
        }
        broken.deleteRecursively()
        recordRollback()
        return true
    }

    fun status(): DataOtaStatus {
        val lines = runCatching { statusFile.readLines() }.getOrDefault(emptyList())
        fun value(key: String): String? = lines.firstOrNull { it.startsWith("$key=") }?.substringAfter("=")
        return DataOtaStatus(
            stagedSha256 = value("stagedSha256"),
            stagedFileCount = value("stagedFiles")?.toIntOrNull() ?: 0,
            appliedNote = value("appliedNote"),
            appliedSha256 = value("appliedSha"),
            appliedSeq = value("appliedSeq")?.toLongOrNull(),
            highestAcceptedSeq = value("highestSeq")?.toLongOrNull(),
            lastRejection = value("lastRejection"),
        )
    }

    private fun extract(payload: File, target: File): Set<String> {
        val paths = mutableSetOf<String>()
        ZipInputStream(payload.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) continue
                if (!DataOtaPayloadCheck.isSafeEntry(name)) {
                    throw IllegalArgumentException("مسار غير آمن: $name")
                }
                if (paths.size >= DataOtaPayloadCheck.MAX_FILES) {
                    throw IllegalArgumentException("ملفات أكتر من المسموح")
                }
                val out = File(target, name)
                out.parentFile?.mkdirs()
                var written = 0L
                out.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > DataOtaPayloadCheck.MAX_FILE_BYTES) {
                            throw IllegalArgumentException("ملف أكبر من المسموح: $name")
                        }
                        output.write(buffer, 0, read)
                    }
                }
                paths += name
                zip.closeEntry()
            }
        }
        return paths
    }

    private fun recordApplied(manifest: DataOtaManifest) {
        val highest = DataOtaSequence.nextHighest(status().highestAcceptedSeq, manifest.seq)
        statusFile.writeText(
            buildString {
                appendLine("appliedNote=${manifest.note.ifBlank { manifest.issuedAt }}")
                appendLine("appliedSha=${manifest.payloadSha256}")
                manifest.seq?.let { appendLine("appliedSeq=$it") }
                // أعلى رقم اتقبل بينقصش، حتى لو اللي بعده رجعنا منه.
                highest?.let { appendLine("highestSeq=$it") }
            },
        )
    }

    /** بنسجّل هوية النسخة الشغالة قبل ما نستبدلها، عشان الرجوع يكتبها هي مش اللي فشلت. */
    private fun rememberLastGood() {
        val current = status()
        lkgFile.writeText(
            buildString {
                appendLine("sha=${current.appliedSha256.orEmpty()}")
                current.appliedSeq?.let { appendLine("seq=$it") }
            },
        )
    }

    /**
     * مقارنة اللي على القرص فعلًا بالبيان. بترجع أسماء الملفات اللي بصمتها اتغيّرت أو اختفت —
     * القايمة الفاضية معناها النسخة المتطبقة سليمة.
     */
    fun liveMismatches(manifest: DataOtaManifest): List<String> {
        if (!live.isDirectory) return manifest.files.map { it.path }
        return manifest.files.filter { file ->
            val onDisk = File(live, file.path)
            !onDisk.isFile || !sha256Of(onDisk).equals(file.sha256, ignoreCase = true)
        }.map { it.path }
    }

    private fun recordRollback() {
        val lastGood = runCatching { lkgFile.readLines() }.getOrDefault(emptyList())
        fun value(key: String): String? = lastGood.firstOrNull { it.startsWith("$key=") }?.substringAfter("=")
        // الحالة بعد الرجوع لازم تعكس الواقع: اللي شغال دلوقتي هو lkg،
        // وأعلى رقم اتقبل بيفضل زي ما هو عشان الحزمة اللي فشلت ما تتقبلش تاني.
        val highest = status().highestAcceptedSeq
        statusFile.writeText(
            buildString {
                appendLine("lastRejection=رجعت لآخر نسخة شغالة بعد فشل التطبيق.")
                value("sha")?.takeIf(String::isNotBlank)?.let { appendLine("appliedSha=$it") }
                value("seq")?.toLongOrNull()?.let { appendLine("appliedSeq=$it") }
                highest?.let { appendLine("highestSeq=$it") }
            },
        )
    }

    private fun refuse(reason: String): Result {
        val previous = runCatching { statusFile.readText() }.getOrDefault("")
        statusFile.writeText(previous + "lastRejection=$reason\n")
        return Result.Refused(reason)
    }

    companion object {
        /** مجلد النسخة المتطبقة — هو المكان الوحيد اللي بيتقرأ منه بيانات القناة. */
        fun liveDir(context: Context): File =
            File(File(context.applicationContext.filesDir, "dataota"), "live")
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
