package com.sayofa.assistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
    /** The settings action that opens one accessibility service's own page (the constant is not in every SDK). */
    private const val ACTION_SERVICE_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"

    fun component(ctx: Context) = ComponentName(ctx, AgentService::class.java)

    /** One entry of the system list, as package and class. MIUI and others write it in several shapes. */
    fun split(entry: String): Pair<String, String> {
        val clean = entry.trim()
        val slash = clean.indexOf('/')
        if (slash < 0) return clean to ""
        return clean.substring(0, slash).trim() to clean.substring(slash + 1).trim()
    }

    /**
     * True when the system's enabled list contains our service.
     *
     * The list is written by the framework with `ComponentName.flattenToShortString()`, so the two forms
     * that really occur are `pkg/.AgentService` (ours: the class lives in the package) and
     * `pkg/com.sayofa.assistant.AgentService` (when the class sits outside the package, as with a debug
     * applicationId suffix). Both are accepted here, together with a bare class name, a class in a
     * subpackage of ours, and an entry that names only the package.
     *
     * No ROM is known to append anything to the component name; the list is the framework's own record of
     * the component. [matchesClass] still accepts a decorated name in our own package (`AgentService$Inner`,
     * `AgentService2`) as a safety net: the package already matched, so it can never reach another app.
     */
    fun listedIn(raw: String?, packageName: String, className: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val simple = className.substringAfterLast('.')
        return raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }.any { entry ->
            val (pkg, cls) = split(entry)
            if (!pkg.equals(packageName, true)) return@any false
            matchesClass(cls, className, simple)
        }
    }

    /**
     * The class part of one entry, against ours. Only ever called after the package matched, so every shape
     * accepted here is a name inside our own app.
     */
    private fun matchesClass(cls: String, className: String, simple: String): Boolean {
        if (cls.isEmpty()) return true                                  // the entry names only the package
        if (cls.equals(className, true)) return true                    // pkg/com.sayofa.assistant.AgentService
        if (cls.equals(".$simple", true)) return true                   // pkg/.AgentService (flattenToShortString)
        if (cls.equals(simple, true)) return true                       // pkg/AgentService
        val last = cls.substringAfterLast('.')
        if (last.equals(simple, true)) return true                      // pkg/com.sayofa.assistant.core.AgentService
        // A decorated name in our own package: AgentService$Inner, AgentService2. A letter after the name
        // (AgentServiceX) is a different class and is not ours.
        return last.length > simple.length && last.startsWith(simple, ignoreCase = true) &&
            (last[simple.length] == '$' || last[simple.length].isDigit())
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
    /**
     * The settings screen for this service alone, with the switch right there. The full accessibility list
     * makes the user hunt for the entry, and a phone that dropped it looks empty. Falls back to the list with
     * the entry highlighted on older Androids.
     */
    fun settingsIntent(ctx: Context): Intent {
        val cmp = component(ctx)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val direct = Intent(ACTION_SERVICE_DETAILS)
                .putExtra(Intent.EXTRA_COMPONENT_NAME, cmp.flattenToString())
            if (direct.resolveActivity(ctx.packageManager) != null) return direct
        }
        val entry = cmp.flattenToString()
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", entry)
            putExtra(":settings:show_fragment_args", android.os.Bundle().apply {
                putString(":settings:fragment_args_key", entry)
            })
        }
    }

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
