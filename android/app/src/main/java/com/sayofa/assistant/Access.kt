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
 * service was off. The switch itself is what matters, so it is read from the system.
 */
object Access {
    fun component(ctx: Context) = ComponentName(ctx, AgentService::class.java)

    /** True when this package's service appears in the system's enabled list. Pure enough to test. */
    fun listedIn(raw: String?, packageName: String, className: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val full = "$packageName/$className"
        val short = "$packageName/.${className.substringAfterLast('.')}"
        return raw.split(':').map { it.trim() }.any { it.equals(full, true) || it.equals(short, true) }
    }

    /** Switched on in the system settings, connected to this process or not. */
    fun isEnabled(ctx: Context): Boolean {
        val cmp = component(ctx)
        val raw = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        if (listedIn(raw, cmp.packageName, cmp.className)) return true
        // Some builds keep the list elsewhere; the manager's own answer covers that.
        return runCatching {
            val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { it.resolveInfo.serviceInfo.packageName == cmp.packageName } == true
        }.getOrDefault(false)
    }

    /** For the UI: on in the settings, or already connected in this process. */
    fun usable(ctx: Context): Boolean = isEnabled(ctx) || AgentService.instance != null
}
