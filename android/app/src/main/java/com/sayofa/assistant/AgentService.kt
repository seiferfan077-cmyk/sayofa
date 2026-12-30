package com.sayofa.assistant

import androidx.annotation.RequiresApi
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Core Accessibility Service owning the session:
 * - Android 13+ onCreateInputMethod() for reliable AccessibilityInputConnection typing
 * - Hardware Volume-Down Walkie-Talkie PTT & double-press Emergency Stop (onKeyEvent)
 * - Instant touch takeover (TYPE_TOUCH_INTERACTION_START)
 * - Teach-by-Showing live Accessibility recorder
 * - Auto-resume after vivo pauses Accessibility in Settings
 */
class AgentService : AccessibilityService(), Voice.Listener {
    lateinit var prefs: Prefs
    lateinit var memory: Memory
    lateinit var screen: Screen
    lateinit var executor: Executor
    lateinit var overlay: Overlay

    /** What the session is doing right now, for the notch line and the tile. */
    val state: AgentState get() = if (::overlay.isInitialized) overlay.state else AgentState.IDLE
    lateinit var voice: Voice
    lateinit var wake: WakeWord
    lateinit var agent: Agent
    lateinit var apps: Apps
    lateinit var projectionStream: MediaProjectionStream
    private val uncaught = CoroutineExceptionHandler { _, e -> L.w(TAG, "uncaught service coroutine error: ${e.message ?: e.javaClass.simpleName}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + uncaught)
    private var wakeRetries = 0
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile var lastEventAt = 0L
    @Volatile var windowSerial = 0
    @Volatile var contentSerial = 0
    @Volatile var ownTouchUntil = 0L
    @Volatile var micHealthy = true
    @Volatile var voiceSessionActive = false
    @Volatile var editorBinding: EditorBinding? = null
    @Volatile var pendingProjectionIntent: Intent? = null
    private var treeRefreshJob: kotlinx.coroutines.Job? = null
    private var screenOffRegistered = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // In wake mode the screen going off must not stop the keyword listener: staying awake for
            // «يا سيوفة» while the phone is in a pocket is the whole point. Live mode still ends.
            if (sessionOn && prefs.micMode != "wake") endSession("screen locked")
        }
    }
    private var sessionId = 0L
    var sessionOn = false
        private set

    /** Android's own message when it hides an app from a screen share, in the language of the phone. */
    private val hiddenFromShareText: String?
        get() = runCatching {
            val res = android.content.res.Resources.getSystem()
            res.getString(res.getIdentifier("screen_not_shared_sensitive_content", "string", "android"))
        }.getOrNull()

