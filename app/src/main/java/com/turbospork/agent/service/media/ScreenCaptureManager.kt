package com.turbospork.agent.service.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import com.turbospork.agent.data.security.PrivacySanitizer
import com.turbospork.agent.service.accessibility.CaptureBitmapResult
import com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class CaptureMode(val label: String) {
    MEDIA_PROJECTION("MediaProjection"),
    ACCESSIBILITY_SCREENSHOT("A11y Screenshot"),
    UI_TREE_ONLY("UI-Tree + Voice")
}

data class CaptureResult(
    val jpegBase64: String?,
    val modeUsed: CaptureMode,
    val fromCache: Boolean = false,
    val blockedNotice: String? = null
)

/**
 * On-demand screen capture manager with Vivo/OriginOS/FuntouchOS hardening:
 * - Guards against duplicate/stale ActivityResult tokens & looping OEM permission dialogs
 * - Caps frames at maxWidth = 720px, JPEG quality = 60% with screen-hash frame caching
 * - Automatic cascade:
 *   1. MediaProjection (when consented & running)
 *   2. Android 11+ AccessibilityService.takeScreenshot() fallback (fixes Vivo screen-share blocks)
 *   3. Explicit UI-tree + voice banner fallback without crashing or looping
 * - Always runs local PrivacySanitizer black-box redaction before returning Base64 bytes
 */
class ScreenCaptureManager(private val context: Context) {

    private val lock = Any()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var captureWidth: Int = 720
    private var captureHeight: Int = 1280

    // Duplicate/stale token & OEM denial loop guards
    private val consentRequestInFlight = AtomicBoolean(false)
    private var lastConsumedTokenHash: Int = 0
    private var denialCount: Int = 0
    private val spokenNoticeOnce = AtomicBoolean(false)

    // Compressed vision frame cache (keyed by screen hash + sensitive bounds hash)
    private var cachedFrameKey: Long = 0L
    private var cachedFrameBase64: String? = null
    private var cachedFrameAtMs: Long = 0L

    private val _captureMode = MutableStateFlow(CaptureMode.UI_TREE_ONLY)
    val captureMode: StateFlow<CaptureMode> = _captureMode.asStateFlow()

