package com.sayofa.assistant

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * The two system switches that decide whether «يا سيوفة» keeps listening once the screen goes off.
 *
 * This reads the real state instead of showing a generic tip: on MIUI (Redmi and other Xiaomi phones) the
 * battery saver and the autostart switch both silently kill a background microphone service, and the user
 * sees only that the wake word "stopped working".
 */
object KeepAlive {

    /** True on MIUI/HyperOS, where the autostart switch exists and matters. */
    fun isMiui(): Boolean = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java)
        val version = (get.invoke(null, "ro.miui.ui.version.name") as? String).orEmpty()
        version.isNotBlank()
    }.getOrDefault(false)

    /** Battery optimisation exemption: false means the system may freeze Sayofa in the background. */
    fun batteryExempt(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }.getOrDefault(true)

    /**
     * MIUI's autostart switch, read through the AppOps entry Xiaomi adds ("AUTO_START").
     * true = allowed, false = blocked, null = this phone does not answer, so the app says it does not know.
     */
    fun autostartAllowed(context: Context): Boolean? = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return null
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow("AUTO_START", android.os.Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow("AUTO_START", android.os.Process.myUid(), context.packageName)
        }
        when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> false
            else -> null
        }
    }.getOrNull()

    /** Opens the battery screen for this app. */
    fun openBattery(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .recoverCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
    }

    /** Opens MIUI's autostart list, falling back to this app's info page when the phone has no such screen. */
    fun openAutostart(context: Context) {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"),
        )
        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
