package com.sayofa.assistant.dataota

/**
 * تسلسل حزم البيانات: رقم واحد بيتزايد مع كل حزمة، عشان الرجوع ما يسمحش بإعادة تطبيق حزمة
 * قديمة بعد ما واحدة أحدث اتطبقت.
 *
 * فيه رقمين مش رقم واحد: `appliedSeq` هو اللي شغال دلوقتي (بيرجع مع الرجوع)، و`highestAcceptedSeq`
 * هو أعلى رقم اتقبل مرة واحدة على الأقل و**بينقصش أبدًا**. القبول بيتقرر من التاني، عشان الرجوع
 * ما يفتحش باب إعادة تطبيق الحزمة اللي فشلت.
 */
object DataOtaSequence {

    sealed interface Decision {
        data object Apply : Decision
        data class Refuse(val reason: String) : Decision
    }

    fun decide(manifestSeq: Long?, highestAcceptedSeq: Long?): Decision {
        if (manifestSeq == null) return Decision.Apply
        if (highestAcceptedSeq == null) return Decision.Apply
        if (manifestSeq > highestAcceptedSeq) return Decision.Apply
        if (manifestSeq == highestAcceptedSeq) {
            return Decision.Refuse("الحزمة رقم $manifestSeq اتقبلت قبل كده. أي تصحيح لازم ياخد رقم أعلى.")
        }
        return Decision.Refuse("الحزمة رقم $manifestSeq أقدم من أعلى حزمة اتقبلت ($highestAcceptedSeq)، فمش هرجع لورا.")
    }

    /** أعلى رقم اتقبل — بينقصش أبدًا، حتى بعد رجوع. */
    fun nextHighest(previous: Long?, accepted: Long?): Long? = when {
        accepted == null -> previous
        previous == null -> accepted
        accepted > previous -> accepted
        else -> previous
    }
}
