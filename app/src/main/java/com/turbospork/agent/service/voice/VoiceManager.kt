package com.turbospork.agent.service.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.turbospork.agent.service.agent.MicState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class BtAudioDiagnostics(
    val hasBluetoothConnectPermission: Boolean = true,
    val preferBluetooth: Boolean = true,
    val connectedBtDeviceName: String? = null,
    val btMicRouteActive: Boolean = false,
    val scoConnected: Boolean = false,
    val micRouteStatus: String = "Checking audio...",
    val speakerRouteStatus: String = "Checking audio...",
    val lastTestResult: String? = null
)

/**
 * Bluetooth-first VoiceManager with strict MicState lock & clean barge-in:
 * - LISTENING_FOR_COMMAND: listens when idle/waiting; exponential backoff on NO_MATCH/TIMEOUT (no tight loops)
 * - EXECUTING_TASK: MIC HARD-LOCKED (cancelled & paused with ZERO auto-restart during gestures/typing/WAIT)
 * - SPEAKING_TTS: only barges in on confirmed speech start (post echo-guard), non-echo partial/final,
 *   explicit interrupt keywords, or explicit BT/overlay button
 * - PAUSED: mic stopped cleanly
 * - Holds Bluetooth SCO / communication device route steadily across the entire task session
 *   instead of tearing down or flipping AudioManager.mode on every onEndOfSpeech/onResults
 */
