package com.turbospork.agent.service.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.NotificationCompat
import com.turbospork.agent.R
import com.turbospork.agent.data.security.AppBlocklist
import com.turbospork.agent.data.security.PrivacySanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class UiSnapshot(
    val packageName: String?,
    val windowClassName: String?,
    val sanitizedUiJson: String,
    val sanitizedNodes: List<PrivacySanitizer.SanitizedUiNode> = emptyList(),
    val meaningfulNodeCount: Int,
    val sensitiveBounds: List<Rect>,
    val privacyBlockedReason: String?,
    val screenWidth: Int,
    val screenHeight: Int,
    val uiHash: Int
)

sealed class CaptureBitmapResult {
    data class Success(val bitmap: Bitmap) : CaptureBitmapResult()
    data class Failure(val reason: String, val isSecureWindow: Boolean = false) : CaptureBitmapResult()
}

/**
 * AccessibilityService providing:
 * - Privacy-sanitized compact UI tree extraction (low-token primary mode)
 * - Gesture execution (tap, long press, swipe) via dispatchGesture
 * - Multi-strategy smart typing pipeline via TypingEngine (Hindi query distillation,
 *   ACTION_SET_TEXT, sensitive-flagged clipboard ACTION_PASTE + auto-clear, ACTION_IME_ENTER)
 * - Android 11+ (API 30+) native takeScreenshot fallback
 * - Destructive-action node label inspection before tapping
 */
class ScreenControlAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastPackageName: String? = null

    @Volatile
    private var lastClassName: String? = null

    @Volatile
    private var lastScreenshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { pkg ->
                if (pkg != packageName) {
                    lastPackageName = pkg
                    lastClassName = event.className?.toString()
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        val wasRunning = instance === this
        instance = null
        _isConnected.value = false
        if (wasRunning && com.turbospork.agent.service.agent.AgentForegroundService.isRunning.value) {
            postDisconnectAlert()
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        return bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
    }

    fun extractUiSnapshot(
        strictPrivacyMode: Boolean,
        allowMessages: Boolean,
        customBlockedPackages: Set<String>,
        overriddenPackages: Set<String>
    ): UiSnapshot {
        val (screenW, screenH) = getScreenDimensions()
        val activeRoot = findBestActiveRoot()
        val activePkg = activeRoot?.packageName?.toString() ?: lastPackageName
        val windowTitle = findActiveWindowTitle(activePkg)
        val windowClass = activeRoot?.className?.toString() ?: lastClassName

        val blockReason = AppBlocklist.getBlockReason(
            packageName = activePkg,
            windowClassName = windowClass,
            windowTitle = windowTitle,
            strictPrivacyMode = strictPrivacyMode,
            allowMessages = allowMessages,
            customBlockedPackages = customBlockedPackages,
            userOverriddenPackages = overriddenPackages
        )

        if (blockReason != null) {
            safeRecycle(activeRoot)
            return UiSnapshot(
                packageName = activePkg,
                windowClassName = windowClass,
                sanitizedUiJson = "[]",
                meaningfulNodeCount = 0,
                sensitiveBounds = listOf(Rect(0, 0, screenW, screenH)),
                privacyBlockedReason = blockReason,
                screenWidth = screenW,
                screenHeight = screenH,
                uiHash = blockReason.hashCode()
            )
        }

        if (activeRoot == null) {
            return UiSnapshot(
                packageName = activePkg,
                windowClassName = windowClass,
                sanitizedUiJson = "[]",
                meaningfulNodeCount = 0,
                sensitiveBounds = emptyList(),
                privacyBlockedReason = null,
                screenWidth = screenW,
                screenHeight = screenH,
                uiHash = 0
            )
        }

        val rawNodes = mutableListOf<PrivacySanitizer.RawUiNode>()
        try {
            collectNodes(activeRoot, rawNodes, maxNodes = 70, screenW = screenW, screenH = screenH)
        } finally {
            safeRecycle(activeRoot)
        }

        val isFinancial = AppBlocklist.isSensitiveFinancialPackage(activePkg)
        val (sanitized, sensitiveBoxes) = PrivacySanitizer.sanitizeNodes(rawNodes, isFinancial)
        val compactJson = PrivacySanitizer.toCompactJson(sanitized, maxChars = 3000)
        val rects = sensitiveBoxes.map { Rect(it.left, it.top, it.right, it.bottom) }

        return UiSnapshot(
            packageName = activePkg,
            windowClassName = windowClass,
            sanitizedUiJson = compactJson,
            sanitizedNodes = sanitized,
            meaningfulNodeCount = sanitized.size,
            sensitiveBounds = rects,
            privacyBlockedReason = null,
            screenWidth = screenW,
            screenHeight = screenH,
            uiHash = (activePkg.orEmpty() + "|" + compactJson).hashCode()
        )
    }

    /**
     * Lightweight hash check for fast post-gesture UI settle detection (no full JSON dump).
     */
    fun peekScreenHash(): Int {
        val root = findBestActiveRoot() ?: return 0
        return try {
            var h = root.packageName?.hashCode() ?: 0
            h = 31 * h + root.childCount
            val r = Rect()
            for (i in 0 until minOf(root.childCount, 8)) {
                val c = root.getChild(i) ?: continue
                try {
                    c.getBoundsInScreen(r)
                    h = 31 * h + (c.text?.hashCode() ?: 0) + (c.contentDescription?.hashCode() ?: 0) + r.top
                } finally {
                    safeRecycle(c)
                }
            }
            h
        } finally {
            safeRecycle(root)
        }
    }

    fun inspectLabelAt(x: Int, y: Int): String {
        val root = findBestActiveRoot() ?: return ""
        val labels = mutableListOf<String>()
        try {
            findLabelsContainingPoint(root, x, y, labels, depth = 0)
        } finally {
            safeRecycle(root)
        }
        return labels.distinct().joinToString(" ").take(200)
    }

    private fun findLabelsContainingPoint(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        out: MutableList<String>,
        depth: Int
    ) {
        if (depth > 18 || out.size >= 8) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.contains(x, y)) return

        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrBlank()) out.add(text)
        if (!desc.isNullOrBlank()) out.add(desc)

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                findLabelsContainingPoint(child, x, y, out, depth + 1)
            } finally {
                safeRecycle(child)
            }
        }
    }

    private fun findBestActiveRoot(): AccessibilityNodeInfo? {
        val direct = rootInActiveWindow
        if (direct != null && direct.packageName?.toString() != packageName) {
            return direct
        }
        val winList = windows ?: return direct
        val candidate = winList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
            ?.root
        if (candidate != null) {
            safeRecycle(direct)
            return candidate
        }
        return direct
    }

    private fun findActiveWindowTitle(activePkg: String?): String? {
        val winList = windows ?: return null
        return winList.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                it.root?.packageName?.toString() == activePkg
        }?.title?.toString()
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<PrivacySanitizer.RawUiNode>,
        maxNodes: Int,
        screenW: Int,
        screenH: Int,
        depth: Int = 0
    ) {
        if (out.size >= maxNodes || depth > 20) return
        if (!node.isVisibleToUser) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        // Strip offscreen, hidden, or tiny decorative nodes (<6px) to slash payload latency
        val onScreen = rect.width() >= 6 && rect.height() >= 6 &&
            rect.right > 0 && rect.bottom > 0 &&
            rect.left < screenW && rect.top < screenH

        val text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val hint = node.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val isPassword = node.isPassword
        val isEditable = node.isEditable
        val isClickable = node.isClickable
        val isFocused = node.isFocused
        val isInteractive = isPassword || isEditable || isClickable || isFocused

        if (onScreen && (isInteractive || text != null || desc != null || hint != null)) {
            // Keep interactive controls OR concise informative labels; drop empty decorative containers
            val keepInteractive = isInteractive && (text != null || desc != null || hint != null || isEditable || isPassword || node.childCount <= 2)
            val keepLabel = !isInteractive && (text != null || desc != null) && (node.childCount == 0)
            if (keepInteractive || keepLabel) {
                out.add(
                    PrivacySanitizer.RawUiNode(
                        className = node.className?.toString() ?: "View",
                        viewId = node.viewIdResourceName,
                        text = text,
                        contentDescription = desc,
                        hintText = hint,
                        isPassword = isPassword,
                        inputType = node.inputType,
                        isClickable = isClickable,
                        isEditable = isEditable,
                        isFocused = isFocused,
                        left = rect.left.coerceAtLeast(0),
                        top = rect.top.coerceAtLeast(0),
                        right = rect.right.coerceAtMost(screenW),
                        bottom = rect.bottom.coerceAtMost(screenH)
                    )
                )
            }
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i) ?: continue
            try {
                collectNodes(child, out, maxNodes, screenW, screenH, depth + 1)
            } finally {
                safeRecycle(child)
            }
        }
    }

    // --- Autonomous Action Executors ---

    suspend fun performTap(x: Int, y: Int, durationMs: Long = 60L): Boolean {
        val (w, h) = getScreenDimensions()
        val fx = x.coerceIn(1, w - 1).toFloat()
        val fy = y.coerceIn(1, h - 1).toFloat()
        val path = Path().apply { moveTo(fx, fy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 120L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performLongPress(x: Int, y: Int, durationMs: Long = 650L): Boolean {
        val (w, h) = getScreenDimensions()
        val fx = x.coerceIn(1, w - 1).toFloat()
        val fy = y.coerceIn(1, h - 1).toFloat()
        val path = Path().apply { moveTo(fx, fy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(500L, 1500L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performSwipe(
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Long = 350L
    ): Boolean {
        val (w, h) = getScreenDimensions()
        val sx = startX.coerceIn(1, w - 1).toFloat()
        val sy = startY.coerceIn(1, h - 1).toFloat()
        val ex = endX.coerceIn(1, w - 1).toFloat()
        val ey = endY.coerceIn(1, h - 1).toFloat()
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 1000L))
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean {
        return withTimeoutOrNull(3000L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    /**
     * Upgraded multi-strategy typing entry point delegating to TypingEngine.
     */
    fun performSmartType(
        text: String,
        submit: Boolean = false,
        strictPrivacyMode: Boolean = true,
        clearClipboardAfterPaste: Boolean = true
    ): TypingResult {
        val root = findBestActiveRoot()
            ?: return TypingResult(false, "no_window", text, blockedReason = "No active window found.")
        return try {
            val activePkg = root.packageName?.toString() ?: lastPackageName
            TypingEngine.typeIntoScreen(
                context = this,
                root = root,
                currentPackage = activePkg,
                rawText = text,
                submit = submit,
                strictPrivacyMode = strictPrivacyMode,
                clearClipboardAfterPaste = clearClipboardAfterPaste,
                allowOverrideSensitive = false,
                findEditableFallback = { findFirstEditable(it) },
                findSubmitButton = { findSubmitButton(it) },
                safeRecycle = { safeRecycle(it) }
            )
        } finally {
            safeRecycle(root)
        }
    }

    /** Backward-compatible v1 wrapper. */
    fun performTypeText(text: String): Boolean = performSmartType(text, submit = false).success

    private fun findFirstEditable(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 20) return null
        if (node.isVisibleToUser && node.isEditable && !node.isPassword) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstEditable(child, depth + 1)
            if (found != null) {
                if (found !== child) safeRecycle(child)
                return found
            }
            safeRecycle(child)
        }
        return null
    }

    private fun findSubmitButton(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 20) return null
        if (node.isVisibleToUser && node.isClickable && !node.isEditable) {
            val combined = buildString {
                node.text?.let { append(it).append(' ') }
                node.contentDescription?.let { append(it).append(' ') }
                node.viewIdResourceName?.let { append(it) }
            }.lowercase(Locale.ROOT)
            val isSubmit = combined.contains("search") ||
                combined.contains("submit") ||
                combined.contains("send") ||
                combined.contains("खोज") ||
                combined.contains("सर्च") ||
                combined == "go"
            if (isSubmit) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSubmitButton(child, depth + 1)
            if (found != null) {
                if (found !== child) safeRecycle(child)
                return found
            }
            safeRecycle(child)
        }
        return null
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    suspend fun takeScreenshotBitmap(): CaptureBitmapResult {
        val now = System.currentTimeMillis()
        if (now - lastScreenshotAtMs < 500L) {
            return CaptureBitmapResult.Failure("Screenshot throttled to save quota")
        }
        lastScreenshotAtMs = now

        return withTimeoutOrNull(4000L) {
            suspendCancellableCoroutine { cont ->
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val buffer = result.hardwareBuffer
                            val colorSpace = result.colorSpace
                            try {
                                val hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                val copy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, true)
                                hwBitmap?.recycle()
                                if (copy != null) {
                                    if (cont.isActive) cont.resume(CaptureBitmapResult.Success(copy))
                                } else {
                                    if (cont.isActive) {
                                        cont.resume(CaptureBitmapResult.Failure("Screenshot bitmap conversion failed"))
                                    }
                                }
                            } catch (e: Exception) {
                                if (cont.isActive) {
                                    cont.resume(CaptureBitmapResult.Failure("Screenshot error: ${e.message}"))
                                }
                            } finally {
                                buffer.close()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            val isSecure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                                errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                            val msg = when {
                                isSecure -> "Screen blocked by FLAG_SECURE (sensitive window)"
                                errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "Screenshot interval too short"
                                else -> "Screenshot unavailable (code $errorCode)"
                            }
                            if (cont.isActive) {
                                cont.resume(CaptureBitmapResult.Failure(msg, isSecureWindow = isSecure))
                            }
                        }
                    }
                )
            }
        } ?: CaptureBitmapResult.Failure("Screenshot timed out")
    }

    private fun postDisconnectAlert() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val chId = "spork_alerts"
            if (nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        chId,
                        getString(R.string.notification_alert_channel_name),
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = getString(R.string.notification_alert_channel_desc)
                    }
                )
            }
            val n = NotificationCompat.Builder(this, chId)
                .setSmallIcon(R.drawable.ic_stat_agent)
                .setContentTitle("SporkAgent Accessibility Stopped")
                .setContentText("Your phone's battery manager turned off Screen Control. Tap to re-enable.")
                .setAutoCancel(true)
                .build()
            nm.notify(ALERT_NOTIFICATION_ID, n)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node == null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                node.recycle()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val ALERT_NOTIFICATION_ID = 2002

        @Volatile
        var instance: ScreenControlAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isAccessibilityEnabledInSettings(context: Context): Boolean {
            if (_isConnected.value && instance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = "${context.packageName}/${ScreenControlAccessibilityService::class.java.name}"
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
