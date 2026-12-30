package com.sayofa.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * The phone maker's own keep-alive screens.
 *
 * HyperOS and MIUI force-stop an app on events such as the ultra battery saver, and a force-stop strips an
 * accessibility service from the system's enabled list, so the user has to switch it on again. Nothing in the
 * app can prevent that from inside, but it can send the user straight to the two switches that stop it, and
 * straight to the service's own page when it does happen.
 */
object Oem {

    fun isMiui(): Boolean {
        val brand = (Build.BRAND + " " + Build.MANUFACTURER).lowercase()
        return "xiaomi" in brand || "redmi" in brand || "poco" in brand || "miui" in brand
    }

    /** The MIUI/HyperOS autostart screens this phone may have, newest name first. */
    private fun candidates(): List<Intent> = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
        "com.miui.securitycenter" to "com.miui.permcenter.permissions.PermissionsEditorActivity",
    ).map { (pkg, cls) ->
        Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Opens the maker's autostart screen, or the app's own page when there is none. Each candidate is tried
     * with the package manager first, so a phone that has none of them is not sent to a dead screen.
     */
    fun openAutostart(ctx: Context): Boolean {
        if (!isMiui()) return false
        for (intent in candidates()) {
            val known = runCatching { intent.resolveActivity(ctx.packageManager) != null }.getOrDefault(false)
            if (known && runCatching { ctx.startActivity(intent) }.isSuccess) return true
        }
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return false
    }
}
