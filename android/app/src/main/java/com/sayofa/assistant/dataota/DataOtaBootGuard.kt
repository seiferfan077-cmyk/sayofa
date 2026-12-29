package com.sayofa.assistant.dataota

import android.content.Context
import java.io.File

/**
 * علامة نجاح الإقلاع: هي اللي بتخلي الرجوع **تلقائي** مش يدوي.
 *
 * بعد أي تطبيق حزمة بيانات بنكتب «فيه حزمة مستنية تتأكد». أول إقلاع بعدها بيعدّ محاولة واحدة
 * ويستنى التطبيق يوصل لواجهة شغالة (MainActivity) عشان يعلّمها ناجحة. ولو التطبيق وقع قبل
 * العلامة، الإقلاع اللي بعده بيشوف المحاولة عدّت من غير تأكيد ويرجع لآخر نسخة شغالة على طول.
 */
class DataOtaBootGuard(context: Context) {

    private val appContext = context.applicationContext
    private val file = File(File(appContext.filesDir, "dataota").apply { mkdirs() }, "boot.txt")

    enum class Action { NONE, FIRST_ATTEMPT, ROLLBACK }

    /** قرار نقي عشان يتختبر من غير جهاز. */
    object Rule {
        fun decide(pending: Boolean, attempts: Int): Action = when {
            !pending -> Action.NONE
            attempts <= 0 -> Action.FIRST_ATTEMPT
            else -> Action.ROLLBACK
        }
    }

    sealed interface Outcome {
        data object None : Outcome
        data object WaitingForConfirm : Outcome
        data class RolledBack(val sha: String?) : Outcome
    }

    /** بعد تطبيق حزمة: بنسجّل إن فيه حزمة مستنية تأكيد. */
    fun markPending(sha256: String) {
        write(pending = true, attempts = 0, sha = sha256)
    }

    /** أول حاجة في الإقلاع: بيرجع اللي حصل، ولو رجع بيرجّع الحزمة فعليًا. */
    fun onAppStart(): Outcome {
        val state = read()
        return when (Rule.decide(state.pending, state.attempts)) {
            Action.NONE -> Outcome.None
            Action.FIRST_ATTEMPT -> {
                write(pending = true, attempts = 1, sha = state.sha)
                Outcome.WaitingForConfirm
            }
            Action.ROLLBACK -> {
                val rolled = runCatching { DataOtaApplier(appContext).rollback() }.getOrDefault(false)
                write(pending = false, attempts = 0, sha = null)
                Outcome.RolledBack(if (rolled) state.sha else null)
            }
        }
    }

    /** التطبيق وصل لواجهة شغالة: الحزمة ناجحة. */
    fun confirm() {
        val state = read()
        if (!state.pending) return
        write(pending = false, attempts = 0, sha = state.sha)
    }

    private data class State(val pending: Boolean, val attempts: Int, val sha: String?)

    private fun read(): State {
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        fun value(key: String): String? = lines.firstOrNull { it.startsWith("$key=") }?.substringAfter("=")
        return State(
            pending = value("pending") == "1",
            attempts = value("attempts")?.toIntOrNull() ?: 0,
            sha = value("sha"),
        )
    }

    private fun write(pending: Boolean, attempts: Int, sha: String?) {
        runCatching {
            file.writeText(
                buildString {
                    appendLine("pending=${if (pending) 1 else 0}")
                    appendLine("attempts=$attempts")
                    appendLine("sha=${sha.orEmpty()}")
                },
            )
        }
    }
}