class VoiceManager(
    private val context: Context,
    private val onTranscript: (String) -> Unit,
    private val onBargeIn: () -> Unit = {},
    private val onVoiceError: (String) -> Unit = {},
    private val onTranscriptWithAlternatives: ((List<String>) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val originalAudioMode = audioManager.mode.let {
        if (it == AudioManager.MODE_IN_COMMUNICATION) AudioManager.MODE_NORMAL else it
    }
    private val scoRequested = AtomicBoolean(false)
    private val audioDeviceCallbackRegistered = AtomicBoolean(false)
    private val commListenerRegistered = AtomicBoolean(false)
    private val scoReceiverRegistered = AtomicBoolean(false)

    private var speechRecognizer: SpeechRecognizer? = null
    private val ttsManager = TtsManager(
        context = appContext,
        onSpeechFinished = {
            mainHandler.post {
                mainHandler.removeCallbacks(ttsWatchdogRunnable)
                if (testAwaitingListen) {
                    testAwaitingListen = false
                    triggerSinglePushToTalk()
                } else if (_micState.value == MicState.SPEAKING_TTS) {
                    if (continuousEnabled && !isPausedByUser) {
                        setMicStateInternal(MicState.LISTENING_FOR_COMMAND)
                    } else {
                        setMicStateInternal(MicState.PAUSED)
                    }
                }
            }
        }
    )

    private val _micState = MutableStateFlow(MicState.PAUSED)
    val micState: StateFlow<MicState> = _micState.asStateFlow()

    @Volatile
    private var preferBluetoothAudio = true

    @Volatile
    private var preferOnlineSpeech = true

    @Volatile
    private var continuousEnabled = false

    @Volatile
    private var isPausedByUser = false

    @Volatile
    private var isCurrentlyListening = false

    @Volatile
    private var isScoActuallyActive = false

    @Volatile
    private var scoTemporarilyBypassed = false

    private var scoSilentErrorCount = 0

    @Volatile
    private var btRouteHeldForSession = false

    @Volatile
    private var currentLanguageTag = "en-IN"

    @Volatile
    private var pendingStartAfterBtRoute = false

    @Volatile
    private var testModeActive = false

    @Volatile
    private var testAwaitingListen = false

    // Barge-in & echo-guard state
    @Volatile
    private var lastTtsStartedAtMs = 0L

    @Volatile
    private var lastSpokenTextLower = ""

    @Volatile
    private var lastBargeInAtMs = 0L

    private var consecutiveErrors = 0
    private var noMatchBackoffStep = 0
    private var usingOnDevice = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    val isSpeaking: StateFlow<Boolean> = ttsManager.isSpeaking

    private val _btDiagnostics = MutableStateFlow(BtAudioDiagnostics())
    val btDiagnostics: StateFlow<BtAudioDiagnostics> = _btDiagnostics.asStateFlow()

    private val btRouteTimeoutRunnable = Runnable {
        if (pendingStartAfterBtRoute) {
            pendingStartAfterBtRoute = false
            if (!isScoActuallyActive) {
                // On Vivo/Xiaomi/Samsung Android 12-16, leaving MODE_IN_COMMUNICATION stuck when SCO
                // never connects produces pure silence. Fall back cleanly to MODE_NORMAL phone mic.
                scoTemporarilyBypassed = true
                clearBluetoothAudioRoute()
                updateTestResult("BT SCO did not connect in time; using phone mic fallback.")
            }
            refreshDiagnostics()
            if (canStartRecognizerInCurrentState()) {
                startSingleListenSessionInternal()
            }
        }
    }

    private val listenWatchdogRunnable = Runnable {
        if (isCurrentlyListening && !testModeActive) {
            destroyRecognizer()
            if (continuousEnabled && !isPausedByUser && _micState.value == MicState.LISTENING_FOR_COMMAND) {
                scheduleRestart(450L)
            }
        }
    }

    private val ttsWatchdogRunnable = Runnable {
        if (_micState.value == MicState.SPEAKING_TTS) {
            if (continuousEnabled && !isPausedByUser) {
                setMicStateInternal(MicState.LISTENING_FOR_COMMAND)
            } else {
                setMicStateInternal(MicState.PAUSED)
            }
        }
    }

    private val restartRunnable = Runnable {
        if (canStartRecognizerInCurrentState()) {
            ensureBtRouteThenListen()
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            // Re-allow SCO attempt when user freshly connects a Bluetooth headset
            val hasNewBt = addedDevices?.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            } == true
            if (hasNewBt) {
                scoTemporarilyBypassed = false
                scoSilentErrorCount = 0
            }
            if (preferBluetoothAudio && !scoTemporarilyBypassed && btRouteHeldForSession && !isScoActuallyActive) {
                routeBluetoothMicIfAvailable()
            }
            refreshDiagnostics()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val stillConnected = findBluetoothMicDevice() != null
            if (!stillConnected) {
                isScoActuallyActive = false
                ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
            }
            refreshDiagnostics()
        }
    }

    private val commDeviceListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AudioManager.OnCommunicationDeviceChangedListener { device ->
            val isBt = device != null && (
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                )
            isScoActuallyActive = isBt
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = isBt)
            refreshDiagnostics()

            if (pendingStartAfterBtRoute && isBt) {
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                if (canStartRecognizerInCurrentState()) {
                    mainHandler.postDelayed({
                        if (canStartRecognizerInCurrentState()) startSingleListenSessionInternal()
                    }, 300L)
                }
            }
        }
    } else {
        null
    }

    private val scoStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
            val state = intent.getIntExtra(
                AudioManager.EXTRA_SCO_AUDIO_STATE,
                AudioManager.SCO_AUDIO_STATE_ERROR
            )
            when (state) {
                AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                    isScoActuallyActive = true
                    ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = true)
                    refreshDiagnostics()
                    if (pendingStartAfterBtRoute) {
                        pendingStartAfterBtRoute = false
                        mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                        if (canStartRecognizerInCurrentState()) {
                            mainHandler.postDelayed({
                                if (canStartRecognizerInCurrentState()) startSingleListenSessionInternal()
                            }, 250L)
                        }
                    }
                }
                AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                AudioManager.SCO_AUDIO_STATE_ERROR -> {
                    isScoActuallyActive = false
                    scoRequested.set(false)
                    ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
                    refreshDiagnostics()
                }
            }
        }
    }

    init {
        registerAudioListeners()
        refreshDiagnostics()
    }

    private fun registerAudioListeners() {
        try {
            if (audioDeviceCallbackRegistered.compareAndSet(false, true)) {
                audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
            }
        } catch (_: Exception) {
            audioDeviceCallbackRegistered.set(false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener
                if (listener != null && commListenerRegistered.compareAndSet(false, true)) {
                    audioManager.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
                }
            } catch (_: Exception) {
                commListenerRegistered.set(false)
            }
        } else {
            try {
                if (scoReceiverRegistered.compareAndSet(false, true)) {
                    appContext.registerReceiver(
                        scoStateReceiver,
                        IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    )
                }
            } catch (_: Exception) {
                scoReceiverRegistered.set(false)
            }
        }
    }

    fun setLanguage(langTag: String) {
        currentLanguageTag = langTag.ifBlank { "en-IN" }
        ttsManager.setLanguage(currentLanguageTag)
    }

    fun setPreferOnlineSpeech(enabled: Boolean) {
        if (preferOnlineSpeech != enabled) {
            preferOnlineSpeech = enabled
            mainHandler.post {
                if (!isCurrentlyListening) {
                    destroyRecognizer()
                }
            }
        }
    }

    fun setPreferBluetoothAudio(enabled: Boolean) {
        preferBluetoothAudio = enabled
        if (!enabled) {
            btRouteHeldForSession = false
            clearBluetoothAudioRoute()
        } else if (btRouteHeldForSession && !isScoActuallyActive) {
            routeBluetoothMicIfAvailable()
        }
        ttsManager.setBluetoothRoutingState(enabled, isScoActuallyActive)
        refreshDiagnostics()
    }

    /**
     * Strict MicState transition gate.
     * - EXECUTING_TASK: stops recognizer immediately & forbids all auto-restarts while holding BT SCO!
     * - SPEAKING_TTS: allows echo-guarded barge-in only on confirmed speech start / partial / explicit trigger.
     * - LISTENING_FOR_COMMAND: resumes clean listening (with backoff reset).
     * - PAUSED: stops recognizer cleanly without tearing down BT route if session active.
     */
    fun setMicState(next: MicState) {
        mainHandler.post { setMicStateInternal(next) }
    }

    private fun setMicStateInternal(next: MicState) {
        val prev = _micState.value
        _micState.value = next

        when (next) {
            MicState.EXECUTING_TASK -> {
                // Hard lock: cancel recognizer & pending restarts, keep BT SCO held cleanly!
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(restartRunnable)
                mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                stopRecognizerInternal()
            }
            MicState.PAUSED -> {
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(restartRunnable)
                mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                stopRecognizerInternal()
            }
            MicState.SPEAKING_TTS -> {
                // Stop active listening while TTS speaks to prevent ERROR_RECOGNIZER_BUSY & echo capture.
                // SpeechRecognizer resumes cleanly when TtsManager finishes (or via 10s safety watchdog).
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(restartRunnable)
                mainHandler.removeCallbacks(btRouteTimeoutRunnable)
                stopRecognizerInternal()
                mainHandler.removeCallbacks(ttsWatchdogRunnable)
                mainHandler.postDelayed(ttsWatchdogRunnable, 10_000L)
            }
            MicState.LISTENING_FOR_COMMAND -> {
                mainHandler.removeCallbacks(ttsWatchdogRunnable)
                if (prev == MicState.EXECUTING_TASK || prev == MicState.PAUSED) {
                    noMatchBackoffStep = 0
                }
                if (continuousEnabled && !isPausedByUser && hasMicPermission() && !isCurrentlyListening) {
                    scheduleRestart(300L)
                }
            }
        }
    }

    /** Compatibility bridge mapped cleanly onto strict MicState. */
    fun setAgentBusy(busy: Boolean) {
        if (busy) {
            setMicState(MicState.EXECUTING_TASK)
        } else if (_micState.value == MicState.EXECUTING_TASK) {
            val next = if (continuousEnabled && !isPausedByUser) {
                MicState.LISTENING_FOR_COMMAND
            } else {
                MicState.PAUSED
            }
            setMicState(next)
        }
    }

    fun startContinuousListening() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            continuousEnabled = true
            isPausedByUser = false
            btRouteHeldForSession = true
            scoTemporarilyBypassed = false
            scoSilentErrorCount = 0
            consecutiveErrors = 0
            noMatchBackoffStep = 0
            _micState.value = MicState.LISTENING_FOR_COMMAND
            ensureBtRouteThenListen()
        }
    }

    /**
     * Explicit Push-to-Talk or overlay/BT interrupt trigger.
     * Breaks out of EXECUTING_TASK or SPEAKING_TTS immediately, cancels active loop & listens once.
     */
    fun triggerSinglePushToTalk() {
        mainHandler.post {
            if (!hasMicPermission()) {
                onVoiceError("Microphone permission not granted.")
                return@post
            }
            mainHandler.removeCallbacks(ttsWatchdogRunnable)
            btRouteHeldForSession = true
            if (ttsManager.isSpeaking.value || _micState.value == MicState.EXECUTING_TASK) {
                triggerBargeInInternal(notifyController = true)
            } else {
                ttsManager.stop()
            }
            isPausedByUser = false
            consecutiveErrors = 0
            noMatchBackoffStep = 0
            _micState.value = MicState.LISTENING_FOR_COMMAND
            ensureBtRouteThenListen()
        }
    }

    fun triggerExplicitBargeIn() {
        triggerSinglePushToTalk()
    }

    fun stopContinuousListening() {
        mainHandler.post {
            continuousEnabled = false
            isPausedByUser = false
            btRouteHeldForSession = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            mainHandler.removeCallbacks(listenWatchdogRunnable)
            mainHandler.removeCallbacks(ttsWatchdogRunnable)
            stopRecognizerInternal()
            _micState.value = MicState.PAUSED
            clearBluetoothAudioRoute()
            refreshDiagnostics()
        }
    }

    fun pauseListeningTemporarily() {
        mainHandler.post {
            isPausedByUser = true
            mainHandler.removeCallbacks(ttsWatchdogRunnable)
            setMicStateInternal(MicState.PAUSED)
        }
    }

    fun resumeListeningIfEnabled() {
        mainHandler.post {
            isPausedByUser = false
            if (continuousEnabled && hasMicPermission() && _micState.value != MicState.EXECUTING_TASK) {
                btRouteHeldForSession = true
                setMicStateInternal(MicState.LISTENING_FOR_COMMAND)
            }
        }
    }

    /**
     * Speaks a reply over held BT/speaker route. Transitions MicState -> SPEAKING_TTS so barge-in
     * responds only to confirmed speech start / explicit interrupt without tight-looping restarts.
     */
    fun speak(message: String, onDone: (() -> Unit)? = null) {
        mainHandler.post {
            if (preferBluetoothAudio && btRouteHeldForSession && findBluetoothMicDevice() != null && !isScoActuallyActive) {
                routeBluetoothMicIfAvailable()
            }
            lastTtsStartedAtMs = System.currentTimeMillis()
            lastSpokenTextLower = message.trim().lowercase(Locale.ROOT)
            noMatchBackoffStep = 0

            if (testAwaitingListen && isCurrentlyListening) {
                stopRecognizerInternal()
            }

            // Keep EXECUTING_TASK lock if speaking a brief mid-loop notice; otherwise transition to SPEAKING_TTS
            val keepLock = _micState.value == MicState.EXECUTING_TASK && onDone == null
            if (!keepLock) {
                // Stop active listening before speaking so TTS doesn't collide with SpeechRecognizer
                pendingStartAfterBtRoute = false
                mainHandler.removeCallbacks(restartRunnable)
                stopRecognizerInternal()
                _micState.value = MicState.SPEAKING_TTS
                mainHandler.removeCallbacks(ttsWatchdogRunnable)
                mainHandler.postDelayed(ttsWatchdogRunnable, 10_000L)
            }

            ttsManager.setBluetoothRoutingState(preferBluetoothAudio && !scoTemporarilyBypassed, isScoActuallyActive)
            ttsManager.speak(message, onDone)
            refreshDiagnostics()
        }
    }

    fun stopSpeaking() {
        lastSpokenTextLower = ""
        mainHandler.removeCallbacks(ttsWatchdogRunnable)
        ttsManager.stop()
    }

    fun runBluetoothAudioTest() {
        mainHandler.post {
            scoTemporarilyBypassed = false
            scoSilentErrorCount = 0
            refreshDiagnostics()
            if (!hasMicPermission()) {
                updateTestResult("Microphone permission missing. Grant RECORD_AUDIO first.")
                return@post
            }
            btRouteHeldForSession = true
            if (preferBluetoothAudio && findBluetoothMicDevice() != null && !isScoActuallyActive) {
                routeBluetoothMicIfAvailable()
            }
            testModeActive = true
            testAwaitingListen = true
            updateTestResult("Speaking test phrase via ${ttsManager.getOutputRouteSummary()}...")
            speak("Bluetooth audio test active. Speak something now.")
        }
    }

    fun refreshDiagnostics(): BtAudioDiagnostics {
        val hasBtPerm = hasBluetoothConnectPermission()
        val btMic = if (hasBtPerm) findBluetoothMicDevice() else null
        val devName = btMic?.productName?.toString()?.takeIf { it.isNotBlank() }

        val micStatus = when {
            !hasBtPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                "Missing BLUETOOTH_CONNECT permission (internal mic fallback)"
            !preferBluetoothAudio -> "Internal Mic (BT routing OFF)"
            scoTemporarilyBypassed && btMic != null ->
                "Phone Mic Fallback (BT SCO silent/timeout: ${devName ?: "Headset"})"
            btMic != null && isScoActuallyActive -> {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    btMic.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                ) "LE Audio" else "SCO"
                "BT Mic Active ($mode): ${devName ?: "Headset"}"
            }
            btMic != null -> "BT Mic Connected (idle): ${devName ?: "Headset"}"
            else -> "Internal Mic (fallback — no BT headset)"
        }

        val current = _btDiagnostics.value
        val snapshot = BtAudioDiagnostics(
            hasBluetoothConnectPermission = hasBtPerm,
            preferBluetooth = preferBluetoothAudio,
            connectedBtDeviceName = devName,
            btMicRouteActive = btMic != null && isScoActuallyActive,
            scoConnected = isScoActuallyActive,
            micRouteStatus = micStatus,
            speakerRouteStatus = ttsManager.getOutputRouteSummary(),
            lastTestResult = current.lastTestResult
        )
        _btDiagnostics.value = snapshot
        return snapshot
    }

    private fun canStartRecognizerInCurrentState(): Boolean {
        val state = _micState.value
        return !isPausedByUser &&
            !isCurrentlyListening &&
            hasMicPermission() &&
            (testModeActive || (continuousEnabled && (state == MicState.LISTENING_FOR_COMMAND || state == MicState.SPEAKING_TTS)))
    }

    private fun triggerBargeInInternal(notifyController: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastBargeInAtMs < 500L) return
        lastBargeInAtMs = now
        lastSpokenTextLower = ""
        ttsManager.stop()
        if (notifyController) {
            onBargeIn()
        }
    }

    private fun looksLikeTtsEcho(candidate: String): Boolean {
        val spoken = lastSpokenTextLower
        if (spoken.isEmpty() || !ttsManager.isSpeaking.value) return false
        val clean = candidate.trim().lowercase(Locale.ROOT)
        if (clean.length < 3) return true
        if (clean in INTERRUPT_WORDS || clean.startsWith("stop") || clean.startsWith("ruko")) {
            return false
        }
        return spoken.contains(clean) && !isScoActuallyActive
    }

    private fun updateTestResult(msg: String) {
        _btDiagnostics.value = _btDiagnostics.value.copy(lastTestResult = msg)
    }

    private fun ensureBtRouteThenListen() {
        if (!canStartRecognizerInCurrentState()) return

        if (!preferBluetoothAudio || scoTemporarilyBypassed || !hasBluetoothConnectPermission()) {
            startSingleListenSessionInternal()
            return
        }
        val btMic = findBluetoothMicDevice()
        if (btMic == null) {
            isScoActuallyActive = false
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
            refreshDiagnostics()
            startSingleListenSessionInternal()
            return
        }

        // Reuse already-held SCO/BLE route cleanly without toggling audioManager.mode!
        if (isScoActuallyActive) {
            startSingleListenSessionInternal()
            return
        }

        pendingStartAfterBtRoute = true
        val initiated = routeBluetoothMicIfAvailable()
        if (!initiated) {
            pendingStartAfterBtRoute = false
            startSingleListenSessionInternal()
        } else {
            mainHandler.removeCallbacks(btRouteTimeoutRunnable)
            mainHandler.postDelayed(btRouteTimeoutRunnable, 1800L)
        }
    }

    private fun routeBluetoothMicIfAvailable(): Boolean {
        if (!preferBluetoothAudio || !hasBluetoothConnectPermission()) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevices = audioManager.availableCommunicationDevices
                val target = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                    ?: commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                    ?: return false

                if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                val ok = audioManager.setCommunicationDevice(target)
                if (ok) refreshDiagnostics()
                ok
            } else {
                @Suppress("DEPRECATION")
                if (!audioManager.isBluetoothScoAvailableOffCall) return false
                if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                if (scoRequested.compareAndSet(false, true)) {
                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = true
                }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun clearBluetoothAudioRoute() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                if (scoRequested.compareAndSet(true, false)) {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = false
                    @Suppress("DEPRECATION")
                    audioManager.stopBluetoothSco()
                }
            }
            audioManager.mode = originalAudioMode
        } catch (_: Exception) {
        } finally {
            isScoActuallyActive = false
            ttsManager.setBluetoothRoutingState(preferBluetoothAudio, isScoActive = false)
        }
    }

    private fun findBluetoothMicDevice(): AudioDeviceInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            } else {
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun nextNoMatchBackoffMs(): Long {
        val base = when (noMatchBackoffStep.coerceIn(0, 3)) {
            0 -> 350L
            1 -> 750L
            2 -> 1400L
            else -> 2400L
        }
        noMatchBackoffStep = (noMatchBackoffStep + 1).coerceAtMost(3)
        return base
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        val state = _micState.value
        if (testModeActive || (continuousEnabled && !isPausedByUser &&
                (state == MicState.LISTENING_FOR_COMMAND || state == MicState.SPEAKING_TTS))
        ) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun startSingleListenSessionInternal() {
        if (!canStartRecognizerInCurrentState()) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onVoiceError("No speech recognition engine available on this phone.")
            continuousEnabled = false
            _micState.value = MicState.PAUSED
            return
        }

        if (speechRecognizer == null) {
            createRecognizer()
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLanguageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, currentLanguageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usingOnDevice)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
        }

        try {
            isCurrentlyListening = true
            _isListening.value = true
            _partialText.value = ""
            mainHandler.removeCallbacks(listenWatchdogRunnable)
            mainHandler.postDelayed(listenWatchdogRunnable, 14_000L)
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            mainHandler.removeCallbacks(listenWatchdogRunnable)
            isCurrentlyListening = false
            _isListening.value = false
            destroyRecognizer()
            if (testModeActive) {
                testModeActive = false
                updateTestResult("Test failed to start mic: ${e.message}")
            } else if (consecutiveErrors < 5 && _micState.value != MicState.EXECUTING_TASK) {
                consecutiveErrors++
                scheduleRestart(nextNoMatchBackoffMs())
            } else if (_micState.value != MicState.EXECUTING_TASK) {
                onVoiceError("Speech listener could not start: ${e.message}")
            }
        }
    }

    private fun createRecognizer(forceOnDevice: Boolean? = null) {
        try {
            val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
            // Online speech recognition gives far better Hinglish/code-mixed accuracy when enabled.
            // Falls back cleanly to on-device if offline or if network/server errors occur.
            val useOnDevice = when (forceOnDevice) {
                true -> onDeviceAvailable
                false -> false
                null -> !preferOnlineSpeech && onDeviceAvailable
            }
            usingOnDevice = useOnDevice
            speechRecognizer = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (_: Exception) {
            usingOnDevice = false
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (_micState.value == MicState.EXECUTING_TASK) {
                    stopRecognizerInternal()
                    return
                }
                _isListening.value = true
                if (testModeActive) {
                    updateTestResult("Listening via ${_btDiagnostics.value.micRouteStatus}...")
                }
            }

            override fun onBeginningOfSpeech() {
                mainHandler.removeCallbacks(listenWatchdogRunnable)
                consecutiveErrors = 0
                noMatchBackoffStep = 0
                scoSilentErrorCount = 0
                // Only barge in on confirmed speech start while SPEAKING_TTS (never during EXECUTING_TASK!)
                if (!testModeActive && _micState.value == MicState.SPEAKING_TTS && ttsManager.isSpeaking.value) {
                    val elapsed = System.currentTimeMillis() - lastTtsStartedAtMs
                    val guardMs = if (isScoActuallyActive) 350L else 850L
                    if (elapsed >= guardMs && isScoActuallyActive) {
                        triggerBargeInInternal(notifyController = true)
                    }
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Intentionally no ambient RMS barge-in — avoids false interrupts during taps/typing/WAIT
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isCurrentlyListening = false
                _isListening.value = false
                // Do NOT tear down Bluetooth SCO route here; keep it held across the task!
            }

            override fun onError(error: Int) {
                mainHandler.removeCallbacks(listenWatchdogRunnable)
                isCurrentlyListening = false
                _isListening.value = false
                _partialText.value = ""

                if (testModeActive) {
                    testModeActive = false
                    updateTestResult("BT Mic test ended with code $error. Check headset mic or speak louder.")
                    if (isScoActuallyActive &&
                        (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) {
                        scoTemporarilyBypassed = true
                        clearBluetoothAudioRoute()
                        updateTestResult("BT SCO silent/error ($error) -> switched to phone mic fallback.")
                    }
                    if (continuousEnabled && !isPausedByUser && _micState.value != MicState.EXECUTING_TASK) {
                        scheduleRestart(600L)
                    }
                    return
                }

                // Hard stop on restarts when mic is locked during task execution or paused
                if (_micState.value == MicState.EXECUTING_TASK || _micState.value == MicState.PAUSED) {
                    return
                }

                // Android 12-16 OEM bug guard: if BT SCO yields repeated silent/audio errors,
                // release MODE_IN_COMMUNICATION -> MODE_NORMAL and listen on the phone mic instead!
                if (isScoActuallyActive &&
                    (error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                ) {
                    scoSilentErrorCount++
                    if (scoSilentErrorCount >= 2) {
                        scoSilentErrorCount = 0
                        scoTemporarilyBypassed = true
                        clearBluetoothAudioRoute()
                        refreshDiagnostics()
                        destroyRecognizer()
                        scheduleRestart(350L)
                        return
                    }
                }

                if (usingOnDevice && (
                        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_NETWORK
                        )
                ) {
                    destroyRecognizer()
                    createRecognizer(forceOnDevice = false)
                    scheduleRestart(nextNoMatchBackoffMs())
                    return
                }

                // Online Hinglish recognizer fallback -> on-device (WITH listener properly attached!)
                if (!usingOnDevice &&
                    preferOnlineSpeech &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) &&
                    (error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_SERVER)
                ) {
                    destroyRecognizer()
                    createRecognizer(forceOnDevice = true)
                    scheduleRestart(nextNoMatchBackoffMs())
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Exponential backoff (450ms -> 5s); never tight-loop!
                        scheduleRestart(nextNoMatchBackoffMs())
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveErrors++
                        destroyRecognizer()
                        scheduleRestart(nextNoMatchBackoffMs())
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        continuousEnabled = false
                        _micState.value = MicState.PAUSED
                        onVoiceError("Microphone permission required for voice commands.")
                    }
                    SpeechRecognizer.ERROR_AUDIO -> {
                        consecutiveErrors++
                        if (consecutiveErrors >= 5) {
                            continuousEnabled = false
                            _micState.value = MicState.PAUSED
                            onVoiceError("Mic busy/dead. Connect a Bluetooth headset or check mic permissions.")
                        } else {
                            destroyRecognizer()
                            scheduleRestart(nextNoMatchBackoffMs())
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT -> scheduleRestart(nextNoMatchBackoffMs())
                    else -> {
                        consecutiveErrors++
                        if (consecutiveErrors <= 6) {
                            scheduleRestart(nextNoMatchBackoffMs())
                        } else {
                            continuousEnabled = false
                            _micState.value = MicState.PAUSED
                            onVoiceError("Voice listener paused after repeated errors (code $error).")
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                mainHandler.removeCallbacks(listenWatchdogRunnable)
                isCurrentlyListening = false
                _isListening.value = false
                _partialText.value = ""
                consecutiveErrors = 0
                scoSilentErrorCount = 0

                val alternatives = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
                    ?.take(3)
                    .orEmpty()
                val transcript = alternatives.firstOrNull().orEmpty()

                if (testModeActive) {
                    testModeActive = false
                    val route = _btDiagnostics.value.micRouteStatus
                    updateTestResult(
                        if (transcript.isNotEmpty()) "PASS! Heard \"$transcript\" via $route"
                        else "Heard empty audio via $route"
                    )
                    if (continuousEnabled && !isPausedByUser) {
                        setMicStateInternal(MicState.LISTENING_FOR_COMMAND)
                    }
                    return
                }

                if (_micState.value == MicState.EXECUTING_TASK) {
                    // Ignore late buffered results while locked in a task
                    return
                }

                if (transcript.isNotEmpty() && !looksLikeTtsEcho(transcript)) {
                    noMatchBackoffStep = 0
                    if (_micState.value == MicState.SPEAKING_TTS && ttsManager.isSpeaking.value) {
                        triggerBargeInInternal(notifyController = true)
                    }
                    // Dispatch top-3 alternatives so IntentNormalizer + AppDirectory pick best match
                    val altCb = onTranscriptWithAlternatives
                    if (altCb != null && alternatives.size > 1) {
                        altCb(alternatives)
                    } else {
                        onTranscript(transcript)
                    }
                } else if (continuousEnabled && !isPausedByUser && _micState.value != MicState.EXECUTING_TASK) {
                    scheduleRestart(nextNoMatchBackoffMs())
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (_micState.value == MicState.EXECUTING_TASK) return
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                _partialText.value = partial

                if (!testModeActive && !isPausedByUser &&
                    _micState.value == MicState.SPEAKING_TTS &&
                    ttsManager.isSpeaking.value &&
                    partial.length >= 3 &&
                    !looksLikeTtsEcho(partial)
                ) {
                    val elapsed = System.currentTimeMillis() - lastTtsStartedAtMs
                    val guardMs = if (isScoActuallyActive) 250L else 600L
                    if (elapsed >= guardMs) {
                        triggerBargeInInternal(notifyController = true)
                    }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    }

    private fun stopRecognizerInternal() {
        mainHandler.removeCallbacks(listenWatchdogRunnable)
        isCurrentlyListening = false
        _isListening.value = false
        _partialText.value = ""
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun destroyRecognizer() {
        stopRecognizerInternal()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    fun release() {
        mainHandler.post {
            continuousEnabled = false
            isPausedByUser = false
            btRouteHeldForSession = false
            testModeActive = false
            testAwaitingListen = false
            pendingStartAfterBtRoute = false
            lastSpokenTextLower = ""
            _micState.value = MicState.PAUSED
            mainHandler.removeCallbacksAndMessages(null)
            destroyRecognizer()
            ttsManager.release()

            if (audioDeviceCallbackRegistered.compareAndSet(true, false)) {
                try {
                    audioManager.unregisterAudioDeviceCallback(deviceCallback)
                } catch (_: Exception) {
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener
                if (listener != null && commListenerRegistered.compareAndSet(true, false)) {
                    try {
                        audioManager.removeOnCommunicationDeviceChangedListener(listener)
                    } catch (_: Exception) {
                    }
                }
            } else if (scoReceiverRegistered.compareAndSet(true, false)) {
                try {
                    appContext.unregisterReceiver(scoStateReceiver)
                } catch (_: Exception) {
                }
            }

            clearBluetoothAudioRoute()
            _isListening.value = false
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        private val INTERRUPT_WORDS = setOf(
            "stop", "ruko", "pause", "wait", "cancel", "band karo", "bas", "sun", "hey"
        )
    }
}
