package com.anyaagent.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.anyaagent.app.agent.Redactor
import com.anyaagent.app.agent.ScreenSnapshot
import com.anyaagent.app.agent.UiNode
import com.anyaagent.app.agent.WebUrlPolicy
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Reads the screen and performs gestures. Nothing here runs unless the user
 * turned the service on in Android settings.
 */
class ScreenAgentService : AccessibilityService() {

    private var lastNodes: List<UiNode> = emptyList()
    private val snapshotCounter = java.util.concurrent.atomic.AtomicLong(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        // A touch that is not one of our own gestures: the user took the phone back.
        // TYPE_TOUCH_INTERACTION_START is API 31+; on Android 11 use click events that
        // arrive well after our last gesture instead.
        val userTouch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
        } else {
            type == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
        }
        if (userTouch) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg != packageName &&
                SystemClock.elapsedRealtime() - lastGestureAt > 1500L
            ) {
                com.anyaagent.app.core.UserPause.touch()
            }
            return
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        ) {
            lastEventAtMs = SystemClock.elapsedRealtime()
        }
    }

    /**
     * Waits until the screen stops changing instead of sleeping a fixed time.
     * Returns true when a change happened and then went quiet.
     */
    suspend fun awaitSettled(
        sinceMs: Long,
        quietMs: Long = 150L,
        timeoutMs: Long = 1500L
    ): Boolean {
        // Same rules OpenPhoneUse measured out: stop at the first of
        //  - no UI event at all within 600 ms (the action did nothing),
        //  - 150 ms of quiet after a change,
        //  - two identical tree samples 120 ms apart,
        //  - the 1.5 s cap.
        val start = SystemClock.elapsedRealtime()
        var lastHash = 0
        var same = 0
        while (SystemClock.elapsedRealtime() - start < timeoutMs) {
            val now = SystemClock.elapsedRealtime()
            val changed = lastEventAtMs > sinceMs
            if (!changed && now - start > 600L) return false
            if (changed && now - lastEventAtMs >= quietMs) return true
            // A node object's identity hash is new every read, so compare a cheap
            // structural signature instead.
            val hash = runCatching {
                rootInActiveWindow?.let { "${it.windowId}:${it.childCount}:${it.packageName}" }
                    ?.hashCode() ?: 0
            }.getOrDefault(0)
            if (hash != 0 && hash == lastHash) {
                same++
                if (same >= 2) return true
            } else {
                same = 0
                lastHash = hash
            }
            delay(120L)
        }
        return lastEventAtMs > sinceMs
    }

    /**
     * True when the app is behind its own lock (pattern / PIN / fingerprint).
     * Anya must not try to type there — she asks the user to unlock it.
     */
    fun looksLocked(): Boolean {
        val words = listOf(
            "enter pattern", "draw pattern", "enter pin", "enter password", "enter passcode",
            "app lock", "applock", "fingerprint", "use fingerprint", "unlock to continue",
            "पैटर्न", "पिन", "फिंगरप्रिंट", "लॉक"
        )
        val nodes = runCatching { snapshot().nodes }.getOrDefault(emptyList())
        return nodes.any { n ->
            val text = (n.text + " " + n.role).lowercase()
            words.any { text.contains(it) }
        }
    }

    /** True when the screen looks like it is still loading (spinner / "please wait"). */
    fun looksBusy(): Boolean = runCatching {
        val root = rootInActiveWindow ?: return false
        var busy = false
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (busy || depth > 12) return
            val cls = node.className?.toString().orEmpty()
            val text = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty())
                .lowercase()
            if (cls.contains("ProgressBar") ||
                text.contains("loading") || text.contains("please wait") ||
                text.contains("load ho raha") || text.contains("rukhiye")
            ) {
                busy = true
                return
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { walk(it, depth + 1) }
            }
        }
        walk(root, 0)
        busy
    }.getOrDefault(false)

    /** Text on the screen read on-device, so a poor UI tree costs no vision tokens. */
    suspend fun ocrText(): String? {
        val bitmap = captureBitmap() ?: return null
        return try {
            // ML Kit may still be reading the bitmap when this coroutine is cancelled,
            // so the read must finish before the bitmap is recycled.
            withContext(NonCancellable) {
                OcrReader.read(bitmap)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun captureBitmap(): Bitmap? {
        // AccessibilityService.takeScreenshot is API 30+. On Android 8-10 use the tree only.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val holder = AtomicReference<Bitmap?>(null)
        val latch = CountDownLatch(1)
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        try {
                            val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            holder.set(bitmap?.copy(Bitmap.Config.ARGB_8888, false))
                        } catch (_: Exception) {
                            holder.set(null)
                        } finally {
                            // Always close the HardwareBuffer, even if wrap/copy fails.
                            runCatching { buffer.close() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        holder.set(null)
                        latch.countDown()
                    }
                }
            )
        }.onFailure { latch.countDown() }
        if (!latch.await(4, TimeUnit.SECONDS)) return null
        return holder.get()
    }

    /** Active display bounds for Android 11+ (foldables, split screen, letterboxing). */
    private fun displaySize(): Pair<Int, Int> = runCatching {
        val bounds = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        bounds.width() to bounds.height()
    }.getOrElse {
        resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- reading

    fun snapshot(): ScreenSnapshot {
        val (screenWidth, screenHeight) = displaySize()
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val label = appLabel(pkg)
        if (pkg.isNotEmpty() && Redactor.isBlockedPackage(pkg)) {
            lastNodes = emptyList()
            return ScreenSnapshot(
                packageName = pkg,
                appLabel = label,
                nodes = emptyList(),
                blockedReason = if (pkg.contains("permissioncontroller") || pkg.contains("packageinstaller") ||
                    pkg.contains("systemui")
                ) {
                    "Screen par system dialog (permission/installer) aa gaya hai — use aap khud handle karo, main system dialogs tap nahi karti."
                } else {
                    "Ye banking/UPI ya password-manager app private hai — main yahan kaam nahi kar sakti. Aap khud use kar lo."
                },
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
        }
        val collected = mutableListOf<UiNode>()
        if (root != null) {
            runCatching { collect(root, mutableListOf(), 0, collected) }
        }
        lastNodes = collected
        val ver = snapshotCounter.incrementAndGet()
        val kbd = runCatching {
            windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrDefault(false)
        return ScreenSnapshot(
            packageName = pkg,
            appLabel = label,
            nodes = collected,
            blockedReason = null,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            version = ver,
            keyboardOpen = kbd
        )
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        path: MutableList<Int>,
        depth: Int,
        out: MutableList<UiNode>
    ) {
        if (out.size >= MAX_NODES || depth > MAX_DEPTH) return
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val visible = node.isVisibleToUser && bounds.width() > 0 && bounds.height() > 0
        val text = nodeText(node)
        val editable = node.isEditable || node.className?.toString()?.contains("EditText") == true
        val hint = node.hintText?.toString().orEmpty()
        val sensitive = node.isPassword || Redactor.looksSecret(hint, text)
        val interesting = text.isNotBlank() || editable || node.isClickable || node.isScrollable
        if (visible && interesting) {
            out.add(
                UiNode(
                    index = out.size,
                    path = path.toList(),
                    role = roleOf(node),
                    text = if (sensitive) "••••" else Redactor.mask(text),
                    editable = editable,
                    clickable = node.isClickable,
                    scrollable = node.isScrollable,
                    bounds = bounds,
                    sensitive = sensitive,
                    focused = node.isFocused,
                    selected = node.isSelected,
                    checked = if (node.isCheckable) node.isChecked else null,
                    hint = hint.take(60)
                )
            )
        }
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            path.add(i)
            try {
                collect(child, path, depth + 1, out)
            } finally {
                // UiNode copies everything it needs; recycle the framework node to avoid
                // growing native AccessibilityNodeInfo memory on long tasks.
                runCatching { child.recycle() }
            }
            path.removeAt(path.size - 1)
        }
    }

    private fun nodeText(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        node.hintText?.toString()?.takeIf { it.isNotBlank() }?.let { parts.add("hint: $it") }
        return parts.joinToString(" | ").take(90)
    }

    private fun roleOf(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty()
        return when {
            node.isEditable || cls.contains("EditText") -> "field"
            cls.contains("Button") -> "button"
            cls.contains("Image") -> "image"
            cls.contains("CheckBox") -> "checkbox"
            cls.contains("Switch") -> "switch"
            cls.contains("TextView") -> "text"
            cls.contains("RecyclerView") || cls.contains("ScrollView") -> "list"
            else -> "element"
        }
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    private fun appLabel(pkg: String): String {
        if (pkg.isEmpty()) return "unknown"
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
    }

    // ---------------------------------------------------------------- actions

    private fun findByPath(path: List<Int>): AccessibilityNodeInfo? {
        var node = rootInActiveWindow ?: return null
        for (step in path) {
            node = runCatching { node.getChild(step) }.getOrNull() ?: return null
        }
        return node
    }

    private fun nodeAt(index: Int): AccessibilityNodeInfo? {
        val ref = lastNodes.getOrNull(index) ?: return null
        return resolve(ref)
    }

    /**
     * Finds the node the model meant. The child-index path taken at snapshot time
     * goes stale as soon as the screen changes (a keyboard opens, a list scrolls),
     * and a stale path points at a different element — that is what made Anya tap
     * the wrong thing. So the label recorded in the snapshot wins, and the path is
     * only used when the label still matches.
     */
    private fun resolve(ref: UiNode): AccessibilityNodeInfo? {
        val byPath = findByPath(ref.path)
        if (byPath != null && sameLabel(byPath, ref)) return byPath

        val root = rootInActiveWindow ?: return byPath
        val wanted = ref.text.take(24).lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestDistance = Int.MAX_VALUE
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited++
            if (sameLabel(node, ref)) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    val distance = kotlin.math.abs(rect.centerX() - ref.centerX) +
                        kotlin.math.abs(rect.centerY() - ref.centerY)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        best = node
                    }
                }
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        if (wanted.isEmpty()) return byPath
        return best
    }

    private fun sameLabel(node: AccessibilityNodeInfo, ref: UiNode): Boolean {
        val label = nodeText(node).lowercase()
        if (label.isEmpty()) return false
        val wanted = ref.text.lowercase()
        if (wanted.isEmpty()) return false
        val short = wanted.take(24)
        return label.contains(short) || wanted.contains(label.take(24))
    }

    fun tapNode(index: Int): Boolean {
        val ref = lastNodes.getOrNull(index) ?: return false
        // Never tap a stale coordinate when the live node with that label is gone.
        val node = resolve(ref) ?: return false

        var target: AccessibilityNodeInfo? = node
        var guard = 0
        while (target != null && !target.isClickable && guard < 6) {
            target = target.parent
            guard++
        }
        val clickable = target ?: node
        if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        // The node still exists with the right label; its live bounds are safe to tap.
        val bounds = Rect()
        clickable.getBoundsInScreen(bounds)
        return bounds.width() > 0 && bounds.height() > 0 &&
            tapPoint(bounds.centerX(), bounds.centerY())
    }

    fun longPressNode(index: Int): Boolean {
        val ref = lastNodes.getOrNull(index) ?: return false
        // Never long-press a stale centre: only a live node with the same label is safe.
        val node = resolve(ref) ?: return false
        if (node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        return gesture(bounds.centerX(), bounds.centerY(), bounds.centerX(), bounds.centerY(), 700)
    }

    /**
     * Verified text entry:
     *  1. Try ACTION_SET_TEXT and verify the node actually contains the text.
     *  2. If that fails (common on WebViews/Compose/Instagram), tap to focus and paste via
     *     ClipboardManager, then restore the user's previous clipboard.
     *  3. If clipboard is blocked, try commitText through the optional Anya IME when the
     *     user has selected it as the current keyboard.
     */
    fun typeInto(index: Int, text: String): Boolean {
        val ref = lastNodes.getOrNull(index) ?: return false
        var node = resolve(ref) ?: return false
        if (trySetTextAndVerify(node, text)) return true

        // Tap to focus and retry ACTION_SET_TEXT once
        val bounds = Rect()
        runCatching { node.getBoundsInScreen(bounds) }
        val cx = if (bounds.width() > 0) bounds.centerX() else ref.centerX
        val cy = if (bounds.height() > 0) bounds.centerY() else ref.centerY
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        tapPoint(cx, cy)
        Thread.sleep(180)
        node = resolve(ref) ?: node
        if (trySetTextAndVerify(node, text)) return true

        // Clipboard paste fallback (restoring the previous clip afterwards)
        if (tryClipboardPaste(node, text)) return true
        // IME commitText fallback for WebView/Compose fields that block paste.
        return tryImeCommit(node, text)
    }

    private fun tryImeCommit(node: AccessibilityNodeInfo, text: String): Boolean {
        if (!AnyaImeService.isActive()) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val committed = java.util.concurrent.atomic.AtomicBoolean(false)
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            committed.set(AnyaImeService.commitText(text))
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
        return committed.get()
    }

    private fun trySetTextAndVerify(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }
            .getOrDefault(false)
        if (!ok) return false
        if (text.isEmpty()) return true
        Thread.sleep(60)
        runCatching { node.refresh() }
        val current = runCatching { node.text?.toString().orEmpty() }.getOrDefault("")
        // Many fields append cursor/hint or keep text; verify match if field exposes text.
        return current.isEmpty() || current.contains(text) || current.equals(text, ignoreCase = true)
    }

    private fun tryClipboardPaste(node: AccessibilityNodeInfo, text: String): Boolean {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return false
        var previousClip: android.content.ClipData? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            runCatching {
                previousClip = cm.primaryClip
                cm.setPrimaryClip(android.content.ClipData.newPlainText("", text))
            }
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
        val pasted = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
        Handler(Looper.getMainLooper()).post {
            runCatching {
                if (previousClip != null) cm.setPrimaryClip(previousClip!!)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
            }
        }
        return pasted
    }

    /** Types into [index], waits briefly, then submits with IME Enter or visible Search/Go button. */
    fun typeAndSubmit(index: Int, text: String): Boolean {
        if (!typeInto(index, text)) return false
        Thread.sleep(80)
        return pressEnter() || tapSearchOrGoButton()
    }

    fun typeAndSubmitLabel(label: String, text: String): Boolean {
        if (!typeLabel(label, text)) return false
        Thread.sleep(80)
        return pressEnter() || tapSearchOrGoButton()
    }

    /** Andee-style 4x6 grid tap: "A1" (top-left) .. "D6" (bottom-right). */
    fun tapGrid(cell: String): Boolean {
        val clean = cell.trim().uppercase()
        if (clean.length !in 2..3) return false
        val col = clean[0] - 'A'
        val row = clean.substring(1).toIntOrNull()?.minus(1) ?: return false
        if (col !in 0..3 || row !in 0..5) return false
        val (w, h) = displaySize()
        val x = ((col + 0.5f) / 4f * w).toInt().coerceIn(1, w - 1)
        val y = ((row + 0.5f) / 6f * h).toInt().coerceIn(1, h - 1)
        return tapPoint(x, y)
    }

    /** 1-indexed list item tap (generalized from YouTube/search/chat lists). */
    fun tapListItem(index: Int, kind: String = ""): Boolean {
        if (index < 1) return false
        // Prefer result rows when present, otherwise clickable rows in the middle area.
        if (tapResult(index - 1)) return true
        val nodes = runCatching { snapshot().nodes }.getOrDefault(emptyList())
        val (_, h) = displaySize()
        val rows = nodes.filter { n ->
            n.clickable && n.text.isNotBlank() &&
                n.bounds.top > h * 0.14 && n.bounds.bottom < h * 0.88 &&
                (kind.isBlank() || n.text.lowercase().contains(kind.lowercase()))
        }.sortedBy { it.centerY }
        val target = rows.getOrNull(index - 1) ?: return false
        return tapNode(target.index)
    }

    fun tapPoint(x: Int, y: Int): Boolean = gesture(x, y, x, y, 80)

    fun swipe(direction: String): Boolean {
        val (w, h) = displaySize()
        return when (direction.lowercase()) {
            "up" -> gesture(w / 2, (h * 0.72f).toInt(), w / 2, (h * 0.28f).toInt(), 260)
            "down" -> gesture(w / 2, (h * 0.28f).toInt(), w / 2, (h * 0.72f).toInt(), 260)
            "left" -> gesture((w * 0.8f).toInt(), h / 2, (w * 0.2f).toInt(), h / 2, 260)
            "right" -> gesture((w * 0.2f).toInt(), h / 2, (w * 0.8f).toInt(), h / 2, 260)
            else -> false
        }
    }

    fun scroll(direction: String): Boolean {
        val scrollable = lastNodes.firstOrNull { it.scrollable }
        if (scrollable != null) {
            val node = nodeAt(scrollable.index)
            val action = if (direction.equals("up", true)) {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (node != null && node.performAction(action)) return true
        }
        return swipe(direction)
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun pressRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    /** IME enter on the focused field: the "type then send" case without hunting a button. */
    /**
     * True when the screen shows a Pause control, i.e. media is really playing.
     * A tap on a video can land and still do nothing — this is how the loop knows.
     */
    /** Finds the element whose visible text is [label] on the CURRENT screen and taps it. */
    fun tapLabel(label: String): Boolean {
        val wanted = label.trim().lowercase()
        if (wanted.isEmpty()) return false
        val snap = snapshot()
        if (snap.blocked) return false
        val nodes = snap.nodes
        val match = nodes.firstOrNull { it.text.trim().lowercase() == wanted }
            ?: nodes.firstOrNull { it.text.lowercase().contains(wanted) && it.clickable }
            ?: nodes.firstOrNull { it.text.lowercase().contains(wanted) }
            ?: return false
        return tapNode(match.index)
    }

    /**
     * Finds the field labelled [label] on the CURRENT screen and types into it.
     * No "first editable field" fallback: typing into the wrong box is worse than failing.
     */
    fun typeLabel(label: String, text: String): Boolean {
        val wanted = label.trim().lowercase()
        if (wanted.isEmpty()) return false
        val snap = snapshot()
        if (snap.blocked) return false
        val nodes = snap.nodes
        val match = nodes.firstOrNull {
            it.editable && (it.text.lowercase().contains(wanted) ||
                it.hint.lowercase().contains(wanted))
        }
            ?: nodes.firstOrNull {
                it.clickable && (it.text.lowercase().contains(wanted) ||
                    it.hint.lowercase().contains(wanted))
            }
            ?: return false
        val fieldText = listOf(match.text, match.hint).joinToString(" ")
        val screenHasOtp = nodes.any {
            Redactor.looksOtpField(it.text) || Redactor.looksOtpField(it.hint)
        }
        // OTP entry into a local login box is allowed; password/PIN/card fields stay blocked.
        val otpEntry = Redactor.looksOtpCode(text) &&
            (Redactor.looksOtpField(fieldText) || screenHasOtp)
        val secretBlocked = match.sensitive || Redactor.looksSecret(fieldText, text)
        val sensitivePayload = Redactor.containsSensitiveData(text)
        if (!otpEntry && (secretBlocked || (sensitivePayload && !Redactor.looksOtpCode(text)))) {
            return false
        }
        return typeInto(match.index, text)
    }

    /**
     * Index of a popup's close control, or null when the screen has none.
     * Only exact, close-like labels count, so a normal "Close" button inside an app is
     * not mistaken for an ad.
     */
    fun popupCloseIndex(): Int? {
        val words = listOf(
            "skip", "skip ad", "close", "close ad", "×", "✕", "x", "no thanks", "no, thanks",
            "not now", "later", "dismiss", "band karo", "hatao"
        )
        val nodes = snapshot().nodes
        return nodes.firstOrNull { node ->
            node.clickable && node.text.trim().lowercase() in words
        }?.index
    }

    fun isMediaPlaying(): Boolean = runCatching {
        val root = rootInActiveWindow ?: return false
        var playing = false
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (playing || depth > 20) return
            val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty())
                .lowercase()
            if (label.contains("pause") || label.contains("रोकें") || label.contains("playing") ||
                label.contains("now playing")
            ) {
                playing = true
                return
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) runCatching { node.getChild(i) }.getOrNull()?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        playing
    }.getOrDefault(false)

    /** Taps the first video in a YouTube results list (a row shows "views" / "ago"). */
    fun playFirstVideo(): Boolean = tapResult(0)

    /**
     * Taps the Nth search result (0 = first). Rows are found by the "views / ago" meta line
     * that YouTube and Google results carry, sorted by their position on screen.
     */
    /** Text screen par aane tak ruko. */
    suspend fun waitForText(text: String, timeoutMs: Long = 4000L): Boolean {
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) return false
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < timeoutMs) {
            if (snapshot().nodes.any { it.text.lowercase().contains(needle) }) return true
            delay(250L)
        }
        return false
    }

    /** Scroll karte jao jab tak text na mile. */
    suspend fun scrollToText(text: String, maxScrolls: Int = 4): Boolean {
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) return false
        if (snapshot().nodes.any { it.text.lowercase().contains(needle) }) return true
        repeat(maxScrolls) {
            scroll("down")
            delay(500L)
            if (snapshot().nodes.any { it.text.lowercase().contains(needle) }) return true
        }
        return false
    }

    fun tapResult(index: Int): Boolean {
        val nodes = runCatching { snapshot().nodes }.getOrDefault(emptyList())
        val markers = listOf("views", "view", " ago", "दृश्य", "बार देखा")
        val hits = nodes
            .filter { n -> n.text.isNotBlank() && markers.any { n.text.lowercase().contains(it) } }
            .sortedBy { it.centerY }
        val hit = hits.getOrNull(index.coerceAtLeast(0)) ?: return false
        return gesture(hit.centerX, hit.centerY, hit.centerX, hit.centerY, 60)
    }

    /**
     * Waits for the chat screen to be ready, taps send (by view id, then by label), and
     * confirms it worked by checking that the text box is now empty.
     */
    suspend fun sendWhatsApp(): Boolean {
        // 1) wait for the input box: on a slow phone the chat can take several seconds.
        var waited = 0
        var entry = whatsAppEntry()
        while (entry == null && waited < 32) {
            delay(250L)
            waited++
            entry = whatsAppEntry()
        }
        if (entry == null) return false

        // 2) try to send up to three times; success = the input box is empty afterwards.
        repeat(3) {
            val button = whatsAppSendButton()
            if (button != null) {
                val rect = Rect()
                runCatching { button.getBoundsInScreen(rect) }
                val ok = runCatching { button.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    .getOrDefault(false) ||
                    gesture(rect.centerX(), rect.centerY(), rect.centerX(), rect.centerY(), 60)
                if (ok) {
                    delay(800L)
                    val text = runCatching { whatsAppEntry()?.text?.toString() }
                        .getOrNull().orEmpty()
                    if (text.isBlank()) return true
                }
            }
            delay(600L)
        }
        return false
    }

    private fun whatsAppEntry(): AccessibilityNodeInfo? =
        findByIds(listOf("com.whatsapp:id/entry", "com.whatsapp:id/text_entry"))

    private fun whatsAppSendButton(): AccessibilityNodeInfo? =
        findByIds(listOf("com.whatsapp:id/send", "com.whatsapp:id/send_btn", "com.whatsapp:id/send_button"))
            ?: findByLabel(listOf("send", "bhejo", "भेजें"))

    private fun findByIds(ids: List<String>): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        for (id in ids) {
            val node = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull()
                ?.firstOrNull()
            if (node != null) return node
        }
        return null
    }

    private fun findByLabel(words: List<String>): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (found != null || depth > 24) return
            val label = (node.contentDescription?.toString().orEmpty() + " " +
                node.text?.toString().orEmpty()).lowercase()
            if (node.isClickable && words.any { label.contains(it) }) {
                found = node
                return
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { walk(it, depth + 1) }
            }
        }
        walk(root, 0)
        return found
    }

    /** Taps WhatsApp's send button on the open chat (same idea as OpenDroid's automator). */
    fun tapWhatsAppSend(): Boolean {
        val root = rootInActiveWindow ?: return false
        val ids = listOf("com.whatsapp:id/send", "com.whatsapp:id/send_btn")
        for (id in ids) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull() ?: continue
            val node = nodes.firstOrNull() ?: continue
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                gesture(rect.centerX(), rect.centerY(), rect.centerX(), rect.centerY(), 60)
            if (ok) return true
        }
        return false
    }

    fun pressEnter(): Boolean {
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null &&
            focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        ) {
            return true
        }
        return false
    }

    /** Safe Search/Go button tap (explicitly excludes Pay/Send/Buy/Upgrade). */
    private fun tapSearchOrGoButton(): Boolean {
        val root = rootInActiveWindow ?: return false
        val forbidden = listOf("send", "post", "submit", "pay", "confirm", "buy", "checkout", "upgrade", "premium")
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 250) {
            val node = queue.removeFirst()
            visited++
            val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty())
                .trim().lowercase()
            if ((label == "search" || label == "go" || label == "search button" || label == "go button") &&
                forbidden.none { label.contains(it) }
            ) {
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) return tapPoint(rect.centerX(), rect.centerY())
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return false
    }

    /**
     * Package refused by [launchPackage] during the latest [openApp] attempt because it
     * is on the blocklist. The controller/DeviceActions read this to explain the real
     * reason instead of reporting "not installed". Cleared on every new [openApp].
     */
    @Volatile
    var lastOpenBlockedPackage: String? = null
        private set

    fun openApp(name: String): Boolean {
        // Reset per attempt so a previous blocked launch cannot mislabel a later failure.
        lastOpenBlockedPackage = null
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return false
        KNOWN_PACKAGES[wanted]?.let { pkg ->
            if (launchPackage(pkg)) return true
        }
        // "music app kholo" — pick whichever music app is actually installed on this phone.
        val generic = listOf("music", "video", "chat", "maps", "shopping", "browser")
            .firstOrNull { wanted.contains(it) }
        if (generic != null) {
            val pkg = com.anyaagent.app.core.AppCatalog.firstPackageIn(this, generic)
            if (pkg != null && launchPackage(pkg)) return true
        }
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(wanted) }
            ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(wanted) }
        val pkg = match?.activityInfo?.packageName ?: return false
        return launchPackage(pkg)
    }

    private fun launchPackage(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        if (Redactor.isBlockedPackage(pkg)) {
            // Recorded so the caller can speak the blocked-banking reason rather than
            // treating the refusal as a missing/uninstalled app. No launch is attempted.
            lastOpenBlockedPackage = pkg
            return false
        }
        // A normal package attempt supersedes any earlier blocked resolution in this call.
        lastOpenBlockedPackage = null
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val first = runCatching { startActivity(intent); true }.getOrDefault(false)
        if (!first) {
            // Android 10+ blocks a background activity start. Coming home first (an
            // accessibility action the system allows) and trying again works on most phones.
            runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }
            if (!runCatching { startActivity(intent); true }.getOrDefault(false)) return false
        }
        // Verify the app actually reached the foreground instead of trusting startActivity.
        var waited = 0
        while (waited < 12) {
            val now = currentPackage()
            if (now == pkg) return true
            if (now.isNotBlank() && waited >= 4) return false
            runCatching { Thread.sleep(100L) }
            waited++
        }
        return currentPackage() == pkg
    }

    fun openUrl(url: String): Boolean {
        // Bare hosts and http:// are upgraded to https://; non-http schemes are rejected.
        // WebUrlPolicy below additionally blocks private/loopback/link-local targets.
        val raw = url.trim()
        if (raw.isEmpty() || raw.length > 2048) return false
        if (raw.any { it.isWhitespace() || it.code < 32 || it.code == 127 }) return false
        val lower = raw.lowercase()
        val fixed = when {
            lower.startsWith("https://") -> raw
            lower.startsWith("http://") -> "https://" + raw.substring("http://".length)
            lower.contains("://") -> return false
            raw.indexOf(':') > 0 && raw.substring(0, raw.indexOf(':')).all {
                it.isLetter() || it == '+' || it == '-' || it == '.'
            } -> return false
            else -> "https://$raw"
        }
        val uri = runCatching { android.net.Uri.parse(fixed) }.getOrNull() ?: return false
        val host = uri.host.orEmpty().lowercase()
        if (uri.scheme != "https" || host.isBlank() || !host.contains('.') ||
            host.contains('@') || uri.userInfo != null
        ) return false
        // Final SSRF/private-address guard at the real ACTION_VIEW boundary. The action
        // parser already rejects these, but this launch path must stay safe on its own:
        // no loopback/private/link-local/raw-IP targets and no non-public hosts.
        if (!WebUrlPolicy.isSafeFetchUrl(fixed)) return false
        return runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }

    /** When the last gesture of ours was dispatched, so a user touch can be told apart. */
    private var lastGestureAt = 0L

    private fun gesture(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        lastGestureAt = SystemClock.elapsedRealtime()
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val description = GestureDescription.Builder().addStroke(stroke).build()
        return runCatching {
            dispatchGesture(
                description,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) {
                        lastGestureAt = SystemClock.elapsedRealtime()
                    }
                    override fun onCancelled(gestureDescription: GestureDescription) {
                        lastGestureAt = SystemClock.elapsedRealtime()
                    }
                },
                null
            )
        }.getOrDefault(false)
    }

    // ------------------------------------------------------------- screenshot

    /**
     * A small JPEG of the screen, or null when the phone will not share one.
     *
     * When [nodes] are given, every interactive element gets a numbered box drawn on the
     * image (Set-of-Mark), so a vision model can answer "box 3" instead of guessing raw
     * coordinates. That is the whole point of the fallback: fewer tokens, fewer mis-taps.
     */
    fun screenshotBase64(
        nodes: List<UiNode> = emptyList(),
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        maxWidth: Int = 720,
        quality: Int = 60
    ): String? {
        // AccessibilityService.takeScreenshot is API 30+.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val pkg = currentPackage()
        if (pkg.isNotBlank() && Redactor.isBlockedPackage(pkg)) return null
        val holder = AtomicReference<Bitmap?>(null)
        val latch = CountDownLatch(1)
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        try {
                            val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            holder.set(bitmap?.copy(Bitmap.Config.ARGB_8888, false))
                        } catch (_: Exception) {
                            holder.set(null)
                        } finally {
                            runCatching { buffer.close() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        holder.set(null)
                        latch.countDown()
                    }
                }
            )
        }.onFailure { latch.countDown() }

        if (!latch.await(4, TimeUnit.SECONDS)) return null
        val bitmap = holder.get() ?: return null
        val scaled = if (bitmap.width > maxWidth) {
            val ratio = maxWidth.toFloat() / bitmap.width
            Bitmap.createScaledBitmap(
                bitmap,
                maxWidth,
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val marked = if (nodes.isNotEmpty() && screenWidth > 0 && screenHeight > 0) {
            runCatching {
                val out = scaled.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = android.graphics.Canvas(out)
                val box = android.graphics.Paint().apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 2.5f
                    color = android.graphics.Color.parseColor("#FF3B30")
                    isAntiAlias = true
                }
                val badge = android.graphics.Paint().apply {
                    color = android.graphics.Color.parseColor("#CC000000")
                }
                val label = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 24f
                    isAntiAlias = true
                    isFakeBoldText = true
                }
                val sx = out.width.toFloat() / screenWidth
                val sy = out.height.toFloat() / screenHeight
                nodes.take(45).forEach { node ->
                    val left = node.bounds.left * sx
                    val top = node.bounds.top * sy
                    val right = node.bounds.right * sx
                    val bottom = node.bounds.bottom * sy
                    canvas.drawRect(left, top, right, bottom, box)
                    val text = node.index.toString()
                    val width = label.measureText(text) + 12f
                    canvas.drawRect(left, top - 26f, left + width, top, badge)
                    canvas.drawText(text, left + 6f, top - 7f, label)
                }
                out
            }.getOrDefault(scaled)
        } else if (nodes.isEmpty()) {
            // Andee-style 4x6 coordinate grid overlay when accessibility tree is empty.
            runCatching {
                val out = scaled.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = android.graphics.Canvas(out)
                val linePaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(130, 0, 210, 160)
                    strokeWidth = 2f
                }
                val textPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 24f
                    isAntiAlias = true
                    isFakeBoldText = true
                    setShadowLayer(3f, 0f, 0f, android.graphics.Color.BLACK)
                }
                val cols = 4
                val rows = 6
                val cw = out.width.toFloat() / cols
                val ch = out.height.toFloat() / rows
                for (c in 1 until cols) canvas.drawLine(c * cw, 0f, c * cw, out.height.toFloat(), linePaint)
                for (r in 1 until rows) canvas.drawLine(0f, r * ch, out.width.toFloat(), r * ch, linePaint)
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val cell = "${('A' + c)}${r + 1}"
                        canvas.drawText(cell, c * cw + 10f, r * ch + 28f, textPaint)
                    }
                }
                out
            }.getOrDefault(scaled)
        } else {
            scaled
        }
        val stream = ByteArrayOutputStream()
        marked.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        if (scaled !== bitmap) scaled.recycle()
        if (marked !== scaled) marked.recycle()
        bitmap.recycle()
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private const val MAX_NODES = 90
        private const val MAX_DEPTH = 30

        /** Last time Android told us the screen changed; used for event-driven settling. */
        @Volatile
        private var lastEventAtMs = 0L

        @Volatile
        var instance: ScreenAgentService? = null
            private set

        fun isRunning(): Boolean = instance != null

        private val KNOWN_PACKAGES = mapOf(
            "whatsapp" to "com.whatsapp",
            "instagram" to "com.instagram.android",
            "youtube" to "com.google.android.youtube",
            "chrome" to "com.android.chrome",
            "gmail" to "com.google.android.gm",
            "maps" to "com.google.android.apps.maps",
            "settings" to "com.android.settings",
            "camera" to "com.android.camera",
            "phone" to "com.android.dialer",
            "telegram" to "org.telegram.messenger",
            "spotify" to "com.spotify.music",
            "zomato" to "com.application.zomato",
            "swiggy" to "in.swiggy.android",
            "uber" to "com.ubercab",
            "ola" to "com.olacabs.customer",
            "flipkart" to "com.flipkart.android",
            "amazon" to "in.amazon.mShop.android.shopping",
            "linkedin" to "com.linkedin.android",
            "x" to "com.twitter.android",
            "facebook" to "com.facebook.katana",
            "gemini" to "com.google.android.apps.bard",
            "chatgpt" to "com.openai.chatgpt",
            "playstore" to "com.android.vending",
            "play store" to "com.android.vending",
            "clock" to "com.android.deskclock",
            "calculator" to "com.android.calculator2"
        )
    }
}
