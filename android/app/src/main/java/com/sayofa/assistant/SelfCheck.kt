package com.sayofa.assistant

import android.content.Context
import java.io.File

/**
 * What was wrong, what Sayofa can do about it by itself, and the one line the user reads.
 * The repair is an enum, not free text, so only the safe, in-app fixes can ever run.
 */
data class Diagnosis(
    val id: String,
    val cause: String,
    val repair: Repair = Repair.NONE,
    val note: String = "",
) {
    enum class Repair {
        /** Nothing safe to do without the user. */
        NONE,

        /** Drop a fault that is only about a retry, so the next task starts clean. */
        CLEAR_FAULT,

        /** Re-arm the wake word listener after the service came back. */
        REARM_WAKE,

        /** Keep the newest lines of the phone stores so a full disk cannot keep breaking tasks. */
        TRIM_STORES,

        /** Mark the crash file as handled so it is reported once and not on every start. */
        CLOSE_CRASH,
    }
}

/**
 * Finds what is broken by itself: a crash that was saved, a fault code from the last session, the control
 * state of the phone, and the health of the phone stores. It repairs only what is safe inside the app and
 * never touches the user's data, accounts or money.
 */
object SelfCheck {

    const val MAX_NOTES = 3

    /** The pure part: a crash body, a fault and the control state in, one diagnosis out. */
    fun diagnose(
        crash: String,
        fault: SessionFault?,
        access: Access.State,
        hasCredentials: Boolean,
        batteryExempt: Boolean = true,
    ): Diagnosis {
        if (!hasCredentials) {
            return Diagnosis(
                id = "no-account",
                cause = "مفيش حساب متوصل",
                note = "مفيش حساب ذكاء متوصل، فمش هقدر أنفّذ حاجة. اوصّل حساب من الإعدادات.",
            )
        }
        if (fault != null) {
            return when (fault.code) {
                65 -> Diagnosis(
                    "fault-65",
                    "الحصة خلصت عند " + fault.provider,
                    Diagnosis.Repair.CLEAR_FAULT,
                    "الموديل اللي شغال عليه وصل حدّه. غيّر الموديل من الشاشة الرئيسية وأنا أكمّل.",
                )
                63 -> Diagnosis(
                    "fault-63",
                    "التحكم مقفول",
                    Diagnosis.Repair.NONE,
                    "التحكم مش متاح دلوقتي، مش هقدر ألمس الشاشة. افتح صلاحية سيوفة من إعدادات إمكانية الوصول.",
                )
                61 -> Diagnosis(
                    "fault-61",
                    "مشاركة الشاشة وقفت",
                    Diagnosis.Repair.CLEAR_FAULT,
                    "مشاركة الشاشة اتقفلت. هجرب تاني من غيرها، ولو محتاج أشوف الشاشة هطلبها منك.",
                )
                62 -> Diagnosis(
                    "fault-62",
                    "المايك مش متاح",
                    Diagnosis.Repair.NONE,
                    "مش لاقي المايك. أقدر أشتغل بالكتابة في الشات عادي.",
                )
                60 -> Diagnosis(
                    "fault-60",
                    "الحساب مرفوض",
                    Diagnosis.Repair.CLEAR_FAULT,
                    "الحساب المتوصل مرفوض. محتاج تعيد الدخول من الإعدادات.",
                )
                else -> Diagnosis(
                    "fault-" + fault.code,
                    fault.detail,
                    Diagnosis.Repair.CLEAR_FAULT,
                    "حصلت مشكلة في آخر مهمة، نضّفتها وهجرب تاني.",
                )
            }
        }
        if (access == Access.State.DROPPED) {
            val likely = if (!batteryExempt) {
                " السبب الأغلب إن الموبايل بيقفل التطبيق عشان البطارية — اسمحله يشتغل من غير قيود."
            } else {
                ""
            }
            return Diagnosis(
                id = "access-dropped",
                cause = "النظام فصل التحكم",
                repair = Diagnosis.Repair.REARM_WAKE,
                note = "النظام فصل تحكم سيوفة. لازم تفتح الصلاحية تاني." + likely,
            )
        }
        if (access == Access.State.OFF) {
            // Never switched on: the setup screen is where that belongs. Saying it in the chat every start
            // is nagging, not helping.
            return Diagnosis("access-off", "التحكم مقفول", Diagnosis.Repair.NONE, "")
        }
        val known = classifyCrash(crash)
        if (known != null) return known
        // Healthy means hands off: pruning the crash folder on every start would throw away reports
        // the user may still want, and there is nothing to fix.
        return Diagnosis("healthy", "مفيش مشكلة", Diagnosis.Repair.NONE, "")
    }