    private val _blockedBanner = MutableStateFlow<String?>(null)
    val blockedBanner: StateFlow<String?> = _blockedBanner.asStateFlow()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            releaseMediaProjection()
        }
    }

    fun isVivoDevice(): Boolean {
        val m = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase(Locale.ROOT)
        return m.contains("vivo") || m.contains("iqoo")
    }

    fun shouldAutoSkipProjectionPrompt(): Boolean {
        return denialCount >= if (isVivoDevice()) 1 else 2
    }

    /**
     * Prevents launching duplicate MediaProjection dialogs concurrently.
     */
    fun tryBeginConsentRequest(): Boolean {
        return consentRequestInFlight.compareAndSet(false, true)
    }

    /**
     * Clears in-flight consent state when user/OEM cancels or denies.
     */
    fun onConsentDeniedOrCancelled(userInitiated: Boolean = true) {
        consentRequestInFlight.set(false)
        if (userInitiated) {
            denialCount++
        }
        val a11yReady = ScreenControlAccessibilityService.instance != null
        _captureMode.value = if (a11yReady) CaptureMode.ACCESSIBILITY_SCREENSHOT else CaptureMode.UI_TREE_ONLY
        if (isVivoDevice() || denialCount >= 1) {
            val msg = buildBlockedMessage()
            _blockedBanner.value = msg
        }
    }

    fun resetDenialFlagForManualRetry(keepInFlight: Boolean = false) {
        denialCount = 0
        spokenNoticeOnce.set(false)
        if (!keepInFlight) consentRequestInFlight.set(false)
        _blockedBanner.value = null
    }

    /**
     * Initializes MediaProjection AFTER AgentForegroundService is active.
     * Rejects duplicate/stale ActivityResult tokens safely so Android 14+ never throws.
     */
    fun startSession(resultCode: Int, data: Intent): Boolean = synchronized(lock) {
        consentRequestInFlight.set(false)
        val tokenHash = System.identityHashCode(data)
        if (tokenHash != 0 && tokenHash == lastConsumedTokenHash && _isProjectionActive.value) {
            return true
        }
        // Reject reusing an already-consumed Intent when session stopped on Android 14+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            tokenHash != 0 && tokenHash == lastConsumedTokenHash
        ) {
            _blockedBanner.value = buildBlockedMessage()
            return false
        }

        releaseMediaProjectionInternal()
        return try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data) ?: run {
                onSessionBlockedInternal()
                return false
            }

            val thread = HandlerThread("SporkScreenCapture").apply { start() }
            val handler = Handler(thread.looper)

            // Mandatory on Android 14+ (API 34+): register callback BEFORE createVirtualDisplay()
            projection.registerCallback(projectionCallback, handler)

            val (screenW, screenH, density) = readDisplayMetrics()
            // Cap virtual display width to 720px for speed, low RAM & vision token savings
            val scale = if (screenW > MAX_CAPTURE_WIDTH) MAX_CAPTURE_WIDTH.toFloat() / screenW.toFloat() else 1f
            captureWidth = (screenW * scale).toInt().coerceAtLeast(320)
            captureHeight = (screenH * scale).toInt().coerceAtLeast(480)

            val reader = ImageReader.newInstance(
                captureWidth,
                captureHeight,
                PixelFormat.RGBA_8888,
                2
            )

            val display = projection.createVirtualDisplay(
                "SporkAgentCapture",
                captureWidth,
                captureHeight,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )

            mediaProjection = projection
            imageReader = reader
            virtualDisplay = display
            handlerThread = thread
            backgroundHandler = handler
            lastConsumedTokenHash = tokenHash
            denialCount = 0
            spokenNoticeOnce.set(false)
            _blockedBanner.value = null
            _captureMode.value = CaptureMode.MEDIA_PROJECTION
            _isProjectionActive.value = true
            true
        } catch (_: SecurityException) {
            onSessionBlockedInternal()
            false
        } catch (_: IllegalStateException) {
            onSessionBlockedInternal()
            false
        } catch (_: Exception) {
            onSessionBlockedInternal()
            false
        }
    }

    private fun onSessionBlockedInternal() {
        releaseMediaProjectionInternal()
        denialCount++
        val a11yReady = ScreenControlAccessibilityService.instance != null
        _captureMode.value = if (a11yReady) CaptureMode.ACCESSIBILITY_SCREENSHOT else CaptureMode.UI_TREE_ONLY
        _blockedBanner.value = buildBlockedMessage()
    }

    /**
     * Captures ONE single redacted & JPEG-compressed frame (max 720px, quality 60%).
     * Reuses cached frame instantaneously when `screenHash` (+ sensitive regions) is unchanged.
     * Cascades: MediaProjection -> AccessibilityService.takeScreenshot() -> explicit UI-tree-only notice.
     */
    suspend fun captureWithCascade(
        screenHash: Int,
        sensitiveBounds: List<Rect>,
        screenWidth: Int,
        screenHeight: Int
    ): CaptureResult = withContext(Dispatchers.Default) {
        val frameKey = computeFrameKey(screenHash, sensitiveBounds)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (frameKey != 0L && frameKey == cachedFrameKey && cachedFrameBase64 != null &&
                (now - cachedFrameAtMs) < FRAME_CACHE_TTL_MS
            ) {
                return@withContext CaptureResult(
                    jpegBase64 = cachedFrameBase64,
                    modeUsed = _captureMode.value,
                    fromCache = true
                )
            }
        }

        // Tier 1 (Visual): Active MediaProjection session
        if (_isProjectionActive.value) {
            val mpBitmap = grabSingleProjectionBitmap()
            if (mpBitmap != null) {
                return@withContext try {
                    val base64 = PrivacySanitizer.redactAndCompressBitmap(
                        source = mpBitmap,
                        sensitiveBounds = sensitiveBounds,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        maxWidth = MAX_CAPTURE_WIDTH,
                        jpegQuality = JPEG_QUALITY
                    )
                    cacheFrame(frameKey, base64, now)
                    _captureMode.value = CaptureMode.MEDIA_PROJECTION
                    CaptureResult(base64, CaptureMode.MEDIA_PROJECTION)
                } finally {
                    mpBitmap.recycle()
                }
            }
        }

        // Tier 2 (Visual Fallback): Android 11+ native AccessibilityService.takeScreenshot()
        val a11y = ScreenControlAccessibilityService.instance
        if (a11y != null) {
            when (val res = a11y.takeScreenshotBitmap()) {
                is CaptureBitmapResult.Success -> {
                    return@withContext try {
                        val base64 = PrivacySanitizer.redactAndCompressBitmap(
                            source = res.bitmap,
                            sensitiveBounds = sensitiveBounds,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            maxWidth = MAX_CAPTURE_WIDTH,
                            jpegQuality = JPEG_QUALITY
                        )
                        cacheFrame(frameKey, base64, now)
                        _captureMode.value = CaptureMode.ACCESSIBILITY_SCREENSHOT
                        CaptureResult(base64, CaptureMode.ACCESSIBILITY_SCREENSHOT)
                    } finally {
                        res.bitmap.recycle()
                    }
                }
                is CaptureBitmapResult.Failure -> {
                    if (res.isSecureWindow) {
                        // Do not treat FLAG_SECURE banking/password windows as OEM failure
                        return@withContext CaptureResult(
                            jpegBase64 = null,
                            modeUsed = CaptureMode.UI_TREE_ONLY,
                            blockedNotice = null
                        )
                    }
                }
            }
        }

        // Tier 3 (Last Resort): Explicit banner + one-time voice notice; keep running in UI-tree mode!
        _captureMode.value = CaptureMode.UI_TREE_ONLY
        val msg = buildBlockedMessage()
        _blockedBanner.value = msg
        val shouldSpeak = spokenNoticeOnce.compareAndSet(false, true)
        CaptureResult(
            jpegBase64 = null,
            modeUsed = CaptureMode.UI_TREE_ONLY,
            blockedNotice = if (shouldSpeak) msg else null
        )
    }

    /** Backward-compatible helper wrapper. */
    suspend fun captureRedactedJpegBase64(
        sensitiveBounds: List<Rect>,
        screenWidth: Int,
        screenHeight: Int
    ): Result<String> {
        val res = captureWithCascade(
            screenHash = 0,
            sensitiveBounds = sensitiveBounds,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        return if (res.jpegBase64 != null) {
            Result.success(res.jpegBase64)
        } else {
            Result.failure(IllegalStateException(res.blockedNotice ?: buildBlockedMessage()))
        }
    }

    private fun buildBlockedMessage(): String {
        return if (isVivoDevice()) {
            "Vivo screen share blocked; running in UI-tree + voice mode"
        } else {
            "Screen capture blocked; running in UI-tree + voice mode"
        }
    }

    private fun cacheFrame(key: Long, base64: String, nowMs: Long) = synchronized(lock) {
        if (key != 0L) {
            cachedFrameKey = key
            cachedFrameBase64 = base64
            cachedFrameAtMs = nowMs
        }
    }

    fun clearFrameCache() = synchronized(lock) {
        cachedFrameKey = 0L
        cachedFrameBase64 = null
        cachedFrameAtMs = 0L
    }

    private fun computeFrameKey(screenHash: Int, sensitiveBounds: List<Rect>): Long {
        if (screenHash == 0) return 0L
        var h = screenHash.toLong()
        h = 31L * h + sensitiveBounds.size
        for (r in sensitiveBounds) {
            h = 31L * h + r.left + r.top * 7L + r.right * 13L + r.bottom * 19L
        }
        return h
    }

    private suspend fun grabSingleProjectionBitmap(): Bitmap? {
        repeat(3) { attempt ->
            val bitmap = synchronized(lock) {
                val reader = imageReader ?: return null
                val image = reader.acquireLatestImage() ?: return@synchronized null
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * image.width
                    val paddedWidth = image.width + (rowPadding / pixelStride.coerceAtLeast(1))

                    val temp = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
                    temp.copyPixelsFromBuffer(buffer)
                    if (paddedWidth == image.width) {
                        temp
                    } else {
                        val cropped = Bitmap.createBitmap(temp, 0, 0, image.width, image.height)
                        temp.recycle()
                        cropped
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    image.close()
                }
            }
            if (bitmap != null) return bitmap
            if (attempt < 2) delay(60L)
        }
        return null
    }

    fun releaseMediaProjection() = synchronized(lock) {
        releaseMediaProjectionInternal()
    }

    private fun releaseMediaProjectionInternal() {
        _isProjectionActive.value = false
        clearFrameCache()
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        try {
            handlerThread?.quitSafely()
        } catch (_: Exception) {
        }
        handlerThread = null
        backgroundHandler = null
        if (ScreenControlAccessibilityService.instance != null) {
            _captureMode.value = CaptureMode.ACCESSIBILITY_SCREENSHOT
        } else {
            _captureMode.value = CaptureMode.UI_TREE_ONLY
        }
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay?.getMetrics(dm)
        val density = if (dm.densityDpi > 0) dm.densityDpi else context.resources.displayMetrics.densityDpi
        return Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), density)
    }

    companion object {
        const val MAX_CAPTURE_WIDTH = 720
        const val JPEG_QUALITY = 60
        private const val FRAME_CACHE_TTL_MS = 12_000L

        private val _isProjectionActive = MutableStateFlow(false)
        val isProjectionActive: StateFlow<Boolean> = _isProjectionActive.asStateFlow()
    }
}
