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

/**
 * On-demand screen capture manager with:
 * - Android 14+ compliant MediaProjection lifecycle (registers Callback BEFORE createVirtualDisplay)
 * - Zero continuous 30 FPS streaming (captures 1 frame ONLY when visual fallback is requested)
 * - Automatic Android 11+ AccessibilityService.takeScreenshot() fallback when MediaProjection isn't active
 * - Local PrivacySanitizer redaction (black boxes over sensitive node bounds) + JPEG compression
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

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            releaseMediaProjection()
        }
    }

    /**
     * Initializes MediaProjection AFTER AgentForegroundService has started with
     * FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION and received user consent for this session.
     */
    fun startSession(resultCode: Int, data: Intent): Boolean = synchronized(lock) {
        releaseMediaProjectionInternal()
        return try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data) ?: return false

            val thread = HandlerThread("SporkScreenCapture").apply { start() }
            val handler = Handler(thread.looper)

            // Mandatory on Android 14+ (API 34+): register callback BEFORE createVirtualDisplay()
            projection.registerCallback(projectionCallback, handler)

            val (screenW, screenH, density) = readDisplayMetrics()
            // Cap virtual display width to 800px for low RAM & free-tier vision token savings
            val scale = if (screenW > 800) 800f / screenW.toFloat() else 1f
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
            _isProjectionActive.value = true
            true
        } catch (_: Exception) {
            releaseMediaProjectionInternal()
            false
        }
    }

    /**
     * Captures ONE single redacted & JPEG-compressed frame as Base64.
     * Prefers active MediaProjection session, falling back to Android 11+ AccessibilityService.takeScreenshot().
     */
    suspend fun captureRedactedJpegBase64(
        sensitiveBounds: List<Rect>,
        screenWidth: Int,
        screenHeight: Int
    ): Result<String> = withContext(Dispatchers.Default) {
        // 1. Try MediaProjection if session is active
        val mpBitmap = if (_isProjectionActive.value) {
            grabSingleProjectionBitmap()
        } else {
            null
        }

        if (mpBitmap != null) {
            return@withContext try {
                val base64 = PrivacySanitizer.redactAndCompressBitmap(
                    source = mpBitmap,
                    sensitiveBounds = sensitiveBounds,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    maxWidth = 800,
                    jpegQuality = 68
                )
                Result.success(base64)
            } finally {
                mpBitmap.recycle()
            }
        }

        // 2. Fallback to Android 11+ native AccessibilityService.takeScreenshot()
        val a11y = ScreenControlAccessibilityService.instance
            ?: return@withContext Result.failure(IllegalStateException("Accessibility Service not running"))

        when (val res = a11y.takeScreenshotBitmap()) {
            is CaptureBitmapResult.Success -> {
                try {
                    val base64 = PrivacySanitizer.redactAndCompressBitmap(
                        source = res.bitmap,
                        sensitiveBounds = sensitiveBounds,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        maxWidth = 800,
                        jpegQuality = 68
                    )
                    Result.success(base64)
                } finally {
                    res.bitmap.recycle()
                }
            }
            is CaptureBitmapResult.Failure -> {
                Result.failure(IllegalStateException(res.reason))
            }
        }
    }

    private suspend fun grabSingleProjectionBitmap(): Bitmap? {
        repeat(4) { attempt ->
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
            if (attempt < 3) delay(120L)
        }
        return null
    }

    fun releaseMediaProjection() = synchronized(lock) {
        releaseMediaProjectionInternal()
    }

    private fun releaseMediaProjectionInternal() {
        _isProjectionActive.value = false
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
        private val _isProjectionActive = MutableStateFlow(false)
        val isProjectionActive: StateFlow<Boolean> = _isProjectionActive.asStateFlow()
    }
}
