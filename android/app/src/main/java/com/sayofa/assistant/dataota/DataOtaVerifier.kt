package com.sayofa.assistant.dataota

/**
 * قرار قبول/رفض تحديث البيانات. كل رفض له نوع وسبب مكتوب، والقرار دالة نقية عشان يتختبر
 * من غير شبكة ولا ملفات ولا جهاز.
 */
object DataOtaVerifier {

    enum class Rejection {
        BAD_SIGNATURE,
        WRONG_PACKAGE,
        INCOMPATIBLE_VERSION,
        HASH_MISMATCH,
        INCOMPLETE_DOWNLOAD,
        PATH_OUT_OF_SCOPE,
        NOTHING_TO_APPLY,
    }

    sealed interface Decision {
        data class Accept(val manifest: DataOtaManifest) : Decision
        data class Reject(val kind: Rejection, val reason: String) : Decision
    }

    /**
     * التحقق الكامل قبل أي تخزين. [signatureValid] جاي من تحقق حقيقي بمفتاح التطبيق —
     * الدالة دي مش بتفترضه.
     */
    fun verify(
        manifest: DataOtaManifest,
        installedPackageName: String,
        installedVersionCode: Long,
        signatureValid: Boolean,
        downloadedBytes: Long,
        actualPayloadSha256: String?,
    ): Decision {
        if (!signatureValid) {
            return Decision.Reject(
                Rejection.BAD_SIGNATURE,
                "توقيع البيان مش صالح بمفتاح سيوفة، فمفيش أي تطبيق.",
            )
        }
        if (manifest.packageName != installedPackageName) {
            return Decision.Reject(
                Rejection.WRONG_PACKAGE,
                "البيان لحزمة تانية (${manifest.packageName})، والتطبيق المتركّب $installedPackageName.",
            )
        }
        if (installedVersionCode < manifest.minVersionCode || installedVersionCode > manifest.maxVersionCode) {
            return Decision.Reject(
                Rejection.INCOMPATIBLE_VERSION,
                "البيان ده للنسخ ${manifest.minVersionCode}–${manifest.maxVersionCode}، " +
                    "والمتركّب $installedVersionCode. مش هطبّقه.",
            )
        }
        if (downloadedBytes != manifest.payloadBytes) {
            return Decision.Reject(
                Rejection.INCOMPLETE_DOWNLOAD,
                "التنزيل ناقص: $downloadedBytes من ${manifest.payloadBytes} بايت. الناقص مايتطبقش.",
            )
        }
        if (actualPayloadSha256 == null || !actualPayloadSha256.equals(manifest.payloadSha256, ignoreCase = true)) {
            return Decision.Reject(
                Rejection.HASH_MISMATCH,
                "بصمة اللي اتنزّل مش مطابقة للمعلن، فاترفض.",
            )
        }
        if (manifest.files.isEmpty()) {
            return Decision.Reject(Rejection.NOTHING_TO_APPLY, "البيان مفيهوش أي ملف يتطبق.")
        }
        val outOfScope = manifest.files.firstOrNull { !DataOtaManifestParser.isAllowedPath(it.path) }
        if (outOfScope != null) {
            return Decision.Reject(
                Rejection.PATH_OUT_OF_SCOPE,
                "مسار برّا النطاق المسموح: «${outOfScope.path}».",
            )
        }
        return Decision.Accept(manifest)
    }
}