    /** A crash body in, the same diagnosis out, or null when the text is not a crash we recognise. */
    private fun classifyCrash(body: String): Diagnosis? {
        if (body.isBlank()) return null
        val lower = body.lowercase()
        return when {
            "outofmemoryerror" in lower -> Diagnosis(
                "crash-oom",
                "الذاكرة قربت تخلص",
                Diagnosis.Repair.TRIM_STORES,
                "التطبيق كان هيقفل من قلة الذاكرة. نضّفت أقدم السجلات، جرّب تاني.",
            )
            "securityexception" in lower && "permission" in lower -> Diagnosis(
                "crash-permission",
                "صلاحية اتسحبت",
                Diagnosis.Repair.CLOSE_CRASH,
                "النظام سحب صلاحية من التطبيق وكان هيعمل كراش. سجّلتها وقفلتها.",
            )
            "network" in lower || "unknownhost" in lower || "sockettimeout" in lower -> Diagnosis(
                "crash-network",
                "الشبكة قطعت",
                Diagnosis.Repair.CLOSE_CRASH,
                "الشبكة قطعت في نص شغل، سجّلتها وهعيد المحاولة في المرة الجاية.",
            )
            "illegalstateexception" in lower || "nullpointerexception" in lower -> Diagnosis(
                "crash-state",
                "حالة غلط في التطبيق",
                Diagnosis.Repair.CLOSE_CRASH,
                "في حالة غلط كانت هتقفل التطبيق، سجّلتها وقفلتها. لو اتكررت هبعتلك التفاصيل.",
            )
            else -> Diagnosis(
                "crash-unknown",
                "كراش مش معروف",
                Diagnosis.Repair.CLOSE_CRASH,
                "حصل كراش، سجّلته ومش هيتكرر الإبلاغ عنه.",
            )
        }
    }

    /**
     * Runs the check on the phone, applies the safe repair and returns the line to show, or null when
     * there is nothing to say. Never throws: a check that fails must not break the app it checks.
     */
    /** A fault older than this belongs to an old session and is not reported as if it just happened. */
    private const val FAULT_MAX_AGE_MS = 30 * 60_000L

    /** The same line is not repeated inside this window: a check on every start must not nag. */
    private const val REPEAT_MS = 6 * 60 * 60_000L

    fun run(ctx: Context, prefs: Prefs, hasCredentials: Boolean): String? = runCatching {
        val crashFile = CrashStore.latest(ctx)
        val crash = CrashStore.read(crashFile)
        val access = Access.state(ctx, prefs.accessSeenOn)
        val fault = AgentService.lastFault?.takeIf { fault ->
            val at = AgentService.lastFaultAt
            at == 0L || System.currentTimeMillis() - at < FAULT_MAX_AGE_MS
        }
        val exempt = runCatching {
            ctx.getSystemService(android.os.PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        }.getOrDefault(true)
        val diagnosis = diagnose(crash, fault, access, hasCredentials, batteryExempt = exempt)

        when (diagnosis.repair) {
            Diagnosis.Repair.CLEAR_FAULT -> AgentService.clearFault()
            Diagnosis.Repair.REARM_WAKE -> {
                // The listener lives on the service's main thread; re-arming it from a worker would race it.
                val svc = AgentService.instance
                if (svc != null) {
                    android.os.Handler(svc.mainLooper).post { runCatching { svc.armWakeIfEnabled() } }
                }
                AgentService.clearFault()
                // Nothing was re-armed when the service is not connected, so the line must not say it was.
                if (svc == null) return@runCatching "النظام فصل تحكم سيوفة (حصل قبل كده في HyperOS). الاستماع مش راجع لوحده — افتح الصلاحية من الإعدادات."
            }
            Diagnosis.Repair.TRIM_STORES -> {
                trimStores(ctx)
                AgentService.clearFault()
            }
            Diagnosis.Repair.CLOSE_CRASH -> {
                closeCrash(crashFile)
                AgentService.clearFault()
            }
            Diagnosis.Repair.NONE -> Unit
        }
        if (diagnosis.repair != Diagnosis.Repair.NONE) closeCrash(crashFile)
        val note = diagnosis.note.takeIf { it.isNotBlank() } ?: return null
        val last = ChatLog.snapshot().lastOrNull()
        if (last != null && !last.user && last.kind == ChatEntry.KIND_NOTE && last.text == note &&
            System.currentTimeMillis() - last.at < REPEAT_MS
        ) {
            return null
        }
        note
    }.getOrNull()

    /** The phone stores are capped already; this drops the crash reports first when the disk is tight. */
    private fun trimStores(ctx: Context) {
        val crashes = CrashStore.list(ctx)
        crashes.drop(3).forEach { runCatching { it.delete() } }
        Facts.load(ctx)
        ChatLog.load(ctx)
        ThinkStore.load(ctx)
    }

    private fun closeCrash(file: File?) {
        if (file == null || !file.exists()) return
        runCatching { file.renameTo(File(file.parentFile, file.name.removeSuffix(".txt") + ".handled")) }
    }
}
