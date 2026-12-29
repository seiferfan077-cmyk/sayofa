package com.sayofa.assistant.dataota

/**
 * فحص حمولة الحزمة **قبل** ما تلمس أي مجلد حقيقي: كل ملف معلن لازم يكون موجود بنفس البصمة،
 * ومفيش ملف زيادة مش معلن، ومفيش مسار خطر.
 *
 * الدالة نقية: بتاخد المسارات والبصمات الفعلية وبترجع قرار — فالاختبار بيغطي الزيادة والنقص
 * والتلاعب من غير فك ضغط ولا ملفات.
 */
object DataOtaPayloadCheck {

    const val MAX_FILES = 200
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    sealed interface Result {
        data object Ok : Result
        data class Bad(val reason: String) : Result
    }

    fun isSafeEntry(name: String): Boolean = DataOtaManifestParser.isAllowedPath(name)

    /** [actualSha256] بيرجع بصمة الملف اللي طلع من الأرشيف، أو null لو مش موجود. */
    fun verify(
        expected: List<DataOtaFile>,
        actualSha256: (String) -> String?,
        actualPaths: Set<String>,
    ): Result {
        if (expected.isEmpty()) return Result.Bad("الحزمة مفيهاش ملفات معلنة.")
        if (expected.size > MAX_FILES) return Result.Bad("الحزمة فيها ملفات أكتر من المسموح (${expected.size}).")
        val declared = expected.map { it.path }.toSet()
        val undeclared = actualPaths.filter { it !in declared }
        if (undeclared.isNotEmpty()) {
            return Result.Bad("الحزمة فيها ملف مش معلن: «${undeclared.first()}».")
        }
        for (file in expected) {
            if (!isSafeEntry(file.path)) return Result.Bad("مسار غير آمن في الحزمة: «${file.path}».")
            if (file.bytes > MAX_FILE_BYTES) return Result.Bad("ملف أكبر من المسموح: «${file.path}».")
            val actual = actualSha256(file.path)
                ?: return Result.Bad("ملف معلن مش موجود في الحزمة: «${file.path}».")
            if (!actual.equals(file.sha256, ignoreCase = true)) {
                return Result.Bad("بصمة ملف مش مطابقة: «${file.path}».")
            }
        }
        return Result.Ok
    }
}
