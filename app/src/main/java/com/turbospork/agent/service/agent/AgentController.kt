package com.turbospork.agent.service.agent

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.turbospork.agent.data.api.AgentAction
import com.turbospork.agent.data.api.AgentActionType
import com.turbospork.agent.data.api.AgentRequest
import com.turbospork.agent.data.api.LlmResult
import com.turbospork.agent.data.api.ModelRouter
import com.turbospork.agent.data.api.StepMemory
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.data.security.SecretRedactor
import com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService
import com.turbospork.agent.service.accessibility.TypingEngine
import com.turbospork.agent.service.media.CaptureMode
import com.turbospork.agent.service.media.ScreenCaptureManager
import com.turbospork.agent.service.notification.SmartNotificationListener
import com.turbospork.agent.service.voice.BtAudioDiagnostics
import com.turbospork.agent.service.voice.VoiceManager
import com.turbospork.agent.ui.FloatingOverlayService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Central v2 autonomous agent orchestrator with persistent TaskSession & strict MicState lock:
 * - Persistent TaskSession(goal, subgoals, stepCount, maxSteps=12, lastPackage, stagnationCount)
 *   survives OPEN_APP and package changes; cleared ONLY on verified DONE, explicit stop/ruko,
 *   maxSteps hit, or a brand-new barge-in command.
 * - IntentNormalizer cleans Hinglish/ASR typos ("vid mate" -> VidMate, "diffrential equation" ->
 *   "differential equation") while preserving PrivacySanitizer redaction.
 * - Post-OPEN_APP settling (1500-2500ms) polls active root package + dismisses safe non-ad/non-payment
 *   popups before reading the fresh UI tree and planning the next step toward the goal.
 * - Stagnation Guard detects repeated identical UI hashes after tap/type and automatically switches
 *   strategy (safe popup dismiss, top search icon, focus editable, SWIPE, forced screenshot fallback).
 * - Compound action sequences (steps[]), WAIT, IME_SEARCH, and premature-DONE rejection.
 * - Strict MicState.EXECUTING_TASK lock during gestures, typing, WAIT & HTTP calls (no restart storm).
 * - BT SCO routing held cleanly across the task; live overlay pill shows Goal | Step | Mic state.
 */
