package com.sayofa.assistant

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: start listening immediately or end the session from anywhere. */
class StartTile : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        val svc = AgentService.instance
        if (svc == null) {
            // The accessibility service is not connected yet, so the app is the only way in. It opens with
            // the session already asked for, so the tap still ends with Sayofa listening.
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_START_SESSION, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
            return
        }
        if (svc.sessionOn) svc.endSession("tile") else svc.startSession(listenNow = true)
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val res = Strings.of(this, Prefs(this))
        val on = AgentService.instance?.sessionOn == true
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when {
            AgentService.instance == null -> res.getString(R.string.tile_set_up)
            on -> res.getString(R.string.tile_active)
            else -> res.getString(R.string.tile_tap_to_talk)
        }
        // The tile mark can come from the signed data bundle, so a new one needs no APK.
        ChannelImages.tileIcon(this)?.let { bitmap ->
            runCatching { tile.icon = Icon.createWithBitmap(bitmap) }
        }
        tile.updateTile()
    }
}
