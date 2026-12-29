package com.sayofa.assistant.dataota

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * مصدر قناة البيانات: مسارات ثابتة على ريلز `data-v1` في مستودع التحديث نفسه.
 *
 * مفيش سيرفر خارجي، ومفيش عنوان جاي من البيان نفسه: التلات عناوين ثابتة في الكود، والبيان
 * بيتحقق بتوقيع مفتاح التطبيق قبل ما يتقرا أصلًا.
 *
 * الترتيب: تنزيل البيان والتوقيع → تحقق التوقيع → قراءة البيان → تنزيل الحمولة →
 * تحقق كامل (حزمة/نسخة/حجم/بصمة/مسارات) → تخزين → تطبيق → علامة إقلاع.
 */
class DataOtaChannel(context: Context) {

    private val appContext = context.applicationContext
    private val staging = DataOtaStaging(appContext)
    private val applier = DataOtaApplier(appContext)
    private val bootGuard = DataOtaBootGuard(appContext)
    private val workDir = File(appContext.cacheDir, "dataota-dl").apply { mkdirs() }

    sealed interface Result {
        data class Applied(val note: String) : Result
        data object UpToDate : Result
        data class Refused(val reason: String) : Result
    }

    /** بيقرا القناة، يتحقق، وبيطبّق لو فيه جديد. آمن يتنادى كل مرة يفتح فيها التطبيق. */
    fun sync(): Result {
        val manifestFile = File(workDir, "manifest.json")
        val signatureFile = File(workDir, "manifest.sig")
        val payloadFile = File(workDir, "payload.zip")
        if (!download(MANIFEST_URL, manifestFile)) return Result.Refused("مش قادر أنزّل بيان القناة.")
        if (!download(SIGNATURE_URL, signatureFile)) return Result.Refused("مش قادر أنزّل توقيع البيان.")
        val signatureValid = DataOtaSignature.verifyWithAppCertificate(
            context = appContext,
            signedBytes = manifestFile.readBytes(),
            signatureBytes = signatureFile.readBytes(),
        )
        if (!signatureValid) return Result.Refused("توقيع البيان مش صالح بمفتاح سيوفة، فمفيش تطبيق.")
        val manifest = when (val parsed = DataOtaManifestParser.parse(manifestFile.readText())) {
            is DataOtaManifestParser.Outcome.Bad -> return Result.Refused(parsed.reason)
            is DataOtaManifestParser.Outcome.Ok -> parsed.manifest
        }
        val status = applier.status()
        // التسلسل: حزمة أقدم أو بنفس الرقم بتترفض. مفيش استثناء، والتصحيح بياخد رقم جديد.
        when (val seq = DataOtaSequence.decide(manifest.seq, status.highestAcceptedSeq)) {
            is DataOtaSequence.Decision.Refuse -> return Result.Refused(seq.reason)
            DataOtaSequence.Decision.Apply -> Unit
        }
        if (status.appliedSha256 == manifest.payloadSha256 && applier.liveMismatches(manifest).isEmpty()) {
            return Result.UpToDate
        }
        // الملفات على القرص مش مطابقة للبيان: بنعيد التطبيق بدل ما نسيب نسخة بايظة شغالة.
        val repair = if (status.appliedSha256 == manifest.payloadSha256) applier.liveMismatches(manifest) else emptyList()
        if (repair.isNotEmpty()) {
            val repaired = repairLive(manifest)
            return repaired
        }
        if (!download(PAYLOAD_URL, payloadFile)) return Result.Refused("مش قادر أنزّل الحمولة.")
        val decision = DataOtaVerifier.verify(
            manifest = manifest,
            installedPackageName = appContext.packageName,
            installedVersionCode = installedVersionCode(),
            signatureValid = true,
            downloadedBytes = payloadFile.length(),
            actualPayloadSha256 = sha256Of(payloadFile),
        )
        if (decision is DataOtaVerifier.Decision.Reject) return Result.Refused(decision.reason)
        val staged = staging.stage(manifest, payloadFile)
            ?: return Result.Refused("الحزمة اتنزّلت بس مش قادر أخزّنها.")
        return when (val applied = applier.apply(staged, manifest)) {
            is DataOtaApplier.Result.Refused -> Result.Refused(applied.reason)
            DataOtaApplier.Result.Applied -> {
                bootGuard.markPending(manifest.payloadSha256)
                Result.Applied(manifest.note.ifBlank { manifest.issuedAt })
            }
        }
    }

    /**
     * إصلاح ذاتي: الملفات في `live` اتغيّرت بعد التطبيق. بنعيد التطبيق من الحزمة المخزّنة لو
     * موجودة، وإلا بننزّلها تاني. ولو الإصلاح فشل، بنرجع لآخر نسخة سليمة وبنكتب السبب.
     */
    private fun repairLive(manifest: DataOtaManifest): Result {
        val stored = File(File(File(appContext.filesDir, "dataota"), "staging"), manifest.payloadSha256)
        val payload = File(stored, "payload.bin")
        if (!payload.isFile) {
            val fresh = File(workDir, "payload.zip")
            if (!download(PAYLOAD_URL, fresh)) return Result.Refused("ملفات البيانات اتغيّرت ومش قادر أنزّل الحزمة تاني.")
            if (staging.stage(manifest, fresh) == null) return Result.Refused("ملفات البيانات اتغيّرت ومش قادر أخزّن الحزمة.")
        }
        val staged = File(stored, "payload.bin")
        return when (val applied = applier.apply(staged, manifest)) {
            DataOtaApplier.Result.Applied -> {
                bootGuard.markPending(manifest.payloadSha256)
                Result.Applied("أصلحت ملفات البيانات اللي اتغيّرت (${manifest.note.ifBlank { manifest.issuedAt }}).")
            }
            is DataOtaApplier.Result.Refused -> {
                val rolled = applier.rollback()
                Result.Refused(
                    "ملفات البيانات اتغيّرت ومحاولة الإصلاح فشلت (${applied.reason})" +
                        if (rolled) "، ورجعت لآخر نسخة سليمة." else "، ومفيش نسخة سليمة أرجع لها.",
                )
            }
        }
    }

    private fun installedVersionCode(): Long = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }.getOrDefault(0L)

    private fun download(url: String, target: File): Boolean = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            connection.inputStream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            target.length() > 0L
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val BASE = "https://github.com/seiferfan077-cmyk/sayofa-assistant-updates/releases/download/data-v1"
        const val MANIFEST_URL = "$BASE/manifest.json"
        const val SIGNATURE_URL = "$BASE/manifest.sig"
        const val PAYLOAD_URL = "$BASE/payload.zip"
    }
}
