package com.sayofa.assistant.dataota

/**
 * حالة قناة البيانات زي ما تتقال للمستخدم في الإعدادات: آخر تحديث، إيه اللي اتغيّر،
 * وهل فيه حاجة مستنية. الكلام دالة نقية عشان يتختبر، والواجهة بتعرضه زي ما هو.
 */
data class DataOtaStatus(
    val stagedSha256: String? = null,
    val stagedFileCount: Int = 0,
    val appliedNote: String? = null,
    /** بصمة آخر حزمة اتطبقت فعلًا. */
    val appliedSha256: String? = null,
    /** رقم آخر حزمة متطبقة فعلًا — بعد أي رجوع بيرجع لرقم النسخة اللي رجع لها. */
    val appliedSeq: Long? = null,
    /** أعلى رقم حزمة اتقبل — ما ينقصش أبدًا، ولا الرجوع بيلمسه. */
    val highestAcceptedSeq: Long? = null,
    val lastRejection: String? = null,
) {
    /** فيه حاجة مستنية التطبيق؟ */
    val pending: Boolean get() = stagedSha256 != null

    fun summary(): String = when {
        pending && stagedFileCount > 0 ->
            "فيه تحديث بيانات مستني: $stagedFileCount ملف. هيتطبّق في المرة الجاية اللي التطبيق يفتح فيها."
        lastRejection != null -> "آخر محاولة تحديث اترفضت: $lastRejection"
        appliedNote != null -> "آخر تحديث بيانات: $appliedNote"
        else -> "مفيش تحديث بيانات لسه. التطبيق شغال باللي جوه النسخة."
    }
}