    /** The app below Sayofa's own card and pill. */
    fun frontApp(): String? {
        val root = rootInActiveWindow?.packageName?.toString()
        if (root != null && root != packageName) return root
        return runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }?.root?.packageName?.toString() ?: root
    }

    fun isDeviceInteractiveAndUnlocked(): Boolean {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        return km?.isKeyguardLocked != true && pm?.isInteractive != false
    }

    fun checkExecutionHealth(voiceRequired: Boolean = voiceSessionActive): ExecutionHealthVerdict {
        if (!isDeviceInteractiveAndUnlocked()) {
            return ExecutionHealthVerdict.Paused("screen is locked or off")
        }
        return ExecutionHealthGate.check(
            screenReady = instance != null && (rootInActiveWindow != null || projectionStream.isActive),
            inputReady = instance != null && sessionOn,
            voiceRequired = voiceRequired,
            micHealthy = micHealthy,
        )
    }

    private fun scheduleBackgroundTreeRefresh() {
        if (!sessionOn || !::screen.isInitialized) return
        treeRefreshJob?.cancel()
        treeRefreshJob = scope.launch(Dispatchers.Default) {
            delay(90)
            screen.refreshCacheInBackground()
        }
    }

    // Volume-Down Walkie-Talkie PTT & Double-Tap Emergency Stop state.
    private var volDownAt = 0L
    private var lastVolPressAt = 0L
    private var volPttActive = false

    override fun onServiceConnected() {
        L.init(filesDir)
        prefs = Prefs(this)
        memory = Memory(this)
        screen = Screen(this)
        executor = Executor(this)
        overlay = Overlay(this)
        apps = Apps(this)
        projectionStream = MediaProjectionStream(this)
        voice = Voice(this, prefs, this)
        wake = WakeWord(this) { onWakeWordDetected() }
        agent = Agent(this)
        instance = this
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) {
            registerReceiver(debug, IntentFilter(DEBUG_ACTION), "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
        }
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "Sayofa 10x service connected")
        // The setup sent the user to the Accessibility settings. Bring Sayofa back for the next step.
        // The switch works, so a later visit to the setup needs only the last step of the guide.
        prefs.restrictedStage = 2
        val sentAt = prefs.accessSetupAt
        if (sentAt != 0L) {
            prefs.accessSetupAt = 0L
            if (System.currentTimeMillis() - sentAt < 10 * 60_000L) {
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    ))
                }.onFailure { L.i(TAG, "return to setup failed: ${it.message}") }
            }
        }
        if (prefs.resumeUntil > System.currentTimeMillis()) {
            prefs.resumeUntil = 0
            L.i(TAG, "auto-resuming session after system Settings pause")
            startSession(listenNow = false)
        }
        // After a reboot, or the first time accessibility is switched on, the wake word has to arm itself.
        // Before this, «يا سيوفة» only worked after the user opened the app and started a session by hand.
        val canStartAlone = prefs.hasActiveCredentials &&
            (prefs.provider != "sayofa" || prefs.screenshotConsent)
        val micAllowed = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!sessionOn && prefs.micMode == "wake" && canStartAlone && micAllowed) {
            L.i(TAG, "arming the wake word on service connect")
            startSession(listenNow = false)
        }
    }

    /** Enables Android 13+ direct AccessibilityInputConnection & tracks EditorBinding for tree-less editors (Joyride pattern). */
    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            lastEventAt = SystemClock.uptimeMillis()
            val win = runCatching { windows.firstOrNull { it.isFocused && it.isActive } }.getOrNull()
            val pkg = attribute.packageName
            editorBinding = if (win != null && !pkg.isNullOrBlank()) {
                val cues = listOfNotNull(attribute.hintText, attribute.label, attribute.fieldName)
                    .map { it.toString().trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
                EditorBinding(win.id, pkg, attribute.inputType, cues)
            } else {
                null
            }
            // Moving between two inputs in the same window retires cached screen trees immediately.
            contentSerial++
            if (::screen.isInitialized) screen.invalidateCache()
            if (sessionOn) agent.onScreenMutated()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorBinding = null
            contentSerial++
            if (sessionOn) agent.onScreenMutated()
        }
    }

    /** Volume-Down Walkie-Talkie PTT (hold >220ms) & Double-Tap Emergency Stop (<380ms). */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!sessionOn || !prefs.volumePtt || event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyEvent(event)
        val now = SystemClock.uptimeMillis()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    if (now - lastVolPressAt < 380 && (agent.busy || agent.waiting)) {
                        lastVolPressAt = 0L
                        agent.stopTask(spoken = false)
                        return true
                    }
                    volDownAt = now
                    lastVolPressAt = now
                } else if (!volPttActive && now - volDownAt > 200) {
                    volPttActive = true
                    agent.pttDown()
                    return true
                }
                if (volPttActive) return true
            }
            KeyEvent.ACTION_UP -> {
                if (volPttActive) {
                    volPttActive = false
                    agent.pttUp()
                    return true
                }
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == packageName) return
        lastEventAt = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> agent.userTouched()
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val hidden = hiddenFromShareText
                if (sessionOn && hidden != null && event.className == "android.widget.Toast" && event.text.any { it?.toString() == hidden }) {
                    agent.onHiddenFromShare()
                }
                return
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                windowSerial++
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) {
                    agent.onWindowChanged()
                    scheduleBackgroundTreeRefresh()
                }
                if (memory.isRecording && pkg.isNotEmpty()) {
                    val label = runCatching {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                    memory.recordAppSwitch(pkg, label)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                contentSerial++
                if (sessionOn) {
                    agent.onScreenMutated()
                    scheduleBackgroundTreeRefresh()
                }
            }
            // Android 13 and later report a new input through onStartInput.
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> if (Build.VERSION.SDK_INT < 33) {
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) agent.onScreenMutated()
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (memory.isRecording) {
                    val src = event.source
                    val label = (src?.text ?: src?.contentDescription ?: event.text.firstOrNull())?.toString()?.trim().orEmpty()
                    val vid = src?.viewIdResourceName.orEmpty()
                    val r = Rect().also { src?.getBoundsInScreen(it) }
                    val (w, h) = screen.size()
                    val gx = if (!r.isEmpty && w > 0) (r.centerX() * 1000 / w) else -1
                    val gy = if (!r.isEmpty && h > 0) (r.centerY() * 1000 / h) else -1
                    memory.recordTap(pkg, label, vid, gx, gy)
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (memory.isRecording) {
                    val src = event.source
                    if (src != null && !src.isPassword) {
                        val txt = event.text.firstOrNull()?.toString().orEmpty()
                        val label = (src.hintText ?: src.contentDescription)?.toString().orEmpty()
                        memory.recordText(pkg, label, src.viewIdResourceName.orEmpty(), txt)
                    }
                }
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        // The service going away while it was on means the system dropped it (HyperOS does this after the
        // battery saver or a memory clean). Say so once, with a tap that lands on the switch.
        runCatching { SessionNotify.serviceDropped(this) }
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) runCatching { unregisterReceiver(debug) }
        if (::agent.isInitialized) {
            if (sessionOn) {
                prefs.resumeUntil = System.currentTimeMillis() + RESUME_WINDOW_MS
                Toast.makeText(
                    applicationContext,
                    Strings.of(applicationContext, prefs).getString(R.string.toast_paused_in_settings),
                    Toast.LENGTH_SHORT
                ).show()
            }
            endSession("service destroyed"); agent.shutdown(); voice.release(); wake.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Starts a Sayofa session.
     * In SMART mode (default), mic starts OFF unless [listenNow]=true (e.g. triggered by Assistant/Widget)!
     * When [projectionIntent] is provided, upgrades the foreground service with `mediaProjection` so
     * Sayofa gets 30 FPS hardware WebRTC video and all other providers get ~5 ms GPU screenshots.
     */
    fun startSession(listenNow: Boolean = false, projectionIntent: Intent? = null) {
        if (!prefs.hasActiveCredentials || (prefs.provider == "sayofa" && projectionIntent == null &&
            pendingProjectionIntent == null && !prefs.screenshotConsent)) {
            if (sessionOn) endSession("sharing permission needed")
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
            return
        }
        if (projectionIntent != null) {
            pendingProjectionIntent = projectionIntent
        }
        val withProjection = pendingProjectionIntent != null || projectionStream.isActive
        if (!sessionOn) {
            sessionId++
            sessionOn = true
            lastFault = null
            onStateChanged?.invoke()
            overlay.show()
            if (!screenOffRegistered) {
                runCatching {
                    registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
                    screenOffRegistered = true
                }
            }
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, withProjection)
            runCatching { startForegroundService(vsIntent) }
                .onFailure {
                    L.w(TAG, "foreground service failed: ${it.message}")
                    overlay.agentText(
                        Prompt.problem(this, prefs.languageMode != "en", it.message ?: "foreground service failed"),
                        6000,
                    )
                }
            agent.warm()
            apps.preload()
            TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
            L.i(TAG, "session started (provider=${prefs.provider}, micMode=${prefs.micMode}, projection=$withProjection)")
        } else if (projectionIntent != null) {
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, true)
            runCatching { startForegroundService(vsIntent) }
        }
        // For non-Sayofa providers, start the shared 30 FPS MediaProjection ImageReader stream if granted.
        if (prefs.provider != "sayofa" && pendingProjectionIntent != null && !projectionStream.isActive) {
            val grant = pendingProjectionIntent
            pendingProjectionIntent = null
            if (grant != null) {
                val (w, h) = screen.size()
                val dpi = resources.displayMetrics.densityDpi
                val id = sessionId
                scope.launch {
                    val ready = VoiceService.awaitProjectionReady()
                    if (!sessionOn || sessionId != id || projectionStream.isActive) return@launch
                    val started = ready && projectionStream.start(grant, w, h, dpi) {
                        scope.launch {
                            if (sessionId == id && sessionOn) endSession("screen sharing stopped")
                        }
                    }
                    if (!started) {
                        endSession("screen sharing failed", notice = Strings.of(this@AgentService, prefs).getString(R.string.share_stopped))
                    }
                }
            }
        }
        if ((prefs.provider == "sayofa" && prefs.sayofaSignedIn) ||
            (prefs.provider == "gemini_live" && !prefs.geminiKey.isNullOrBlank()) ||
            (prefs.provider == "openai_realtime" && !prefs.openaiKey.isNullOrBlank())) {
            if (agent.startLiveIfSelected()) {
                if (listenNow) agent.liveClient?.setMicActive(true)
                else if (prefs.micMode == "wake") armWakeIfEnabled()
                return
            }
        }
        when {
            prefs.micMode == "live" -> {
                stopWake()
                voice.start(oneShot = false)
                overlay.state(AgentState.LISTENING)
            }
            prefs.micMode == "type" -> {
                stopWake()
                voice.stop()
                overlay.state(AgentState.IDLE)
                if (listenNow) overlay.showCommandBar()
            }
            listenNow -> {
                stopWake()
                voice.start(oneShot = true)
                overlay.state(AgentState.LISTENING)
            }
            prefs.micMode == "wake" -> {
                voice.stop()
                armWakeIfEnabled()
            }
            else -> {
                stopWake()
                voice.stop()
                overlay.state(AgentState.IDLE)
            }
        }
    }

    /** Call after the provider, the Live model, or the microphone mode changes. It restarts the listening setup. */
    fun applySettings() {
        // A changed key means a new account: the usage counters belong to the old one.
        Usage.syncKeys(prefs)
        if (!sessionOn) return
        if (prefs.provider == "sayofa" && projectionStream.isActive) {
            projectionStream.stop()
        }
        agent.stopLive()
        voice.stop()
        stopWake()
        agent.warm()
        startSession(listenNow = false)
        L.i(TAG, "settings applied (provider=${prefs.provider}, micMode=${prefs.micMode}, live model=${prefs.geminiLiveModel})")
    }

    /** Arms the offline "Hey Jarvis" detector when micMode == "wake" and the mic is otherwise idle. */
    /** Keeps the CPU awake while the keyword listener runs; a sleeping CPU never hears the phrase. */
    private fun holdWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            if (wakeLock?.isHeld == true) return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sayofa:wake-word").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }
        }.onFailure { L.w(TAG, "wake lock failed: ${it.message}") }
    }

    /** Stops the keyword listener and drops the wake lock with it. */
    private fun stopWake() {
        runCatching { wake.stop() }
        releaseWakeLock()
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    /** True while a video is playing and Sayofa is deliberately not listening. */
    @Volatile
    private var videoQuiet = false
    private var videoWatch: kotlinx.coroutines.Job? = null

    fun videoQuietNow(): Boolean = videoQuiet

    /** Watches the screen while a session runs: a playing video silences Sayofa, and it comes back after. */
    private fun watchVideoContext() {
        if (videoWatch?.isActive == true) return
        videoWatch = scope.launch {
            while (sessionOn) {
                delay(1_500)
                val playing = runCatching { screen.videoNow() }.getOrDefault(false)
                if (playing == videoQuiet) continue
                videoQuiet = playing
                if (playing) {
                    if (voice.listening) voice.stop()
                    if (wake.active) wake.stop()
                    if (agent.liveClient?.micStreaming == true) agent.liveClient?.setMicActive(false)
                    overlay.state(AgentState.IDLE)
                    overlay.agentText(getString(R.string.video_quiet_note), 4_000)
                    L.i(TAG, "video context: listening paused")
                } else {
                    agent.liveClient?.setMicActive(true)
                    if (prefs.micMode == "wake") armWakeIfEnabled()
                    else if (prefs.micMode == "live" && sessionOn) voice.start(oneShot = false)
                    L.i(TAG, "video context ended: listening back")
                }
            }
        }
    }

    fun armWakeIfEnabled() {
        if (!sessionOn || prefs.micMode != "wake" || agent.busy || agent.waiting || memory.isRecording || voice.listening) return
        if (agent.liveClient?.micStreaming == true) return
        // Only say the wake word is armed when the spotter actually started. A silent failure here used to leave
        // the pill showing WAKE while nothing was listening at all.
        if (wake.start()) {
            wakeRetries = 0
            holdWakeLock()
            overlay.state(AgentState.WAKE)
        } else {
            overlay.state(AgentState.IDLE)
            overlay.agentText(Prompt.problem(this, prefs.languageMode != "en", wake.status), 6000)
            AgentService.recordFault("WakeWord", wake.status.ifBlank { "wake word did not start" })
            scheduleWakeRetry()
        }
    }

    /** The microphone is often busy for a few seconds after a reboot or a call. Try again instead of staying off. */
    private fun scheduleWakeRetry() {
        if (wakeRetries >= 3) return
        wakeRetries++
        val waitMs = 10_000L * wakeRetries
        L.i(TAG, "wake word will retry in ${waitMs}ms (attempt $wakeRetries)")
        scope.launch {
            delay(waitMs)
            if (sessionOn && prefs.micMode == "wake" && !wake.active && !agent.busy) armWakeIfEnabled()
        }
    }

    private fun onWakeWordDetected() {
        if (!sessionOn || agent.busy || agent.waiting) return
        releaseWakeLock()
        // A short tone so the user knows the phrase landed, before the bubble appears.
        wake.chime()
        if (agent.liveClient != null) {
            agent.liveClient?.setMicActive(true)
            overlay.state(AgentState.LISTENING)
        } else {
            voice.start(oneShot = true)
            overlay.state(AgentState.LISTENING)
        }
    }

    fun startRecordingMacro(name: String) {
        if (!sessionOn) startSession(listenNow = false)
        stopWake()
        voice.stop()
        memory.startRecording(name)
        overlay.state(AgentState.RECORDING)
        overlay.detail(name.take(16))
        overlay.agentText(
            Strings.of(this, prefs).getString(R.string.macro_recording_fmt, name),
            3500
        )
    }

    fun endSession(reason: String = "unknown", notice: String? = null) {
        releaseWakeLock()
        if (reason != "service destroyed") prefs.resumeUntil = 0
        if (!sessionOn) return
        sessionOn = false
        videoQuiet = false
        videoWatch?.cancel()
        videoWatch = null
        onStateChanged?.invoke()
        if (screenOffRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        editorBinding = null
        pendingProjectionIntent = null
        projectionStream.stop()
        memory.stopRecording(save = false)
        agent.stopLive()
        agent.stopTask(spoken = false)
        stopWake()
        voice.stop()
        val showPill = reason == "screen locked" || reason.contains("timed out", ignoreCase = true)
        if (notice != null) {
            overlay.showEndPill(notice, 7_000L)
        } else if (showPill) {
            // The reason is for the user, so it is said in their language, not as the internal code word.
            overlay.showEndPill(endReasonText(reason), 7_000L)
        } else {
            overlay.hide()
        }
        stopService(Intent(this, VoiceService::class.java))
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "session ended ($reason)")
        // A session that ended badly is checked here, while the fault code is still fresh. It runs on its own
        // thread, not on the service scope: the last call is "service destroyed", which cancels that scope.
        val app = applicationContext
        Thread {
            runCatching {
                val note = SelfCheck.run(app, Prefs(app), Prefs(app).hasActiveCredentials)
                if (!note.isNullOrBlank()) {
                    ChatLog.append(app, user = false, text = note, kind = ChatEntry.KIND_NOTE)
                }
            }
        }.start()
    }

    /** The end of a session in the user's language, or the raw reason when there is nothing better to say. */
    private fun endReasonText(reason: String): String {
        val res = Strings.of(this, prefs)
        return when {
            reason == "screen locked" -> res.getString(R.string.session_end_screen_locked)
            reason.contains("timed out", ignoreCase = true) -> res.getString(R.string.quiet_ended)
            else -> reason
        }
    }

    suspend fun awaitIdle(quietMs: Long = 220, maxMs: Long = 1500) {
        val start = SystemClock.uptimeMillis()
        delay(60)
        while (SystemClock.uptimeMillis() - start < maxMs) {
            // Count the quiet time from the action, not from an old event: an old event made this
            // return after 60 ms, before the new screen showed.
            if (SystemClock.uptimeMillis() - maxOf(lastEventAt, start) >= quietMs) return
            delay(35)
        }
    }

    // Voice.Listener
    override fun onSpeechStart() = agent.onSpeechStart()
    override fun onSpeech(text: String, final: Boolean, nearField: Boolean) = agent.onSpeech(text, final, nearField)
    override fun onLevel(rms: Float) { overlay.level(rms) }
    override fun onSpeechEnd() { if (overlay.state == AgentState.HEARING) overlay.state(AgentState.FINISHING) }
    override fun onListening(on: Boolean, followUp: Boolean) {
        if (!sessionOn || agent.busy || agent.waiting || memory.isRecording) return
        if (on) {
            overlay.state(if (followUp) AgentState.FOLLOW_UP else AgentState.LISTENING)
        } else if (prefs.micMode == "wake") {
            armWakeIfEnabled()
        } else {
            overlay.state(AgentState.IDLE)
        }
    }
    override fun onVoiceProblem(message: String) { overlay.agentText(message, 7000) }

    private val debug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val relisten = intent.hasExtra("provider") || intent.hasExtra("mic_mode") || intent.hasExtra("live_model") || intent.hasExtra("openai_realtime_model") || intent.hasExtra("language_mode") || intent.hasExtra("app_language")
            intent.getStringExtra("app_language")?.let { prefs.appLanguage = it }
            intent.getStringExtra("provider")?.let { prefs.provider = it }
            intent.getStringExtra("mic_mode")?.let { prefs.micMode = it }
            intent.getStringExtra("language_mode")?.let { prefs.languageMode = it }
            intent.getStringExtra("live_model")?.let { prefs.geminiLiveModel = it }
            intent.getStringExtra("openai_realtime_model")?.let { prefs.openaiRealtimeModel = it }
            intent.getStringExtra("chatgpt_effort")?.let { prefs.setChatGptEffort(prefs.chatGptModel, it) }
            intent.getStringExtra("while_busy")?.let { prefs.whileBusy = it }
            intent.getStringExtra("live_mic")?.let { prefs.liveMicSource = it }
            intent.getStringExtra("tts_mode")?.let { prefs.ttsMode = it }
            intent.getStringExtra("model")?.let {
                when (prefs.provider) {
                    "deepseek" -> prefs.deepseekModel = it
                    "chatgpt" -> prefs.chatGptModel = it
                    "gemini_flash" -> prefs.geminiFlashModel = it
                    "gemini_live" -> prefs.geminiLiveModel = it
                    "openai_realtime" -> prefs.openaiRealtimeModel = it
                    else -> prefs.claudeModel = it
                }
            }
            intent.getStringExtra("bridge")?.let { prefs.bridgeUrl = it }
            intent.getStringExtra("deepseek_key")?.let { prefs.deepseekKey = it; L.i(TAG, "DeepSeek key saved") }
            intent.getStringExtra("gemini_key")?.let { prefs.geminiKey = it; L.i(TAG, "Gemini key saved") }
            intent.getStringExtra("openai_key")?.let { prefs.openaiKey = it; L.i(TAG, "OpenAI key saved") }
            intent.getStringExtra("languages")?.let { prefs.languages = it }
            intent.getStringExtra("stt")?.let { prefs.sttEngine = it }
            intent.getStringExtra("stt_model")?.let { prefs.sttModel = it }
            intent.getStringExtra("pause_ms")?.toIntOrNull()?.let { prefs.pauseMs = it }
            intent.getStringExtra("effort")?.let { prefs.claudeEffort = it }
            intent.getStringExtra("screenshots")?.let { prefs.screenshots = it }
            if (intent.hasExtra("speak")) prefs.speakReplies = intent.getBooleanExtra("speak", false)
            if (intent.hasExtra("yolo_mode")) prefs.yoloMode = intent.getBooleanExtra("yolo_mode", false)
            if (relisten || intent.hasExtra("yolo_mode")) applySettings()
            when (intent.getStringExtra("session")) {
                "start" -> startSession(listenNow = false)
                "listen" -> startSession(listenNow = true)
                "end" -> endSession("debug", intent.getStringExtra("notice"))
            }
            // Runs one device command, such as: key "backspace". It needs no AI account.
            intent.getStringExtra("cmd")?.let { line ->
                scope.launch {
                    val cmd = Grammar.parse(line)
                    val result = cmd?.let { executor.run(it, screen.tree(forceFresh = true)) }
                    L.i(TAG, "cmd [$line] -> ${result?.let { "${it.ok}: ${it.note}" } ?: "not a command"}")
                }
            }
            // Takes two pictures in a row, because old Android versions limit how often that works.
            if (intent.getBooleanExtra("shots", false)) scope.launch {
                repeat(2) {
                    val t0 = SystemClock.uptimeMillis()
                    val image = screen.captureClean()
                    L.i(TAG, "shot ${it + 1}: ${image?.length ?: 0} chars in ${SystemClock.uptimeMillis() - t0} ms")
                }
            }
            if (intent.getBooleanExtra("dump", false)) scope.launch {
                val t0 = SystemClock.uptimeMillis()
                val obs = screen.tree()
                L.i(TAG, "tree in ${SystemClock.uptimeMillis() - t0} ms, app ${obs.app} (${obs.pkg})\n${obs.describe()}")
            }
            intent.getStringExtra("partial")?.let { agent.onSpeech(it, false, true) }
            intent.getStringExtra("say")?.let { agent.onSpeech(it, true, true) }
            intent.getStringExtra("task")?.let { if (!sessionOn) startSession(listenNow = false); agent.handle(it) }
            if (intent.getBooleanExtra("stop", false)) agent.stopTask(spoken = false)
            // Speech-to-text test without a voice. "stt_pcm" logs the text only. "stt_pcm_run" also runs the request.
            intent.getStringExtra("stt_pcm")?.let { path -> stopWake(); voice.testPcm(java.io.File(path), dry = true) }
            intent.getStringExtra("stt_pcm_next")?.let { path -> voice.testPcmNext(java.io.File(path)) }
            intent.getStringExtra("stt_pcm_run")?.let { path ->
                if (!sessionOn) startSession(listenNow = false)
                stopWake()
                voice.testPcm(java.io.File(path), dry = false)
            }
            intent.getStringExtra("wake_pcm")?.let { path ->
                scope.launch(Dispatchers.IO) { L.i(TAG, "WakeWord PCM test: ${wake.testPcmFile(path)}") }
            }
        }
    }

    companion object {
        const val TAG = "Sayofa"
        const val DEBUG_ACTION = "com.sayofa.assistant.DEBUG"
        const val RESUME_WINDOW_MS = 15 * 60_000L
        @Volatile var instance: AgentService? = null
        @Volatile var onStateChanged: (() -> Unit)? = null
        @Volatile var lastFault: SessionFault? = null

        /** When the fault was recorded, so an old one is not reported as if it just happened. */
        @Volatile var lastFaultAt: Long = 0L

        fun recordFault(provider: String, message: String) {
            lastFault = SessionFault.classify(provider, message)
            lastFaultAt = System.currentTimeMillis()
            onStateChanged?.invoke()
        }

        fun clearFault() {
            if (lastFault != null) {
                lastFault = null
                lastFaultAt = 0L
                onStateChanged?.invoke()
            }
        }
    }
}
