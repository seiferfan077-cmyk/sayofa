package com.sayofa.assistant

/**
 * Where a task should run, and what to do when a step fails there.
 *
 * One place decides the environment instead of the loop guessing: the phone's screen, the browser on the phone, or
 * a browser on a server when the user has a key for one. The decision is a pure function so it can be argued with
 * and tested, and the loop keeps working exactly as it does when the answer is the phone.
 */
enum class TaskEnvironment(val id: String) {
    PHONE("phone"),
    WEB_LOCAL("web-local"),
    WEB_CLOUD("web-cloud");

    val isWeb: Boolean get() = this != PHONE
}

/** What a failure means for the plan: try the same place differently, move, or stop and say why. */
enum class Replan { RETRY_SAME, SWITCH_ENVIRONMENT, STOP }

/** A goal, the place it will run, and the phases the agent intends to go through there. */
class TaskPlan(
    val goal: String,
    val environment: TaskEnvironment,
    val phases: List<String>,
    val reason: String,
    val refusal: String = "",
) {
    val allowed: Boolean get() = refusal.isEmpty()

    fun summary(): String = buildString {
        append(environment.id).append(": ").append(reason)
        if (phases.isNotEmpty()) append(" | ").append(phases.joinToString(" → "))
    }
}

object Orchestrator {

    /** Words that mean the work happens on a web page. */
    private val webWords = listOf(
        "موقع", "مواقع", "ابحث", "بحث", "لينك", "رابط", "صفحه", "صفحة", "ويب", "انترنت", "إنترنت",
        "سعر", "أسعار", "اسعار", "أرخص", "ارخص", "قارن", "مقارنه", "مقارنة", "خبر", "أخبار", "اخبار",
        "احجز", "حجز", "تذاكر", "طلب", "اطلب", "شحن", "تتبع", "تراك", "ايميل", "إيميل", "form", "استماره",
        "web", "website", "search", "google", "youtube", "amazon", "price", "cheapest", "compare",
        "news", "book", "order", "track", "link", "url", "browser", "online",
    )

    /** Words that mean the work happens inside an app on the phone. */
    private val phoneWords = listOf(
        "افتح", "تطبيق", "واتساب", "رساله", "رسالة", "اتصل", "كلم", "اعدادات", "إعدادات", "شاشه", "شاشة",
        "زر", "اضغط", "صوره", "صورة", "سكرين", "كاميرا", "فيديو", "صوت", "ميكروفون", "منبه", "تنبيه",
        "whatsapp", "message", "call", "settings", "screen", "tap", "screenshot", "camera", "alarm",
        "open", "app", "apps",
    )

    /** The one thing the agent never does, whatever environment it picks. */
    private val bannedWords = listOf("بنك", "البنك", "تحويل فلوس", "فيزا", "كارت", "بطاقه", "بطاقة", "bank", "iban", "credit card")

    /**
     * Picks where the task runs. A web task goes to the cloud when the user has a key for a cloud browser, because
     * the page then keeps working if the app is closed; without a key it runs in the phone's own browser.
     */
    fun chooseEnvironment(goal: String, hasCloudKey: Boolean): TaskEnvironment {
        val text = Words.norm(goal)
        // A named site or a link is a browser job even when the sentence also says "open".
        val explicitWeb = Regex("https?://|www\\.|[a-z0-9-]+\\.(com|net|org|io|eg|dev|app)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(goal) || "موقع" in text || "website" in text || "لينك" in text || "رابط" in text
        if (explicitWeb && "واتساب" !in text && "whatsapp" !in text) {
            return if (hasCloudKey) TaskEnvironment.WEB_CLOUD else TaskEnvironment.WEB_LOCAL
        }
        val web = webWords.count { Words.norm(it) in text }
        val phone = phoneWords.count { Words.norm(it) in text }
        // A request that names an app to open stays on the phone: "افتح يوتيوب وابحث" is the phone agent's job even
        // though "search" sounds like the web. Only a request with no phone side at all goes to a browser.
        return when {
            web > 0 && phone == 0 -> if (hasCloudKey) TaskEnvironment.WEB_CLOUD else TaskEnvironment.WEB_LOCAL
            else -> TaskEnvironment.PHONE
        }
    }

    /** The phases the agent will go through, said in the user's words rather than the model's. */
    fun phases(environment: TaskEnvironment, arabic: Boolean): List<String> = when (environment) {
        TaskEnvironment.PHONE -> if (arabic)
            listOf("أفهم الطلب", "أفتح التطبيق", "أقرا الشاشة", "أنفّذ الخطوة", "أتحقق من النتيجة")
        else
            listOf("understand", "open the app", "read the screen", "act", "verify")
        TaskEnvironment.WEB_LOCAL, TaskEnvironment.WEB_CLOUD -> if (arabic)
            listOf("أفهم الطلب", "أفتح الصفحة", "أقرا الصفحة", "أنفّذ الخطوات", "أتحقق وأجمّع النتيجة")
        else
            listOf("understand", "open the page", "read the page", "act", "verify and collect")
    }

    /** Builds the plan for a request, including a refusal when the request is one the agent must not run. */
    fun plan(goal: String, hasCloudKey: Boolean, arabic: Boolean): TaskPlan {
        val text = Words.norm(goal)
        val banned = bannedWords.firstOrNull { Words.norm(it) in text }
        if (banned != null) {
            return TaskPlan(
                goal = goal,
                environment = TaskEnvironment.PHONE,
                phases = emptyList(),
                reason = if (arabic) "طلب بنكي" else "a banking request",
                refusal = if (arabic) "مش بعمل حاجة في البنوك ولا بلمس بيانات دفع." else "I do not act in banks or touch payment data.",
            )
        }
        val env = chooseEnvironment(goal, hasCloudKey)
        val reason = when (env) {
            TaskEnvironment.WEB_CLOUD -> if (arabic) "المهمة على الإنترنت، وفيه مفتاح متصفح سحابي" else "an online task and a cloud browser key is set"
            TaskEnvironment.WEB_LOCAL -> if (arabic) "المهمة على الإنترنت، من غير مفتاح سحابي" else "an online task, no cloud key"
            TaskEnvironment.PHONE -> if (arabic) "المهمة على شاشة التليفون" else "the task is on the phone's screen"
        }
        return TaskPlan(goal, env, phases(env, arabic), reason)
    }

    /**
     * What to do after a step failed. One retry in the same place with a different approach, then a move to the other
     * browser when one exists, then stop: an endless retry loop is worse than a clear stop.
     */
    fun afterFailure(environment: TaskEnvironment, attempts: Int, otherBrowserAvailable: Boolean): Replan = when {
        attempts <= 0 -> Replan.RETRY_SAME
        attempts == 1 -> Replan.RETRY_SAME
        attempts == 2 && environment.isWeb && otherBrowserAvailable -> Replan.SWITCH_ENVIRONMENT
        else -> Replan.STOP
    }

    /** The environment to move to, when a failure asks for a move. */
    fun alternativeTo(environment: TaskEnvironment, hasCloudKey: Boolean): TaskEnvironment? = when (environment) {
        TaskEnvironment.WEB_LOCAL -> if (hasCloudKey) TaskEnvironment.WEB_CLOUD else null
        TaskEnvironment.WEB_CLOUD -> TaskEnvironment.WEB_LOCAL
        TaskEnvironment.PHONE -> null
    }
}