class AgentController(
    private val context: Context,
    private val keystoreManager: KeystoreManager,
    val modelRouter: ModelRouter,
    val screenCaptureManager: ScreenCaptureManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val logIdCounter = AtomicLong(1L)
    private val requestTimestampsMs = ArrayDeque<Long>()

    @Volatile
    private var activeTaskJob: Job? = null

    @Volatile
    private var taskSession: TaskSession? = null

    @Volatile
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var voiceManager: VoiceManager? = null

    // Per-task delta state (flushed ONLY on clearTaskSession() or privacy block)
    private var prevSanitizedNodes: List<PrivacySanitizer.SanitizedUiNode>? = null
    private var prevPackageName: String? = null
    private var lastActionHash: Int = 0
    private var forceFullUiDumpNextStep: Boolean = false
    private var forceScreenshotNextStep: Boolean = false

    private val _uiState = MutableStateFlow(
        AgentUiState(
            maxSteps = keystoreManager.getMaxSteps().coerceAtLeast(12),
            continuousListenMode = keystoreManager.isContinuousListenMode(),
            dryRunPreviewEnabled = keystoreManager.isDryRunPreviewEnabled(),
            providerHealthList = modelRouter.healthSnapshots.value,
            activeRouteLabel = modelRouter.activeRouteLabel.value,
            captureModeLabel = screenCaptureManager.captureMode.value.label,
            captureBlockedBanner = screenCaptureManager.blockedBanner.value
        )
    )
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            modelRouter.healthSnapshots.collectLatest { list ->
                _uiState.update { it.copy(providerHealthList = list) }
            }
        }
        scope.launch {
            modelRouter.activeRouteLabel.collectLatest { label ->
                _uiState.update { it.copy(activeRouteLabel = redactSafe(label)) }
            }
        }
        scope.launch {
            while (true) {
                delay(1000L)
                val now = System.currentTimeMillis()
                val anyCooling = modelRouter.healthSnapshots.value.any { it.cooldownUntilMs > now }
                if (anyCooling) {
                    modelRouter.refreshHealthSnapshots()
                }
            }
        }
    }

    fun attachVoiceManager(manager: VoiceManager) {
        voiceManager = manager
        manager.setLanguage(keystoreManager.getSpeechLanguage())
        manager.setPreferBluetoothAudio(keystoreManager.isPreferBluetoothAudio())
        _uiState.update {
            it.copy(
                btDiagnostics = manager.refreshDiagnostics(),
                micState = manager.micState.value
            )
        }
    }

    fun detachVoiceManager() {
        voiceManager = null
    }

    fun updateMicState(micState: MicState) {
        _uiState.update { state ->
            val pill = taskSession?.formatPillText(micState) ?: ""
            state.copy(micState = micState, taskPillText = pill)
        }
    }

    fun updateBtDiagnostics(diagnostics: BtAudioDiagnostics) {
        _uiState.update { it.copy(btDiagnostics = diagnostics) }
    }

    fun updateCaptureStatus(banner: String?, mode: CaptureMode) {
        _uiState.update {
            it.copy(
                captureBlockedBanner = banner,
                captureModeLabel = mode.label
            )
        }
    }

    fun refreshPreferencesSnapshot() {
        modelRouter.refreshHealthSnapshots()
        voiceManager?.setLanguage(keystoreManager.getSpeechLanguage())
        voiceManager?.setPreferBluetoothAudio(keystoreManager.isPreferBluetoothAudio())
        _uiState.update {
            it.copy(
                maxSteps = keystoreManager.getMaxSteps(),
                continuousListenMode = keystoreManager.isContinuousListenMode(),
                dryRunPreviewEnabled = keystoreManager.isDryRunPreviewEnabled(),
                btDiagnostics = voiceManager?.refreshDiagnostics() ?: it.btDiagnostics
            )
        }
    }

    fun toggleDryRunPreview() {
        val next = !keystoreManager.isDryRunPreviewEnabled()
        keystoreManager.setDryRunPreviewEnabled(next)
        _uiState.update { it.copy(dryRunPreviewEnabled = next) }
        addLog("Action Preview", if (next) "Safety preview enabled" else "Safety preview relaxed", AgentStatus.IDLE)
    }

    fun triggerPushToTalk() {
        val vm = voiceManager
        if (vm != null) {
            _uiState.update { it.copy(isPaused = false, status = AgentStatus.LISTENING) }
            vm.triggerSinglePushToTalk()
        } else {
            addLog("Mic", "Start Agent Service first to activate mic & Bluetooth routing.", AgentStatus.ERROR)
        }
    }

    fun runBluetoothTest() {
        val vm = voiceManager
        if (vm != null) {
            vm.runBluetoothAudioTest()
        } else {
            val tempMsg = "Start Agent Service first so Bluetooth SCO/A2DP audio routing is active."
            _uiState.update {
                it.copy(btDiagnostics = it.btDiagnostics.copy(lastTestResult = tempMsg))
            }
        }
    }

    fun refreshBtDiagnostics() {
        voiceManager?.let { vm ->
            _uiState.update { it.copy(btDiagnostics = vm.refreshDiagnostics()) }
        }
    }

    fun setServiceRunning(running: Boolean) {
        _uiState.update {
            it.copy(
                isServiceRunning = running,
                continuousListenMode = keystoreManager.isContinuousListenMode(),
                status = if (running) (if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE) else AgentStatus.IDLE,
                maxSteps = keystoreManager.getMaxSteps()
            )
        }
        if (!running) {
            emergencyStop()
        }
    }

    fun setListeningState(listening: Boolean, partial: String = "") {
        _uiState.update { state ->
            val nextStatus = when {
                state.status == AgentStatus.THINKING ||
                    state.status == AgentStatus.ACTING ||
                    state.status == AgentStatus.AWAITING_CONFIRMATION ||
                    state.status == AgentStatus.RATE_LIMITED ||
                    state.status == AgentStatus.SPEAKING ||
                    state.status == AgentStatus.INTERRUPTED -> state.status
                state.isPaused -> AgentStatus.PAUSED
                listening -> AgentStatus.LISTENING
                else -> AgentStatus.IDLE
            }
            state.copy(
                isListening = listening,
                partialTranscript = partial,
                status = nextStatus
            )
        }
    }

    /**
     * Explicit barge-in handler (only invoked on confirmed speech during TTS or explicit BT/overlay button).
     */
    fun handleBargeIn() {
        val wasActive = activeTaskJob?.isActive == true ||
            taskSession != null ||
            _uiState.value.status == AgentStatus.SPEAKING ||
            _uiState.value.status == AgentStatus.THINKING ||
            _uiState.value.status == AgentStatus.ACTING ||
            _uiState.value.pendingConfirmation != null
        if (!wasActive) return

        voiceManager?.stopSpeaking()
        cancelActiveLoopAndClearSession("barge_in")
        unlockMicAfterTask()

        _uiState.update {
            it.copy(
                status = AgentStatus.INTERRUPTED,
                currentThought = "Interrupted — listening for new command...",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        addLog("Interrupted", "Task cancelled; listening for new command", AgentStatus.INTERRUPTED)

        scope.launch {
            delay(280L)
            _uiState.update { state ->
                if (state.status == AgentStatus.INTERRUPTED && !state.isPaused) {
                    state.copy(status = if (state.isListening) AgentStatus.LISTENING else AgentStatus.IDLE)
                } else {
                    state
                }
            }
        }
    }

    fun togglePause() {
        val nextPaused = !_uiState.value.isPaused
        if (nextPaused) {
            cancelActiveLoopAndClearSession("user_pause")
            voiceManager?.pauseListeningTemporarily()
            _uiState.update {
                it.copy(
                    isPaused = true,
                    micState = MicState.PAUSED,
                    status = AgentStatus.PAUSED,
                    currentThought = "Paused by user"
                )
            }
            addLog("Paused", "Listening and autonomous actions paused", AgentStatus.PAUSED)
        } else {
            _uiState.update {
                it.copy(
                    isPaused = false,
                    status = if (it.isServiceRunning && keystoreManager.isContinuousListenMode()) {
                        AgentStatus.LISTENING
                    } else {
                        AgentStatus.IDLE
                    },
                    currentThought = ""
                )
            }
            if (keystoreManager.isContinuousListenMode()) {
                voiceManager?.resumeListeningIfEnabled()
            }
            addLog("Resumed", "Auto-listening active", AgentStatus.IDLE)
        }
    }

    fun emergencyStop() {
        cancelActiveLoopAndClearSession("explicit_stop")
        voiceManager?.stopSpeaking()
        unlockMicAfterTask()
        _uiState.update {
            it.copy(
                status = if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE,
                currentThought = "Stopped",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        addLog("Emergency Stop", "Active task halted immediately", AgentStatus.IDLE)
    }

    private fun clearSessionOnly(reason: String) {
        if (taskSession != null) {
            safeLogTask("CLEAR reason=$reason step=${taskSession?.stepCount} goal=${taskSession?.normalizedGoal}")
        }
        confirmationDeferred?.cancel()
        confirmationDeferred = null
        taskSession = null
        prevSanitizedNodes = null
        prevPackageName = null
        lastActionHash = 0
        forceFullUiDumpNextStep = false
        forceScreenshotNextStep = false
        FloatingOverlayService.hideConfirmDialog()
        FloatingOverlayService.hideTapIndicator()
        _uiState.update {
            it.copy(
                activeTaskGoal = "",
                activeSubgoals = emptyList(),
                taskPillText = "",
                stagnationCount = 0
            )
        }
    }

    private fun cancelActiveLoopAndClearSession(reason: String) {
        clearSessionOnly(reason)
        activeTaskJob?.cancel()
        activeTaskJob = null
    }

    private fun unlockMicAfterTask() {
        val vm = voiceManager ?: return
        val next = when {
            _uiState.value.isPaused -> MicState.PAUSED
            _uiState.value.isServiceRunning && keystoreManager.isContinuousListenMode() ->
                MicState.LISTENING_FOR_COMMAND
            else -> MicState.PAUSED
        }
        vm.setMicState(next)
    }

    private fun syncSessionToUi(session: TaskSession, micState: MicState = _uiState.value.micState) {
        taskSession = session
        _uiState.update {
            it.copy(
                activeTaskGoal = session.normalizedGoal,
                activeSubgoals = session.subgoals,
                currentStep = session.stepCount,
                maxSteps = session.maxSteps,
                stagnationCount = session.stagnationCount,
                micState = micState,
                taskPillText = session.formatPillText(micState)
            )
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        confirmationDeferred?.complete(approved)
        confirmationDeferred = null
    }

    fun handleVoiceError(message: String) {
        val safe = redactSafe(message)
        _uiState.update { it.copy(lastError = safe, status = AgentStatus.ERROR) }
        addLog("Voice Error", safe, AgentStatus.ERROR)
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList(), lastError = null) }
    }

    fun handleUserCommand(rawCommand: String) {
        val rawTrimmed = rawCommand.trim()
        if (rawTrimmed.isEmpty()) return

        val sanitizedRaw = PrivacySanitizer.sanitizeText(rawTrimmed, maskCurrencyAmounts = true)
        val normalized = IntentNormalizer.normalizeTranscript(sanitizedRaw)
        val lower = normalized.lowercase(Locale.ROOT)

        if (_uiState.value.pendingConfirmation != null) {
            if (isAffirmative(lower)) {
                resolveConfirmation(true)
                return
            } else if (isNegative(lower)) {
                resolveConfirmation(false)
                return
            }
        }

        // Instant zero-API stop/pause controls
        if (lower in setOf("stop", "ruko", "band karo", "cancel", "stop agent", "emergency stop")) {
            emergencyStop()
            speakQuietly("Stopped.")
            return
        }

        if (lower in setOf("pause", "pause agent", "hold", "thamo")) {
            if (!_uiState.value.isPaused) togglePause()
            speakQuietly("Paused.")
            return
        }

        if (_uiState.value.isPaused) {
            addLog("Ignored (Paused)", redactSafe(normalized), AgentStatus.PAUSED)
            return
        }

        val cleanDisplay = redactSafe(normalized)
        _uiState.update { it.copy(lastTranscript = cleanDisplay, lastError = null) }
        addLog("Goal", cleanDisplay, AgentStatus.THINKING)

        // Brand-new command replaces any prior TaskSession & HARD-LOCKS mic during execution
        cancelActiveLoopAndClearSession("new_command")
        voiceManager?.stopSpeaking()
        voiceManager?.setMicState(MicState.EXECUTING_TASK)

        val maxSteps = keystoreManager.getMaxSteps().coerceIn(4, 15).let { maxOf(it, 12) }
        val newSession = TaskSession(
            goal = sanitizedRaw,
            normalizedGoal = normalized,
            subgoals = IntentNormalizer.inferSubgoals(normalized),
            stepCount = 0,
            maxSteps = maxSteps
        )
        syncSessionToUi(newSession, MicState.EXECUTING_TASK)
        safeLogTask("START goal=\"$normalized\" subgoals=${newSession.subgoals} maxSteps=$maxSteps")

        activeTaskJob = scope.launch {
            var speakingFinalReply = false
            try {
                if (tryHandleOfflineShortcut(lower)) {
                    speakingFinalReply = true
                    return@launch
                }
                speakingFinalReply = runAutonomousLoop(newSession)
            } catch (_: CancellationException) {
                safeLogTask("CANCELLED goal=\"$normalized\"")
            } catch (e: Exception) {
                val msg = redactSafe(e.message ?: "Unexpected agent error")
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
                addLog("Error", msg, AgentStatus.ERROR)
                speakingFinalReply = true
                speakAndResume("Error: ${msg.take(100)}")
            } finally {
                if (!speakingFinalReply) {
                    unlockMicAfterTask()
                }
            }
        }
    }

    /**
     * Zero-API offline shortcuts (<5ms local execution).
     */
    private suspend fun tryHandleOfflineShortcut(lower: String): Boolean {
        val a11y = ScreenControlAccessibilityService.instance

        if (lower == "status" || lower.contains("agent status") || lower.contains("kya chal raha") ||
            lower.contains("what's your status") || lower.contains("what is your status")
        ) {
            val s = _uiState.value
            val bt = if (s.btDiagnostics.btMicRouteActive) "Bluetooth mic active" else "Fallback mic"
            val mode = s.captureModeLabel
            val route = s.activeRouteLabel
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Ready. $bt, $mode mode. Route: $route.")
            return true
        }

        if (lower == "test bt" || lower.contains("bluetooth test") || lower.contains("test bluetooth") ||
            lower.contains("bt test")
        ) {
            clearSessionOnly("bt_test")
            activeTaskJob = null
            if (voiceManager == null) {
                finishWithSpeech("Start Agent Service first to run Bluetooth audio test.")
            } else {
                addLog("BT Test", "Running Bluetooth mic & speaker test", AgentStatus.SPEAKING)
                voiceManager?.runBluetoothAudioTest()
            }
            return true
        }

        if (lower.contains("volume up") || lower.contains("awaaz badhao") || lower.contains("awaj badhao") ||
            lower.contains("sound badhao")
        ) {
            adjustVolume(AudioManager.ADJUST_RAISE)
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Volume badha diya.")
            return true
        }
        if (lower.contains("volume down") || lower.contains("awaaz kam") || lower.contains("awaj kam") ||
            lower.contains("sound kam")
        ) {
            adjustVolume(AudioManager.ADJUST_LOWER)
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Volume kam kar diya.")
            return true
        }

        if (lower.contains("wifi setting") || lower.contains("wi-fi setting") || lower == "wifi" || lower == "wi-fi") {
            openSettingsSafe(Settings.ACTION_WIFI_SETTINGS)
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Wi-Fi settings khol di.")
            return true
        }
        if (lower.contains("bluetooth setting") || lower == "bluetooth") {
            openSettingsSafe(Settings.ACTION_BLUETOOTH_SETTINGS)
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Bluetooth settings khol di.")
            return true
        }

        if (lower.contains("time kya") || lower.contains("what time") || lower == "time" ||
            lower.contains("kitne baje") || lower.contains("samay kya")
        ) {
            val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            clearSessionOnly("offline_done")
            activeTaskJob = null
            finishWithSpeech("Abhi $timeStr hua hai.")
            return true
        }

        if (lower in setOf("go home", "home jao", "home screen", "home")) {
            clearSessionOnly("offline_done")
            activeTaskJob = null
            if (isDeviceLocked()) {
                finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                return true
            }
            if (a11y != null) {
                a11y.performHome()
                finishWithSpeech("Home screen par aa gaye.")
                return true
            }
        }
        if (lower in setOf("go back", "back jao", "peeche jao", "back")) {
            clearSessionOnly("offline_done")
            activeTaskJob = null
            if (isDeviceLocked()) {
                finishWithSpeech("Phone lock hai. Pehle unlock kijiye.")
                return true
            }
            if (a11y != null) {
                a11y.performBack()
                finishWithSpeech("Back kar diya.")
                return true
            }
        }

        if (isNotificationQuery(lower)) {
            clearSessionOnly("offline_done")
            activeTaskJob = null
            if (!keystoreManager.isAllowReadMessages()) {
                finishWithSpeech("Privacy Shield on hai. Messages padhne ke liye Privacy Settings mein Allow Reading Messages on kijiye.")
                return true
            }
            if (!SmartNotificationListener.isNotificationAccessEnabled(context)) {
                finishWithSpeech("Notification Access enable nahi hai. Setup tab se ise on kijiye.")
                return true
            }
            val filterSms = lower.contains("sms") || lower.contains("otp")
            finishWithSpeech(SmartNotificationListener.formatSpokenSummary(limit = 4, filterSmsOnly = filterSms))
            return true
        }

        return false
    }

    /**
     * Persistent multi-step autonomous loop. Returns true if final TTS reply is now speaking
     * (so VoiceManager transitions SPEAKING_TTS -> LISTENING_FOR_COMMAND on finish).
     */
    private suspend fun runAutonomousLoop(initialSession: TaskSession): Boolean {
        if (keystoreManager.getConfiguredProvidersInPriorityOrder().isEmpty()) {
            val msg = "Koi API key configured nahi hai. API tab mein Gemini, Groq, ya OpenRouter ki key add kijiye."
            clearSessionOnly("no_api_key")
            activeTaskJob = null
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
            addLog("Missing Key", msg, AgentStatus.ERROR)
            speakAndResume(msg)
            return true
        }

        var session = initialSession
        val history = mutableListOf<StepMemory>()
        val lowerCmd = session.normalizedGoal.lowercase(Locale.ROOT)
        val isVisualQuestion = isVisualQuery(lowerCmd)
        val includeNotifContext = isNotificationQuery(lowerCmd) && keystoreManager.isAllowReadMessages()

        var step = 1
        while (step <= session.maxSteps) {
            // Re-lock mic explicitly on every step (defensive against external state drift)
            voiceManager?.setMicState(MicState.EXECUTING_TASK)

            session = session.copy(stepCount = step)
            syncSessionToUi(session, MicState.EXECUTING_TASK)

            val stepStartMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    rateLimitCountdownSec = 0L,
                    currentThought = "Step $step/${session.maxSteps} · Goal: ${IntentNormalizer.compactGoalLabel(session.normalizedGoal, 24)}"
                )
            }

            val locked = isDeviceLocked()
            val a11y = ScreenControlAccessibilityService.instance
            val snapshot = a11y?.extractUiSnapshot(
                strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                allowMessages = keystoreManager.isAllowReadMessages(),
                customBlockedPackages = keystoreManager.getCustomBlockedPackages(),
                overriddenPackages = keystoreManager.getOverriddenPackages()
            )
            val screenW = snapshot?.screenWidth ?: context.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val screenH = snapshot?.screenHeight ?: context.resources.displayMetrics.heightPixels.coerceAtLeast(1)

            // Update lastPackage WITHOUT clearing TaskSession!
            val pkgChanged = snapshot?.packageName != null && snapshot.packageName != session.lastPackage
            if (pkgChanged) {
                safeLogTask("PKG_CHANGE step=$step ${session.lastPackage} -> ${snapshot?.packageName} (goal KEPT: \"${session.normalizedGoal}\")")
                session = session.copy(lastPackage = snapshot?.packageName)
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
            }

            // Drain any queued action from a compound `steps[]` sequence before spending an API call
            val queuedAction: AgentAction? = if (session.pendingSteps.isNotEmpty()) {
                val next = session.pendingSteps.first()
                session = session.copy(pendingSteps = session.pendingSteps.drop(1))
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                next
            } else {
                null
            }

            val actionToRun: AgentAction
            val viaLabel: String
            if (queuedAction != null) {
                actionToRun = queuedAction
                viaLabel = "queued"
            } else {
                enforceSlidingWindowRpm(keystoreManager.getMaxRequestsPerMinute())

                val uiPayload = when {
                    snapshot == null -> "[]"
                    snapshot.privacyBlockedReason != null -> "[]"
                    step == 1 || forceFullUiDumpNextStep || snapshot.packageName != prevPackageName ->
                        snapshot.sanitizedUiJson
                    else -> PrivacySanitizer.diffUiNodesJson(prevSanitizedNodes, snapshot.sanitizedNodes, maxChars = 3000)
                }
                forceFullUiDumpNextStep = false

                if (snapshot != null && snapshot.privacyBlockedReason == null) {
                    prevSanitizedNodes = snapshot.sanitizedNodes
                    prevPackageName = snapshot.packageName
                } else if (snapshot?.privacyBlockedReason != null) {
                    prevSanitizedNodes = null
                    prevPackageName = null
                }

                // Tiered Vision Guard: UI-tree primary; cached 720px/60% cascade on visual Q, sparse UI, OR stagnation recovery!
                val needScreenshot = keystoreManager.isVisualFallbackEnabled() &&
                    snapshot?.privacyBlockedReason == null &&
                    !locked &&
                    (forceScreenshotNextStep || isVisualQuestion || (snapshot?.meaningfulNodeCount ?: 0) <= 3)
                forceScreenshotNextStep = false

                val screenshotBase64 = if (needScreenshot && snapshot != null) {
                    val cap = screenCaptureManager.captureWithCascade(
                        screenHash = snapshot.uiHash,
                        sensitiveBounds = snapshot.sensitiveBounds,
                        screenWidth = screenW,
                        screenHeight = screenH
                    )
                    updateCaptureStatus(screenCaptureManager.blockedBanner.value, cap.modeUsed)
                    if (cap.blockedNotice != null) {
                        addLog("Capture Fallback", cap.blockedNotice, AgentStatus.IDLE)
                        speakQuietly(cap.blockedNotice)
                    }
                    cap.jpegBase64
                } else {
                    null
                }

                val notificationsText = if (includeNotifContext && SmartNotificationListener.isNotificationAccessEnabled(context)) {
                    SmartNotificationListener.formatForPrompt(limit = 6)
                } else {
                    null
                }

                val request = AgentRequest(
                    userCommand = session.normalizedGoal,
                    sanitizedUiJson = uiPayload,
                    screenshotJpegBase64 = screenshotBase64,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    currentPackage = snapshot?.packageName,
                    isLocked = locked,
                    notificationsSummary = notificationsText,
                    history = history.toList(),
                    privacyBlockedReason = snapshot?.privacyBlockedReason,
                    stepNumber = step,
                    maxSteps = session.maxSteps,
                    preferredLanguage = keystoreManager.getSpeechLanguage(),
                    activeGoal = session.normalizedGoal,
                    subgoals = session.subgoals,
                    stagnationCount = session.stagnationCount
                )

                recordApiTimestamp()
                val result = modelRouter.executeWithFailover(
                    request = request,
                    requireVision = screenshotBase64 != null,
                    onRouteAttempt = { routeLabel ->
                        _uiState.update { it.copy(currentThought = "Step $step via $routeLabel...") }
                    }
                )

                when (result) {
                    is LlmResult.RateLimited -> {
                        val msg = redactSafe(result.message)
                        clearSessionOnly("rate_limited")
                        activeTaskJob = null
                        _uiState.update {
                            it.copy(
                                status = AgentStatus.RATE_LIMITED,
                                rateLimitCountdownSec = result.retryAfterSeconds,
                                lastError = msg,
                                currentThought = msg
                            )
                        }
                        addLog("Cooldown", msg, AgentStatus.RATE_LIMITED)
                        speakAndResume("Saare providers par rate limit hai. ${result.retryAfterSeconds} second baad try kijiye.")
                        return true
                    }
                    is LlmResult.AuthError, is LlmResult.ModelUnavailable, is LlmResult.ServerSpike, is LlmResult.Error -> {
                        val rawMsg = when (result) {
                            is LlmResult.AuthError -> result.message
                            is LlmResult.ModelUnavailable -> result.message
                            is LlmResult.ServerSpike -> result.message
                            is LlmResult.Error -> result.message
                            else -> "Unknown provider error"
                        }
                        val safeMsg = redactSafe(rawMsg)
                        clearSessionOnly("llm_error")
                        activeTaskJob = null
                        _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = safeMsg, currentThought = safeMsg) }
                        addLog("AI Error", safeMsg, AgentStatus.ERROR)
                        speakAndResume(safeMsg.take(120))
                        return true
                    }
                    is LlmResult.Success -> {
                        actionToRun = result.action
                        viaLabel = result.usedProvider?.shortName ?: "AI"
                        if (actionToRun.subgoals.isNotEmpty()) {
                            session = session.copy(subgoals = actionToRun.subgoals)
                        }
                        if (actionToRun.nextSteps.isNotEmpty()) {
                            session = session.copy(pendingSteps = actionToRun.nextSteps)
                            safeLogTask("QUEUED ${actionToRun.nextSteps.size} follow-up steps after ${actionToRun.action}")
                        }
                        syncSessionToUi(session, MicState.EXECUTING_TASK)
                    }
                }
            }

            val stepMs = System.currentTimeMillis() - stepStartMs
            _uiState.update {
                it.copy(
                    status = AgentStatus.ACTING,
                    lastStepLatencyMs = stepMs,
                    currentThought = actionToRun.thought.ifBlank { actionToRun.action.name }
                )
            }
            addLog(
                "Step $step/${session.maxSteps}: ${actionToRun.action.name} ($viaLabel, ${stepMs}ms)",
                redactSafe(actionToRun.thought.ifBlank { actionToRun.speakMessage ?: actionToRun.text ?: "" }),
                AgentStatus.ACTING
            )
            safeLogTask("STEP $step/${session.maxSteps} action=${actionToRun.action} pkg=${snapshot?.packageName} stag=${session.stagnationCount} goal=\"${session.normalizedGoal}\"")

            // Guard against premature DONE right after OPEN_APP before target screen is observed
            if (actionToRun.action == AgentActionType.DONE &&
                session.openedTargetApp &&
                !session.searchSubmitted &&
                IntentNormalizer.requiresPostOpenAction(session.normalizedGoal) &&
                (a11y?.hasSearchResultsOrPlaybackHint() != true) &&
                session.prematureDoneRejects < 2
            ) {
                session = session.copy(
                    prematureDoneRejects = session.prematureDoneRejects + 1,
                    pendingSteps = emptyList()
                )
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
                forceScreenshotNextStep = true
                history.add(
                    StepMemory(
                        step,
                        "DONE(rejected)",
                        "App opened but goal not finished yet — find search icon/box and search/play!"
                    )
                )
                safeLogTask("REJECT_PREMATURE_DONE step=$step rejectCount=${session.prematureDoneRejects}")
                addLog("Continuing Goal", "Target screen not ready yet — searching next step", AgentStatus.THINKING)
                step++
                continue
            }

            lastActionHash = snapshot?.uiHash ?: 0
            val execOutcome = executeAction(actionToRun, locked, step, history, session)
            session = execOutcome.updatedSession
            syncSessionToUi(session, MicState.EXECUTING_TASK)

            if (execOutcome.finishedWithSpeech != null) {
                clearSessionOnly("done")
                activeTaskJob = null
                finishWithSpeech(execOutcome.finishedWithSpeech)
                return true
            }
            if (!execOutcome.continueLoop) {
                clearSessionOnly("halted")
                activeTaskJob = null
                return false
            }

            // If a compound action step failed, flush remaining queued actions and re-plan from live screen
            if (!execOutcome.stepSucceeded && session.pendingSteps.isNotEmpty()) {
                session = session.copy(pendingSteps = emptyList())
                syncSessionToUi(session, MicState.EXECUTING_TASK)
                forceFullUiDumpNextStep = true
            }

            // Post-action settling: OPEN_APP waits 1500-2500ms + safe popup dismiss!
            when (actionToRun.action) {
                AgentActionType.OPEN_APP -> {
                    val settledPkg = waitAfterAppLaunch(
                        previousPkg = snapshot?.packageName,
                        minSettleMs = 1600L,
                        maxWaitMs = 2500L
                    )
                    if (settledPkg != null) {
                        session = session.copy(lastPackage = settledPkg)
                        syncSessionToUi(session, MicState.EXECUTING_TASK)
                    }
                    val dismissed = a11y?.dismissSafePopupIfPresent()
                    if (dismissed != null) {
                        safeLogTask("DISMISSED safe popup \"$dismissed\" after OPEN_APP")
                        addLog("Popup Dismissed", "Closed safe \"$dismissed\" dialog", AgentStatus.ACTING)
                        delay(450L)
                    }
                    forceFullUiDumpNextStep = true
                    step++
                    continue
                }
                AgentActionType.SEARCH_GOOGLE -> {
                    waitForScreenTransition(lastActionHash, maxWaitMs = 1800L)
                    forceFullUiDumpNextStep = true
                }
                AgentActionType.WAIT -> {
                    // Already slept inside executeAction
                    forceFullUiDumpNextStep = true
                }
                AgentActionType.TAP, AgentActionType.LONG_PRESS, AgentActionType.TYPE,
                AgentActionType.IME_SEARCH, AgentActionType.SWIPE -> {
                    val changed = waitForScreenTransition(lastActionHash, maxWaitMs = 650L)
                    if (!changed && lastActionHash != 0) {
                        session = session.copy(stagnationCount = session.stagnationCount + 1)
                        safeLogTask("STAGNATION count=${session.stagnationCount} after ${actionToRun.action}")
                        if (session.stagnationCount == 1) {
                            forceFullUiDumpNextStep = true
                        } else if (session.stagnationCount >= 2) {
                            // Automatic strategy switch when UI hash stays identical for 2 steps!
                            val recovered = applyStagnationRecovery(a11y, session, screenW, screenH, step, history)
                            session = recovered
                            forceFullUiDumpNextStep = true
                            forceScreenshotNextStep = true
                        }
                    } else if (changed) {
                        session = session.copy(stagnationCount = 0)
                    }
                    syncSessionToUi(session, MicState.EXECUTING_TASK)
                }
                else -> Unit
            }

            step++
        }

        val limitMsg = "Max step limit (${session.maxSteps}) reached for \"${IntentNormalizer.compactGoalLabel(session.normalizedGoal, 30)}\"."
        clearSessionOnly("max_steps")
        activeTaskJob = null
        _uiState.update { it.copy(status = AgentStatus.IDLE, currentThought = limitMsg, currentStep = 0) }
        addLog("Step Limit", limitMsg, AgentStatus.IDLE)
        speakAndResume("Safety step limit poora ho gaya. Kya main aage try karoon?")
        return true
    }

    /**
     * Automatic strategy pivot when UI hash stays identical for 2+ steps after tap/type.
     */
    private suspend fun applyStagnationRecovery(
        a11y: ScreenControlAccessibilityService?,
        session: TaskSession,
        screenW: Int,
        screenH: Int,
        step: Int,
        history: MutableList<StepMemory>
    ): TaskSession {
        if (a11y == null) return session.copy(stagnationCount = 0)
        var s = session

        // 1. Safe popup blocking the screen?
        val dismissed = a11y.dismissSafePopupIfPresent()
        if (dismissed != null) {
            history.add(StepMemory(step, "RECOVERY_DISMISS($dismissed)", "closed popup"))
            delay(400L)
            return s.copy(stagnationCount = 0)
        }

        // 2. Try focusing editable input directly if search hasn't been submitted yet
        if (!s.searchSubmitted && a11y.focusFirstEditableField()) {
            history.add(StepMemory(step, "RECOVERY_FOCUS_INPUT", "focused editable field"))
            delay(300L)
            return s.copy(stagnationCount = 0)
        }

        // 3. Try top search icon coordinates from UI tree (VidMate/YouTube home screen)
        if (!s.searchSubmitted) {
            val icon = a11y.findTopSearchIcon()
            if (icon != null) {
                FloatingOverlayService.showTapIndicator(icon.first, icon.second)
                delay(160L)
                a11y.performTap(icon.first, icon.second)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "RECOVERY_TAP_SEARCH(${icon.first},${icon.second})", "tapped search icon"))
                delay(500L)
                return s.copy(stagnationCount = 0)
            }
        }

        // 4. One-time PRESS_BACK to dismiss an opaque splash/overlay banner
        if (s.openedTargetApp && !s.backTriedForOverlay) {
            a11y.performBack()
            history.add(StepMemory(step, "RECOVERY_BACK", "dismissed possible overlay"))
            delay(500L)
            return s.copy(backTriedForOverlay = true, stagnationCount = 0)
        }

        // 5. Fallback swipe + next step forced screenshot capture
        val ok = a11y.performSwipe(screenW / 2, (screenH * 0.72f).toInt(), screenW / 2, (screenH * 0.30f).toInt())
        history.add(StepMemory(step, "RECOVERY_SWIPE", if (ok) "scrolled + screenshot queued" else "failed"))
        return s.copy(stagnationCount = 0, pendingSteps = emptyList())
    }

    private suspend fun waitAfterAppLaunch(
        previousPkg: String?,
        minSettleMs: Long,
        maxWaitMs: Long
    ): String? {
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y == null) {
            delay(minSettleMs)
            return null
        }
        val start = System.currentTimeMillis()
        val deadline = start + maxWaitMs
        var detectedPkg: String? = null
        while (System.currentTimeMillis() < deadline) {
            val curr = a11y.getCurrentRootPackage()
            if (curr != null && curr != previousPkg && curr != context.packageName) {
                detectedPkg = curr
                break
            }
            delay(150L)
        }
        // Let splash/activity transition settle (1500-2500ms total window)
        val elapsed = System.currentTimeMillis() - start
        val remaining = (minSettleMs - elapsed).coerceAtLeast(if (detectedPkg != null) 1100L else 0L)
        if (remaining > 0L) {
            val capped = remaining.coerceAtMost((deadline - System.currentTimeMillis()).coerceAtLeast(0L))
            if (capped > 0L) delay(capped)
        }
        return a11y.getCurrentRootPackage() ?: detectedPkg
    }

    private suspend fun enforceSlidingWindowRpm(maxRpm: Int) {
        val cap = maxRpm.coerceIn(2, 30)
        val now = System.currentTimeMillis()
        while (requestTimestampsMs.isNotEmpty() && now - requestTimestampsMs.first() > 60_000L) {
            requestTimestampsMs.removeFirst()
        }
        if (requestTimestampsMs.size >= cap) {
            val oldest = requestTimestampsMs.first()
            val waitMs = (60_000L - (now - oldest)).coerceAtLeast(150L)
            delay(waitMs)
        } else if (requestTimestampsMs.isNotEmpty()) {
            val sinceLast = now - requestTimestampsMs.last()
            if (sinceLast < 180L) {
                delay(180L - sinceLast)
            }
        }
    }

    private fun recordApiTimestamp() {
        requestTimestampsMs.addLast(System.currentTimeMillis())
        while (requestTimestampsMs.size > 60) {
            requestTimestampsMs.removeFirst()
        }
    }

    private suspend fun waitForScreenTransition(previousHash: Int, maxWaitMs: Long): Boolean {
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y == null) {
            delay(minOf(maxWaitMs, 300L))
            return true
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        delay(110L)
        while (System.currentTimeMillis() < deadline) {
            val currentHash = a11y.peekScreenHash()
            if (previousHash != 0 && currentHash != 0 && currentHash != previousHash) {
                return true
            }
            delay(80L)
        }
        return false
    }

    private data class ExecOutcome(
        val continueLoop: Boolean,
        val stepSucceeded: Boolean,
        val updatedSession: TaskSession,
        val finishedWithSpeech: String? = null
    )

    private suspend fun executeAction(
        action: AgentAction,
        isLocked: Boolean,
        step: Int,
        history: MutableList<StepMemory>,
        session: TaskSession
    ): ExecOutcome {
        val a11y = ScreenControlAccessibilityService.instance

        val requiresUnlock = action.action in setOf(
            AgentActionType.TAP,
            AgentActionType.LONG_PRESS,
            AgentActionType.SWIPE,
            AgentActionType.TYPE,
            AgentActionType.IME_SEARCH,
            AgentActionType.PRESS_BACK,
            AgentActionType.PRESS_HOME,
            AgentActionType.OPEN_APP
        )
        if (isLocked && requiresUnlock) {
            return ExecOutcome(false, false, session, "Phone lock hai. Is action ke liye pehle screen unlock kijiye.")
        }

        return when (action.action) {
            AgentActionType.DONE -> {
                val msg = action.speakMessage?.takeIf { it.isNotBlank() } ?: action.thought.ifBlank { "Done." }
                ExecOutcome(false, true, session, msg)
            }
            AgentActionType.SPEAK -> {
                ExecOutcome(false, true, session, action.speakMessage ?: action.text ?: "Okay.")
            }
            AgentActionType.WAIT -> {
                val ms = (action.waitMs ?: 1500L).coerceIn(300L, 4000L)
                delay(ms)
                history.add(StepMemory(step, "WAIT(${ms}ms)", "waited"))
                ExecOutcome(true, true, session)
            }
            AgentActionType.READ_NOTIFICATIONS -> {
                val msg = when {
                    !keystoreManager.isAllowReadMessages() ->
                        "Messages read karna Privacy Settings mein band hai."
                    !SmartNotificationListener.isNotificationAccessEnabled(context) ->
                        "Notification Access enable nahi hai."
                    else -> SmartNotificationListener.formatSpokenSummary(limit = 5)
                }
                ExecOutcome(false, true, session, msg)
            }
            AgentActionType.SEARCH_GOOGLE -> {
                val query = TypingEngine.extractSmartQuery(
                    IntentNormalizer.normalizeTranscript(action.text?.trim().orEmpty())
                )
                if (query.isEmpty()) {
                    return ExecOutcome(false, false, session, "Search query empty thi.")
                }
                launchGoogleSearch(query)
                history.add(StepMemory(step, "SEARCH_GOOGLE($query)", "Opened search results"))
                ExecOutcome(true, true, session.copy(searchSubmitted = true))
            }
            AgentActionType.OPEN_APP -> {
                val targetName = IntentNormalizer.normalizeTranscript(action.text.orEmpty()).ifBlank { action.packageName.orEmpty() }
                val launched = launchApp(action.packageName, targetName)
                if (!launched) {
                    val target = action.packageName ?: targetName.ifBlank { "app" }
                    history.add(StepMemory(step, "OPEN_APP($target)", "Failed - not found"))
                    ExecOutcome(false, false, session, "$target app nahi mila.")
                } else {
                    history.add(StepMemory(step, "OPEN_APP(${action.packageName ?: targetName})", "Launched — continue toward goal!"))
                    ExecOutcome(
                        continueLoop = true,
                        stepSucceeded = true,
                        updatedSession = session.copy(openedTargetApp = true, backTriedForOverlay = false)
                    )
                }
            }
            AgentActionType.PRESS_BACK -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performBack()
                history.add(StepMemory(step, "PRESS_BACK", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.PRESS_HOME -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performHome()
                history.add(StepMemory(step, "PRESS_HOME", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.IME_SEARCH -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val ok = a11y.performImeSearch()
                history.add(StepMemory(step, "IME_SEARCH", if (ok) "submitted" else "failed"))
                ExecOutcome(true, ok, if (ok) session.copy(searchSubmitted = true) else session)
            }
            AgentActionType.TAP, AgentActionType.LONG_PRESS -> {
                if (a11y == null) {
                    return ExecOutcome(false, false, session, "Accessibility Service band hai. Setup tab se enable kijiye.")
                }
                val x = action.x ?: return ExecOutcome(false, false, session)
                val y = action.y ?: return ExecOutcome(false, false, session)

                val targetLabel = a11y.inspectLabelAt(x, y)
                val keyword = AppBlocklist.findDestructiveKeyword(targetLabel)
                    ?: AppBlocklist.findDestructiveKeyword(action.thought)
                if (keyword != null) {
                    val approved = requestUserConfirmation(action, targetLabel.ifBlank { action.thought }, keyword)
                    if (!approved) {
                        return ExecOutcome(false, false, session, "Action cancel kar diya gaya.")
                    }
                }

                FloatingOverlayService.showTapIndicator(x, y)
                delay(180L)
                val ok = if (action.action == AgentActionType.LONG_PRESS) {
                    a11y.performLongPress(x, y)
                } else {
                    a11y.performTap(x, y)
                }
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "${action.action.name}($x,$y)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.SWIPE -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val x1 = action.x ?: return ExecOutcome(false, false, session)
                val y1 = action.y ?: return ExecOutcome(false, false, session)
                val x2 = action.endX ?: return ExecOutcome(false, false, session)
                val y2 = action.endY ?: return ExecOutcome(false, false, session)
                FloatingOverlayService.showTapIndicator(x1, y1)
                delay(120L)
                val ok = a11y.performSwipe(x1, y1, x2, y2)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "SWIPE($x1,$y1->$x2,$y2)", if (ok) "ok" else "failed"))
                ExecOutcome(true, ok, session)
            }
            AgentActionType.TYPE -> {
                if (a11y == null) return ExecOutcome(false, false, session, "Accessibility Service band hai.")
                val normalizedText = IntentNormalizer.normalizeTranscript(action.text.orEmpty())
                val shouldSubmit = action.submit ?: true
                val res = a11y.performSmartType(
                    text = normalizedText,
                    submit = shouldSubmit,
                    strictPrivacyMode = keystoreManager.isStrictPrivacyMode(),
                    clearClipboardAfterPaste = keystoreManager.isClearClipboardAfterPaste()
                )
                val submitted = if (res.success && shouldSubmit && !res.submitted) {
                    a11y.performImeSearch()
                } else {
                    res.submitted
                }
                val logDetail = if (res.success) {
                    "\"${res.finalText.take(30)}\" via ${res.strategyUsed}${if (submitted) " + IME_SEARCH" else ""}"
                } else {
                    res.blockedReason ?: "failed"
                }
                history.add(StepMemory(step, "TYPE(${res.finalText.take(20)})", logDetail))
                if (!res.success) {
                    // Don't terminate the whole task if search box just wasn't open yet; let stagnation/model tap search icon!
                    if (res.strategyUsed == "blocked") {
                        return ExecOutcome(false, false, session, res.blockedReason ?: "Blocked by Privacy Shield.")
                    }
                    val icon = a11y.findTopSearchIcon()
                    if (icon != null) {
                        FloatingOverlayService.showTapIndicator(icon.first, icon.second)
                        delay(160L)
                        a11y.performTap(icon.first, icon.second)
                        FloatingOverlayService.hideTapIndicator()
                        delay(450L)
                        history.add(StepMemory(step, "AUTO_TAP_SEARCH(${icon.first},${icon.second})", "opening search box"))
                    }
                    return ExecOutcome(true, false, session)
                }
                ExecOutcome(
                    continueLoop = true,
                    stepSucceeded = true,
                    updatedSession = if (submitted) session.copy(searchSubmitted = true) else session
                )
            }
        }
    }

    private suspend fun requestUserConfirmation(
        action: AgentAction,
        targetLabel: String,
        matchedKeyword: String
    ): Boolean {
        val cleanLabel = redactSafe(PrivacySanitizer.sanitizeText(targetLabel.take(60), maskCurrencyAmounts = false))
        val summary = "Safety Check: Allow tapping \"$cleanLabel\"? (Detected: $matchedKeyword)"
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred

        _uiState.update {
            it.copy(
                status = AgentStatus.AWAITING_CONFIRMATION,
                pendingConfirmation = PendingConfirmation(action, cleanLabel, matchedKeyword, summary),
                currentThought = summary
            )
        }
        addLog("Safety Gate", summary, AgentStatus.AWAITING_CONFIRMATION)
        FloatingOverlayService.showConfirmDialog(summary)
        speakQuietly("Savdhan! Kya main $cleanLabel par tap karoon? Haan ya Nahi boliye.")

        val result = withTimeoutOrNull(30_000L) { deferred.await() } ?: false
        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        return result
    }

    private fun adjustVolume(direction: Int) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        } catch (_: Exception) {
        }
    }

    private fun openSettingsSafe(action: String) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    private fun launchGoogleSearch(query: String) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val browserIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=$encoded")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra("query", query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            if (searchIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(searchIntent)
            } else {
                context.startActivity(browserIntent)
            }
        } catch (_: Exception) {
            try {
                context.startActivity(browserIntent)
            } catch (_: Exception) {
            }
        }
    }

    private fun launchApp(packageName: String?, appNameHint: String?): Boolean {
        val pm = context.packageManager

        if (!packageName.isNullOrBlank()) {
            val intent = pm.getLaunchIntentForPackage(packageName.trim())
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    context.startActivity(intent)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }

        val query = (appNameHint ?: packageName).orEmpty().trim().lowercase(Locale.ROOT)
        val compactQuery = IntentNormalizer.compactAppKey(query)
        if (query.isBlank()) return false

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT) == query
        } ?: apps.firstOrNull {
            IntentNormalizer.compactAppKey(it.loadLabel(pm).toString()) == compactQuery && compactQuery.isNotEmpty()
        } ?: apps.firstOrNull {
            val labelLower = it.loadLabel(pm).toString().lowercase(Locale.ROOT)
            val labelCompact = IntentNormalizer.compactAppKey(labelLower)
            val pkgLower = it.activityInfo.packageName.lowercase(Locale.ROOT)
            labelLower.contains(query) ||
                (compactQuery.length >= 3 && labelCompact.contains(compactQuery)) ||
                pkgLower.contains(compactQuery.ifEmpty { query })
        } ?: return false

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun finishWithSpeech(message: String) {
        val clean = redactSafe(PrivacySanitizer.sanitizeText(message, maskCurrencyAmounts = false))
        _uiState.update { it.copy(status = AgentStatus.SPEAKING, currentThought = clean, currentStep = 0) }
        addLog("Assistant", clean, AgentStatus.SPEAKING)
        speakAndResume(clean)
    }

    private fun speakAndResume(message: String) {
        val vm = voiceManager
        val idleStatus = when {
            _uiState.value.isPaused -> AgentStatus.PAUSED
            _uiState.value.isServiceRunning && keystoreManager.isContinuousListenMode() -> AgentStatus.LISTENING
            else -> AgentStatus.IDLE
        }
        if (vm != null && keystoreManager.isSpeakThoughtEnabled()) {
            vm.speak(redactSafe(message)) {
                _uiState.update { state ->
                    if (state.status == AgentStatus.SPEAKING) state.copy(status = idleStatus) else state
                }
            }
        } else {
            _uiState.update { it.copy(status = idleStatus) }
            unlockMicAfterTask()
        }
    }

    private fun speakQuietly(message: String) {
        voiceManager?.speak(redactSafe(message))
    }

    private fun isDeviceLocked(): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    private fun isVisualQuery(lower: String): Boolean {
        return lower.contains("screen par") ||
            lower.contains("screen pe") ||
            lower.contains("kya dikh raha") ||
            lower.contains("what is on screen") ||
            lower.contains("what's on screen") ||
            lower.contains("describe screen") ||
            lower.contains("describe this") ||
            lower.contains("read this image") ||
            lower.contains("look at screen")
    }

    private fun isNotificationQuery(lower: String): Boolean {
        return lower.contains("kiska message") ||
            lower.contains("message aya") ||
            lower.contains("message aaya") ||
            lower.contains("who messaged") ||
            lower.contains("last sms") ||
            lower.contains("latest sms") ||
            lower.contains("mera sms") ||
            lower.contains("notification") ||
            lower.contains("read messages")
    }

    private fun isAffirmative(lower: String): Boolean {
        return lower in setOf("yes", "haan", "ha", "han", "ok", "okay", "confirm", "kar do", "proceed")
    }

    private fun isNegative(lower: String): Boolean {
        return lower in setOf("no", "nahi", "na", "cancel", "stop", "mat karo", "ruko")
    }

    private fun redactSafe(raw: String): String {
        return SecretRedactor.redact(raw, keystoreManager.getAllConfiguredKeysForRedaction())
    }

    private fun safeLogTask(msg: String) {
        try {
            Log.i("SporkTask", redactSafe(msg))
        } catch (_: Exception) {
        }
    }

    private fun addLog(title: String, detail: String, status: AgentStatus) {
        val entry = CommandLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            title = redactSafe(title),
            detail = redactSafe(PrivacySanitizer.sanitizeText(detail, maskCurrencyAmounts = true)),
            status = status
        )
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(20))
        }
    }
}
