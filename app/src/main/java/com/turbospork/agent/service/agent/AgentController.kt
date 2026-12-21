package com.turbospork.agent.service.agent

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.turbospork.agent.data.api.AgentAction
import com.turbospork.agent.data.api.AgentActionType
import com.turbospork.agent.data.api.AgentRequest
import com.turbospork.agent.data.api.LlmClient
import com.turbospork.agent.data.api.LlmResult
import com.turbospork.agent.data.api.StepMemory
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.KeystoreManager
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService
import com.turbospork.agent.service.media.ScreenCaptureManager
import com.turbospork.agent.service.notification.SmartNotificationListener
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Central autonomous agent orchestrator:
 * - Free local fast-path commands (stop, home, back, time, on-demand sanitized notifications)
 * - Free-tier rate limiting (RPM pacing + HTTP 429 exponential backoff)
 * - Hybrid screen understanding (compact UI tree first; redacted JPEG screenshot fallback only when needed)
 * - Hard step loop cap (default 12, max 15)
 * - Destructive-action confirmation gate (Pay, Transfer, Delete, Uninstall, Factory Reset, etc.)
 * - KeyguardManager lock-screen awareness
 * - Instant 1-tap emergency stop canceling every ongoing job immediately
 */
class AgentController(
    private val context: Context,
    private val keystoreManager: KeystoreManager,
    val screenCaptureManager: ScreenCaptureManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val logIdCounter = AtomicLong(1L)

    @Volatile
    private var activeTaskJob: Job? = null

    @Volatile
    private var lastApiCallAtMs: Long = 0L

    @Volatile
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var voiceManager: VoiceManager? = null

    private val _uiState = MutableStateFlow(
        AgentUiState(maxSteps = keystoreManager.getMaxSteps())
    )
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    fun attachVoiceManager(manager: VoiceManager) {
        voiceManager = manager
        manager.setLanguage(keystoreManager.getSpeechLanguage())
    }

    fun detachVoiceManager() {
        voiceManager = null
    }

    fun setServiceRunning(running: Boolean) {
        _uiState.update {
            it.copy(
                isServiceRunning = running,
                status = if (running) (if (it.isPaused) AgentStatus.PAUSED else AgentStatus.LISTENING) else AgentStatus.IDLE,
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
                    state.status == AgentStatus.SPEAKING -> state.status
                state.isPaused -> AgentStatus.PAUSED
                listening -> AgentStatus.LISTENING
                state.isServiceRunning -> AgentStatus.IDLE
                else -> AgentStatus.IDLE
            }
            state.copy(
                isListening = listening,
                partialTranscript = partial,
                status = nextStatus
            )
        }
    }

    fun togglePause() {
        val nextPaused = !_uiState.value.isPaused
        if (nextPaused) {
            cancelActiveLoop()
            voiceManager?.pauseListeningTemporarily()
            _uiState.update {
                it.copy(
                    isPaused = true,
                    status = AgentStatus.PAUSED,
                    currentThought = "Paused by user"
                )
            }
            addLog("Paused", "Listening and autonomous actions paused", AgentStatus.PAUSED)
        } else {
            _uiState.update {
                it.copy(
                    isPaused = false,
                    status = if (it.isServiceRunning) AgentStatus.LISTENING else AgentStatus.IDLE,
                    currentThought = ""
                )
            }
            voiceManager?.resumeListeningIfEnabled()
            addLog("Resumed", "Ready for commands", AgentStatus.LISTENING)
        }
    }

    /**
     * 1-tap instant emergency kill switch for any running loop, confirmation, gesture, or TTS.
     */
    fun emergencyStop() {
        cancelActiveLoop()
        voiceManager?.stopSpeaking()
        FloatingOverlayService.hideConfirmDialog()
        FloatingOverlayService.hideTapIndicator()
        _uiState.update {
            it.copy(
                status = if (it.isPaused) AgentStatus.PAUSED else AgentStatus.IDLE,
                currentThought = "Stopped",
                currentStep = 0,
                rateLimitCountdownSec = 0L,
                pendingConfirmation = null
            )
        }
        if (_uiState.value.isServiceRunning && !_uiState.value.isPaused) {
            voiceManager?.resumeListeningIfEnabled()
        }
        addLog("Emergency Stop", "Active task halted immediately", AgentStatus.IDLE)
    }

    private fun cancelActiveLoop() {
        confirmationDeferred?.cancel()
        confirmationDeferred = null
        activeTaskJob?.cancel()
        activeTaskJob = null
    }

    fun resolveConfirmation(approved: Boolean) {
        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        confirmationDeferred?.complete(approved)
        confirmationDeferred = null
    }

    fun handleVoiceError(message: String) {
        _uiState.update { it.copy(lastError = message, status = AgentStatus.ERROR) }
        addLog("Voice Error", message, AgentStatus.ERROR)
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList(), lastError = null) }
    }

    /**
     * Entry point for both SpeechRecognizer transcripts and manual typed commands.
     */
    fun handleUserCommand(rawCommand: String) {
        val command = rawCommand.trim()
        if (command.isEmpty()) return

        val lower = command.lowercase(Locale.ROOT)

        // If awaiting destructive confirmation, accept verbal yes/no immediately
        if (_uiState.value.pendingConfirmation != null) {
            if (isAffirmative(lower)) {
                resolveConfirmation(true)
                return
            } else if (isNegative(lower)) {
                resolveConfirmation(false)
                return
            }
        }

        // Instant emergency stop words (zero API cost)
        if (lower in setOf("stop", "ruko", "band karo", "cancel", "stop agent", "emergency stop")) {
            emergencyStop()
            speakQuietly("Stopped.")
            return
        }

        if (_uiState.value.isPaused) {
            addLog("Ignored (Paused)", command, AgentStatus.PAUSED)
            return
        }

        _uiState.update {
            it.copy(
                lastTranscript = PrivacySanitizer.sanitizeText(command, maskCurrencyAmounts = true),
                lastError = null
            )
        }
        addLog("Command", PrivacySanitizer.sanitizeText(command, maskCurrencyAmounts = true), AgentStatus.THINKING)

        // Cancel any previous task before starting a fresh one
        cancelActiveLoop()
        voiceManager?.pauseListeningTemporarily()

        activeTaskJob = scope.launch {
            try {
                // Local zero-API-cost fast paths first!
                if (tryHandleLocalFastPath(command, lower)) {
                    return@launch
                }
                runAutonomousLoop(command)
            } catch (_: CancellationException) {
                // Instant stop requested; exit cleanly
            } catch (e: Exception) {
                val msg = e.message ?: "Unexpected agent error"
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
                addLog("Error", msg, AgentStatus.ERROR)
                speakAndResume("Error: ${msg.take(100)}")
            }
        }
    }

    private suspend fun tryHandleLocalFastPath(command: String, lower: String): Boolean {
        val a11y = ScreenControlAccessibilityService.instance

        // Local time/date query (works even on lock screen, zero API cost)
        if (lower.contains("time kya") || lower.contains("what time") || lower == "time" ||
            lower.contains("kitne baje") || lower.contains("samay kya")
        ) {
            val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            val reply = "Abhi $timeStr hua hai."
            finishWithSpeech(reply)
            return true
        }

        // Direct navigation commands (zero API cost)
        if (lower in setOf("go home", "home jao", "home screen", "home")) {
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

        // Local on-demand Notification / SMS Reader (works even on lock screen when user allowed it!)
        if (isNotificationQuery(lower)) {
            if (!keystoreManager.isAllowReadMessages()) {
                finishWithSpeech(
                    "Privacy Shield on hai. Messages padhne ke liye Privacy Settings mein Allow Reading Messages on kijiye."
                )
                return true
            }
            if (!SmartNotificationListener.isNotificationAccessEnabled(context)) {
                finishWithSpeech(
                    "Notification Access enable nahi hai. Permissions tab se ise on kijiye."
                )
                return true
            }
            val filterSms = lower.contains("sms") || lower.contains("otp")
            val summary = SmartNotificationListener.formatSpokenSummary(limit = 4, filterSmsOnly = filterSms)
            finishWithSpeech(summary)
            return true
        }

        return false
    }

    private suspend fun runAutonomousLoop(userCommand: String) {
        val config = keystoreManager.getProviderConfig()
        if (config.apiKey.isBlank()) {
            val msg = "API key set nahi hai. API Settings mein ${config.provider.displayName} ki free key daaliye."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, currentThought = msg) }
            addLog("Missing Key", msg, AgentStatus.ERROR)
            speakAndResume(msg)
            return
        }

        val maxSteps = keystoreManager.getMaxSteps().coerceIn(1, 15)
        val history = mutableListOf<StepMemory>()
        val isVisualQuestion = isVisualQuery(userCommand.lowercase(Locale.ROOT))
        val includeNotifContext = isNotificationQuery(userCommand.lowercase(Locale.ROOT)) &&
            keystoreManager.isAllowReadMessages()

        var step = 1
        while (step <= maxSteps) {
            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    currentStep = step,
                    maxSteps = maxSteps,
                    rateLimitCountdownSec = 0L,
                    currentThought = "Analyzing screen (step $step/$maxSteps)..."
                )
            }

            // Pace free-tier RPM limit gently between steps
            enforceMinRequestSpacing(config.maxRequestsPerMinute)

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

            // Capture redacted screenshot ONLY when visual fallback is warranted & screen is NOT privacy-blocked
            val needScreenshot = keystoreManager.isVisualFallbackEnabled() &&
                snapshot?.privacyBlockedReason == null &&
                !locked &&
                (isVisualQuestion || (snapshot?.meaningfulNodeCount ?: 0) <= 3)

            val screenshotBase64 = if (needScreenshot && snapshot != null) {
                screenCaptureManager.captureRedactedJpegBase64(
                    sensitiveBounds = snapshot.sensitiveBounds,
                    screenWidth = screenW,
                    screenHeight = screenH
                ).getOrNull()
            } else {
                null
            }

            val notificationsText = if (includeNotifContext && SmartNotificationListener.isNotificationAccessEnabled(context)) {
                SmartNotificationListener.formatForPrompt(limit = 6)
            } else {
                null
            }

            val request = AgentRequest(
                userCommand = PrivacySanitizer.sanitizeText(userCommand, maskCurrencyAmounts = true),
                sanitizedUiJson = snapshot?.sanitizedUiJson ?: "[]",
                screenshotJpegBase64 = screenshotBase64,
                screenWidth = screenW,
                screenHeight = screenH,
                currentPackage = snapshot?.packageName,
                isLocked = locked,
                notificationsSummary = notificationsText,
                history = history.toList(),
                privacyBlockedReason = snapshot?.privacyBlockedReason,
                stepNumber = step,
                maxSteps = maxSteps,
                preferredLanguage = keystoreManager.getSpeechLanguage()
            )

            lastApiCallAtMs = System.currentTimeMillis()
            val result = LlmClient.requestActionWithBackoff(
                config = config,
                request = request,
                maxRetries = 2,
                onRateLimitWait = { waitSecs, waitMsg ->
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.RATE_LIMITED,
                            rateLimitCountdownSec = waitSecs,
                            currentThought = waitMsg
                        )
                    }
                    addLog("Rate Limit", waitMsg, AgentStatus.RATE_LIMITED)
                }
            )

            when (result) {
                is LlmResult.RateLimited -> {
                    val msg = "Free-tier rate limit hit. Please wait ${result.retryAfterSeconds} seconds and try again."
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.RATE_LIMITED,
                            rateLimitCountdownSec = result.retryAfterSeconds,
                            lastError = msg,
                            currentThought = msg
                        )
                    }
                    addLog("429 Rate Limit", msg, AgentStatus.RATE_LIMITED)
                    speakAndResume("API rate limit lag gaya hai. Thodi der baad try kijiye.")
                    return
                }
                is LlmResult.Error -> {
                    val msg = result.message
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.ERROR,
                            lastError = msg,
                            currentThought = msg
                        )
                    }
                    addLog("AI Error (${result.code})", msg, AgentStatus.ERROR)
                    speakAndResume(msg.take(120))
                    return
                }
                is LlmResult.Success -> {
                    val action = result.action
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.ACTING,
                            rateLimitCountdownSec = 0L,
                            currentThought = action.thought.ifBlank { action.action.name }
                        )
                    }
                    addLog(
                        "Step $step: ${action.action.name}",
                        action.thought.ifBlank { action.speakMessage ?: action.text ?: "" },
                        AgentStatus.ACTING
                    )

                    val continueLoop = executeAction(action, locked, step, history)
                    if (!continueLoop) {
                        return
                    }
                    // Allow UI transition to settle before reading the next frame
                    delay(950L)
                }
            }
            step++
        }

        val limitMsg = "Max step limit ($maxSteps) reached. Task paused for safety."
        _uiState.update { it.copy(status = AgentStatus.IDLE, currentThought = limitMsg, currentStep = 0) }
        addLog("Step Limit", limitMsg, AgentStatus.IDLE)
        speakAndResume("Safety step limit poora ho gaya. Kripya agla command dijiye.")
    }

    private suspend fun executeAction(
        action: AgentAction,
        isLocked: Boolean,
        step: Int,
        history: MutableList<StepMemory>
    ): Boolean {
        val a11y = ScreenControlAccessibilityService.instance

        // Lock-screen enforcement for app/touch actions
        val requiresUnlock = action.action in setOf(
            AgentActionType.TAP,
            AgentActionType.LONG_PRESS,
            AgentActionType.SWIPE,
            AgentActionType.TYPE,
            AgentActionType.PRESS_BACK,
            AgentActionType.PRESS_HOME,
            AgentActionType.OPEN_APP
        )
        if (isLocked && requiresUnlock) {
            finishWithSpeech("Phone lock hai. Is action ke liye pehle screen unlock kijiye.")
            return false
        }

        return when (action.action) {
            AgentActionType.DONE -> {
                val msg = action.speakMessage?.takeIf { it.isNotBlank() }
                    ?: action.thought.ifBlank { "Done." }
                finishWithSpeech(msg)
                false
            }
            AgentActionType.SPEAK -> {
                val msg = action.speakMessage ?: action.text ?: "Okay."
                finishWithSpeech(msg)
                false
            }
            AgentActionType.READ_NOTIFICATIONS -> {
                if (!keystoreManager.isAllowReadMessages()) {
                    finishWithSpeech("Messages read karna Privacy Settings mein band hai.")
                } else if (!SmartNotificationListener.isNotificationAccessEnabled(context)) {
                    finishWithSpeech("Notification Access enable nahi hai.")
                } else {
                    val summary = SmartNotificationListener.formatSpokenSummary(limit = 5)
                    finishWithSpeech(summary)
                }
                false
            }
            AgentActionType.SEARCH_GOOGLE -> {
                val query = action.text?.trim().orEmpty()
                if (query.isEmpty()) {
                    finishWithSpeech("Search query empty thi.")
                    return false
                }
                launchGoogleSearch(query)
                history.add(StepMemory(step, "SEARCH_GOOGLE($query)", "Opened Google search results"))
                // Wait a bit longer for browser search results to load before summarizing
                delay(1800L)
                true
            }
            AgentActionType.OPEN_APP -> {
                val launched = launchApp(action.packageName, action.text)
                if (!launched) {
                    val target = action.packageName ?: action.text ?: "app"
                    history.add(StepMemory(step, "OPEN_APP($target)", "Failed - app not found"))
                    finishWithSpeech("$target app nahi mila.")
                    false
                } else {
                    history.add(StepMemory(step, "OPEN_APP(${action.packageName ?: action.text})", "Launched"))
                    delay(1200L)
                    true
                }
            }
            AgentActionType.PRESS_BACK -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai. Kripya enable kijiye.")
                    return false
                }
                val ok = a11y.performBack()
                history.add(StepMemory(step, "PRESS_BACK", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.PRESS_HOME -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai. Kripya enable kijiye.")
                    return false
                }
                val ok = a11y.performHome()
                history.add(StepMemory(step, "PRESS_HOME", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.TAP, AgentActionType.LONG_PRESS -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai. Permissions tab se enable kijiye.")
                    return false
                }
                val x = action.x ?: return false
                val y = action.y ?: return false

                // Inspect node label at tap coordinates for destructive action confirmation
                val targetLabel = a11y.inspectLabelAt(x, y)
                val keyword = AppBlocklist.findDestructiveKeyword(targetLabel)
                    ?: AppBlocklist.findDestructiveKeyword(action.thought)
                if (keyword != null) {
                    val approved = requestUserConfirmation(action, targetLabel.ifBlank { action.thought }, keyword)
                    if (!approved) {
                        finishWithSpeech("Action cancel kar diya gaya.")
                        return false
                    }
                }

                // Show tap indicator dot briefly BEFORE dispatching gesture
                FloatingOverlayService.showTapIndicator(x, y)
                delay(380L)
                val ok = if (action.action == AgentActionType.LONG_PRESS) {
                    a11y.performLongPress(x, y)
                } else {
                    a11y.performTap(x, y)
                }
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "${action.action.name}($x,$y)", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.SWIPE -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val x1 = action.x ?: return false
                val y1 = action.y ?: return false
                val x2 = action.endX ?: return false
                val y2 = action.endY ?: return false
                FloatingOverlayService.showTapIndicator(x1, y1)
                delay(200L)
                val ok = a11y.performSwipe(x1, y1, x2, y2)
                FloatingOverlayService.hideTapIndicator()
                history.add(StepMemory(step, "SWIPE($x1,$y1->$x2,$y2)", if (ok) "ok" else "failed"))
                true
            }
            AgentActionType.TYPE -> {
                if (a11y == null) {
                    finishWithSpeech("Accessibility Service band hai.")
                    return false
                }
                val text = action.text.orEmpty()
                val ok = a11y.performTypeText(text)
                history.add(StepMemory(step, "TYPE(${text.take(20)})", if (ok) "ok" else "no focused field"))
                if (!ok) {
                    finishWithSpeech("Text box focused nahi mila. Pehle input field par tap karne ko kahiye.")
                    return false
                }
                true
            }
        }
    }

    private suspend fun requestUserConfirmation(
        action: AgentAction,
        targetLabel: String,
        matchedKeyword: String
    ): Boolean {
        val cleanLabel = PrivacySanitizer.sanitizeText(targetLabel.take(60), maskCurrencyAmounts = false)
        val summary = "Safety Check: Allow tapping \"$cleanLabel\"? (Detected: $matchedKeyword)"
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred

        val pending = PendingConfirmation(
            action = action,
            targetLabel = cleanLabel,
            matchedKeyword = matchedKeyword,
            summary = summary
        )
        _uiState.update {
            it.copy(
                status = AgentStatus.AWAITING_CONFIRMATION,
                pendingConfirmation = pending,
                currentThought = summary
            )
        }
        addLog("Safety Gate", summary, AgentStatus.AWAITING_CONFIRMATION)
        FloatingOverlayService.showConfirmDialog(summary)
        speakQuietly("Savdhan! Kya main $cleanLabel par tap karoon? Haan ya Nahi boliye ya button dabaiye.")

        val result = withTimeoutOrNull(30_000L) {
            deferred.await()
        } ?: false

        FloatingOverlayService.hideConfirmDialog()
        _uiState.update { it.copy(pendingConfirmation = null) }
        return result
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

        // 1. Direct package launch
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

        // 2. Human-readable label lookup across launcher apps (works via <queries> on Android 11+)
        val query = (appNameHint ?: packageName).orEmpty().trim().lowercase(Locale.ROOT)
        if (query.isBlank()) return false

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT) == query
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(query) ||
                it.activityInfo.packageName.lowercase(Locale.ROOT).contains(query)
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

    private suspend fun enforceMinRequestSpacing(maxRpm: Int) {
        val minIntervalMs = (60_000L / maxRpm.coerceIn(2, 30))
        val elapsed = System.currentTimeMillis() - lastApiCallAtMs
        if (lastApiCallAtMs > 0 && elapsed < minIntervalMs) {
            delay(minIntervalMs - elapsed)
        }
    }

    private fun finishWithSpeech(message: String) {
        val clean = PrivacySanitizer.sanitizeText(message, maskCurrencyAmounts = false)
        _uiState.update {
            it.copy(
                status = AgentStatus.SPEAKING,
                currentThought = clean,
                currentStep = 0
            )
        }
        addLog("Assistant", clean, AgentStatus.SPEAKING)
        speakAndResume(clean)
    }

    private fun speakAndResume(message: String) {
        val vm = voiceManager
        if (vm != null && keystoreManager.isSpeakThoughtEnabled()) {
            vm.speak(message) {
                _uiState.update { state ->
                    state.copy(
                        status = when {
                            state.isPaused -> AgentStatus.PAUSED
                            state.isServiceRunning -> AgentStatus.LISTENING
                            else -> AgentStatus.IDLE
                        }
                    )
                }
            }
        } else {
            _uiState.update { state ->
                state.copy(
                    status = when {
                        state.isPaused -> AgentStatus.PAUSED
                        state.isServiceRunning -> AgentStatus.LISTENING
                        else -> AgentStatus.IDLE
                    }
                )
            }
            vm?.resumeListeningIfEnabled()
        }
    }

    private fun speakQuietly(message: String) {
        voiceManager?.speak(message)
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
        return lower in setOf("yes", "haan", "ha", "han", "ok", "okay", "confirm", "kar do", "proceed", "yes proceed")
    }

    private fun isNegative(lower: String): Boolean {
        return lower in setOf("no", "nahi", "na", "cancel", "stop", "mat karo", "ruko")
    }

    private fun addLog(title: String, detail: String, status: AgentStatus) {
        val entry = CommandLogEntry(
            id = logIdCounter.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            title = title,
            detail = detail,
            status = status
        )
        _uiState.update { state ->
            state.copy(logs = (listOf(entry) + state.logs).take(40))
        }
    }
}
