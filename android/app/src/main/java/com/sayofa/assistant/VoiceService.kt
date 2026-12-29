package com.sayofa.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A foreground service of type microphone / mediaProjection so Android lets Sayofa listen and capture while another app is in front. */
class VoiceService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) instance = null
        projectionFgsReady.value = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> {
                AgentService.instance?.endSession("notification")
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONTINUE -> {
                // Tapped "keep listening" in the notch: start listening right away, without opening the app.
                AgentService.instance?.startSession(listenNow = true)
                SessionNotify.post(this, AgentState.LISTENING)
                return START_STICKY
            }
        }
        instance = this
        SessionNotify.channel(this)
        val notification = SessionNotify.build(this, AgentService.instance?.state ?: AgentState.IDLE)
        val wantProjection = intent?.getBooleanExtra(EXTRA_WITH_PROJECTION, false) == true
        val hasMic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        var fgType = 0
        if (hasMic) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (wantProjection) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (fgType == 0) {
            L.i("Sayofa", "voice service not started: neither microphone permission nor screen projection active")
            stopSelf()
            return START_NOT_STICKY
        }
        runCatching { startForeground(1, notification, fgType) }
            .onSuccess {
                projectionFgsReady.value = wantProjection
            }
            .onFailure {
                projectionFgsReady.value = false
                L.i("Sayofa", "voice service failed with type=$fgType (${it.message}); retrying mic-only")
                if (hasMic && wantProjection) {
                    runCatching { startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
                        .onFailure { stopSelf() }
                } else {
                    stopSelf()
                }
            }
        return START_NOT_STICKY
    }

    companion object {
        const val CHANNEL = "session"
        const val ACTION_END = SessionNotify.ACTION_END
        const val ACTION_CONTINUE = SessionNotify.ACTION_CONTINUE
        @Volatile private var instance: VoiceService? = null

        /** Called whenever the session state changes, so the notch line follows what Sayofa is doing. */
        fun updateState(state: AgentState?, detail: String? = null) {
            val ctx = instance ?: return
            SessionNotify.post(ctx, state, detail)
        }
        const val EXTRA_WITH_PROJECTION = "with_projection"
        val projectionFgsReady = MutableStateFlow(false)

        suspend fun awaitProjectionReady(timeoutMs: Long = 2_500L): Boolean {
            if (projectionFgsReady.value) return true
            return withTimeoutOrNull(timeoutMs) { projectionFgsReady.first { it } } == true
        }
    }
}
