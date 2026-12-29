package com.sayofa.assistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * Whether Sayofa's accessibility service is switched on.
 *
 * The app used to answer this from `AgentService.instance != null`, which is only true once the system has
 * connected the service to this process. Right after the app opens, or after the system reclaims the service,
 * that is false while the switch in the settings screen is clearly on, and the app then told the user the
 * service was off. The switch is what matters, so it is read from the system, and the answer is written out
 * in the settings screen so a phone that stores it differently can be diagnosed instead of guessed.
 */
object Access {
    fun component(ctx: Context) = ComponentName(ctx, AgentService::class.java)

    /** One entry of the system list, as package and class. MIUI and others write it in several shapes. */
    fun split(entry: String): Pair<String, String> {
        val clean = entry.trim()
        val slash = clean.indexOf('/')
        if (slash < 0) return clean to ""
        return clean.substring(0, slash).trim() to clean.substring(slash + 1).trim()
    }

    /**
     * True when the system's enabled list contains our service. Accepts the full class, the short `.Name`
     * form, a class name that ends with ours (some ROMs append a suffix), and an entry that names only the
     * package. Anything else, including another app's service, does not match.
     */
    fun listedIn(raw: String?, packageName: String, className: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val simple = className.substringAfterLast('.')
        return raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }.any { entry ->
            val (pkg, cls) = split(entry)
            if (!pkg.equals(packageName, true)) return@any false
            cls.isEmpty() || cls.equals(className, true) || cls.equals(".$simple", true) ||
                cls.endsWith(".$simple", true) || cls.equals(simple, true)
        }
    }

    private fun rawList(ctx: Context): String? = runCatching {
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    }.getOrNull()

    /** The system's own answer, which is the most reliable one when it has anything to say. */
    fun managerListed(ctx: Context): Boolean = runCatching {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == ctx.packageName }
    }.getOrDefault(false)

    /** Switched on in the system settings, connected to this process or not. */
    fun isEnabled(ctx: Context): Boolean {
        val cmp = component(ctx)
        return listedIn(rawList(ctx), cmp.packageName, cmp.className) || managerListed(ctx)
    }

    /** For the UI: on in the settings, or already connected in this process. */
    fun usable(ctx: Context): Boolean = isEnabled(ctx) || AgentService.instance != null

    /** What the app can honestly say about the service right now. */
    enum class State {
        /** Switched on, or already connected: the wake word can run. */
        ON,

        /**
         * It was on before and the system no longer lists it. HyperOS and MIUI force-stop accessibility apps
         * on events such as the ultra battery saver, and a force-stop strips the permission, so the list loses
         * the service while the settings screen can still show the switch on.
         */
        DROPPED,

        /** Never seen on, or switched off by the user. */
        OFF,
    }

    fun state(ctx: Context, seenOn: Boolean): State = when {
        usable(ctx) -> State.ON
        seenOn -> State.DROPPED
        else -> State.OFF
    }

    /**
     * One line for the settings screen that says exactly what the system answered, so a phone that reports
     * the switch differently can be seen instead of guessed at.
     */
    fun diagnosticLine(ctx: Context): String {
        val cmp = component(ctx)
        val raw = rawList(ctx)
        val listed = listedIn(raw, cmp.packageName, cmp.className)
        val manager = managerListed(ctx)
        val connected = AgentService.instance != null
        return buildString {
            append("تشخيص إمكانية الوصول: ")
            append(if (listed || manager || connected) "مفعّلة" else "مش لاقيها مفعّلة")
            append(" · القايمة: ")
            append(if (raw.isNullOrBlank()) "(فاضية)" else raw)
            append(" · مطابقة الاسم: ")
            append(if (listed) "أيوه" else "لأ")
            append(" · مدير إمكانية الوصول: ")
            append(if (manager) "أيوه" else "لأ")
            append(" · متصلة دلوقتي: ")
            append(if (connected) "أيوه" else "لأ")
            append(" · المطلوب: ")
            append("${cmp.packageName}/${cmp.className}")
        }
    }
}
