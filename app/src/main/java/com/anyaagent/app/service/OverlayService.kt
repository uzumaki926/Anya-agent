package com.anyaagent.app.service

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.anyaagent.app.MainActivity
import com.anyaagent.app.R
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.ListenTrigger
import com.anyaagent.app.core.PendingRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The little Anya that floats over other apps.
 *
 * Tap the face to talk, drag to move, long press to open the app. When Anya needs
 * a yes (money, sending a message) or is working, a small panel opens next to the
 * face with Yes / No / Stop, so the app never has to be opened.
 */
private data class OverlayState(
    val status: AnyaStatus,
    val caption: String,
    val pending: PendingRun?,
    val progress: AppState.Progress?
)

class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var statusText: TextView? = null
    private var faceView: ImageView? = null
    private var pulse: android.animation.ObjectAnimator? = null
    /** True while Anya is thinking/acting, so a bubble tap can stop her. */
    private var busyNow = false
    private var yesButton: TextView? = null
    private var noButton: TextView? = null
    private var micButton: ImageView? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !android.provider.Settings.canDrawOverlays(this)
        ) {
            stopSelf()
            return
        }
        showBubble()
        observeState()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Visible window bounds (API 30+): accounts for gesture bars, cutouts and foldables. */
    private fun windowBounds(): android.graphics.Rect = runCatching {
        (getSystemService(WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
    }.getOrDefault(
        android.graphics.Rect(
            0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels
        )
    )

    private fun rounded(color: Int, radiusDp: Int = 18, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            stroke?.let { setStroke(dp(1), it) }
        }

    private fun showBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val bubbleSize = dp(58)
        val face = ImageView(this).apply {
            setImageResource(R.drawable.ic_anya_face)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F214141F"))
                setStroke(dp(2), Color.parseColor("#FF6D4AFF"))
            }
            alpha = 0.96f
            contentDescription = getString(R.string.app_name)
        }

        faceView = face

        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#F6F6FB"))
            textSize = 13f
            maxLines = 3
            setPadding(dp(10), dp(6), dp(10), dp(4))
        }

        yesButton = panelButton("Yes") { AgentForegroundService.confirm(this@OverlayService) }
        noButton = panelButton("No") {
            AppState.clearPending()
            AppState.setStatus(AnyaStatus.IDLE)
            AppState.addAnya("Okay, stopped.")
        }

        micButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(Color.parseColor("#FFB8A6FF"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { startListening() }
            contentDescription = "Speak"
        }
        val stopButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_stop)
            setColorFilter(Color.parseColor("#FF6B81"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { AgentForegroundService.stop(this@OverlayService) }
            contentDescription = getString(R.string.notification_stop)
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(micButton, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(stopButton, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(yesButton, LinearLayout.LayoutParams(dp(76), dp(48)))
            addView(noButton, LinearLayout.LayoutParams(dp(64), dp(48)))
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#F2171722"), 16, Color.parseColor("#556D4AFF"))
            setPadding(dp(4), dp(2), dp(4), dp(4))
            addView(statusText)
            addView(buttonRow)
            visibility = View.GONE
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(face, LinearLayout.LayoutParams(bubbleSize, bubbleSize))
            addView(
                panel,
                LinearLayout.LayoutParams(dp(240), LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) }
            )
        }

        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            // No FLAG_LAYOUT_NO_LIMITS on Android 11+: it draws the bubble over the
            // status bar / camera cutout and makes it easy to lose off-screen.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = windowBounds().height() / 3
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var downTime = 0L

        face.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layout.x
                    initialY = layout.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    downTime = System.currentTimeMillis()
                    face.animate().scaleX(1.08f).scaleY(1.08f).setDuration(90).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12) moved = true
                    // Keep the bubble reachable: never let a drag push it off the screen.
                    val bounds = windowBounds()
                    val maxX = (bounds.width() - column.width).coerceAtLeast(0)
                    val maxY = (bounds.height() - column.height).coerceAtLeast(0)
                    layout.x = (initialX + dx).coerceIn(0, maxX)
                    layout.y = (initialY + dy).coerceIn(0, maxY)
                    runCatching { windowManager?.updateViewLayout(column, layout) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    face.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    val held = System.currentTimeMillis() - downTime
                    when {
                        moved -> Unit
                        held > 600 -> openApp()
                        // While she is working, tapping the bubble means STOP.
                        busyNow -> AgentForegroundService.stop(this)
                        else -> startListening()
                    }
                    true
                }
                else -> false
            }
        }

        root = column
        params = layout
        val added = runCatching { windowManager?.addView(column, layout) }.isSuccess
        if (!added) {
            // Overlay permission revoked, or Android refused the window (e.g. foldable
            // resize). Don't leave a windowless service running: Android 15+ only grants
            // the background foreground-service exemption while this window is visible.
            stopSelf()
        }
    }

    /**
     * Android 15+ can refuse a background foreground-service start even from a bubble tap.
     * The overlay permission lets us open the activity instead, which then starts listening.
     */
    private fun startListening() {
        if (AgentForegroundService.listen(this)) return
        runCatching {
            val open = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ListenTrigger.EXTRA_START_LISTENING, true)
            startActivity(ListenTrigger.attach(this, open))
        }
    }

    private fun panelButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#F6F6FB"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor("#FF6D4AFF"), 12)
            setOnClickListener { onClick() }
        }

    /** Mirrors what Anya is doing, and shows the yes/no buttons when she waits. */
    private fun observeState() {
        scope.launch {
            combine(
                AppState.status, AppState.caption, AppState.pending, AppState.progress
            ) { status, caption, pending, progress ->
                OverlayState(status, caption, pending, progress)
            }.collect { st ->
                val status = st.status
                val caption = st.caption
                val pending = st.pending
                val progress = st.progress
                val waiting = pending != null
                val busy = status != AnyaStatus.IDLE
                busyNow = busy
                panel?.visibility = if (waiting || busy) View.VISIBLE else View.GONE
                val progressLine = progress?.let { p ->
                    val pct = if (p.total > 0) (p.done * 100 / p.total) else 0
                    "${p.done}/${p.total} done · $pct%\n${p.step}"
                }
                statusText?.text = when {
                    waiting -> "Next step: ${pending!!.action.describe()}"
                    !progressLine.isNullOrBlank() -> progressLine
                    caption.isNotBlank() -> caption
                    status == AnyaStatus.LISTENING -> "Listening…"
                    status == AnyaStatus.THINKING -> "Planning…"
                    status == AnyaStatus.ACTING -> "Working…"
                    status == AnyaStatus.SPEAKING -> "Speaking…"
                    status == AnyaStatus.ERROR -> "Something went wrong"
                    else -> ""
                }
                // Waves around the bubble while she listens, plans, works or speaks.
                if (busy) startPulse() else stopPulse()
                yesButton?.visibility = if (waiting) View.VISIBLE else View.GONE
                noButton?.visibility = if (waiting) View.VISIBLE else View.GONE
            }
        }
    }

    /** A gentle scale pulse on the floating face — only while something is happening. */
    private fun startPulse() {
        if (pulse?.isRunning == true) return
        val view = faceView ?: return
        pulse = android.animation.ObjectAnimator.ofFloat(view, "scaleX", 1f, 1.12f, 1f).apply {
            duration = 900
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        }
        pulse?.start()
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        faceView?.scaleX = 1f
        faceView?.scaleY = 1f
    }

    private fun openApp() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    override fun onDestroy() {
        scope.cancel()
        // The pulse is INFINITE; cancel it before the view goes away.
        pulse?.cancel()
        pulse = null
        root?.let { view -> runCatching { windowManager?.removeView(view) } }
        root = null
        super.onDestroy()
    }
}
