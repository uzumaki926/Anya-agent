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
 * face with Haan / Nahi / Stop, so the app never has to be opened.
 */
class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var statusText: TextView? = null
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
                setColor(Color.parseColor("#F20B1118"))
                setStroke(dp(2), Color.parseColor("#00D2A0"))
            }
            alpha = 0.96f
            contentDescription = getString(R.string.app_name)
        }

        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#E8F4F8"))
            textSize = 13f
            maxLines = 3
            setPadding(dp(10), dp(6), dp(10), dp(4))
        }

        yesButton = panelButton("Haan") { AgentForegroundService.confirm(this@OverlayService) }
        noButton = panelButton("Nahi") {
            AppState.clearPending()
            AppState.setStatus(AnyaStatus.IDLE)
            AppState.addAnya("Theek hai, ruk gayi.")
        }

        micButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(Color.parseColor("#00D2A0"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { AgentForegroundService.listen(this@OverlayService) }
            contentDescription = "Speak"
        }
        val stopButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_stop)
            setColorFilter(Color.parseColor("#FF5252"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { AgentForegroundService.stop(this@OverlayService) }
            contentDescription = getString(R.string.notification_stop)
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(micButton, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(stopButton, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(yesButton, LinearLayout.LayoutParams(dp(64), dp(34)))
            addView(noButton, LinearLayout.LayoutParams(dp(60), dp(34)))
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#F2141F2A"), 16, Color.parseColor("#3300D2A0"))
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

        // FLAG_LAYOUT_NO_LIMITS REMOVED on Android 11+: it draws the bubble over the
        // status bar / camera cutout and makes it easy to lose off-screen.
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = windowBounds().height / 3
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
                        else -> AgentForegroundService.listen(this)
                    }
                    true
                }
                else -> false
            }
        }

        root = column
        params = layout
        runCatching { windowManager?.addView(column, layout) }
            .onFailure {
                // If the overlay window cannot be added (Android 15+ SAW exemption needs a
                // visible window), stop the service instead of claiming an exemption
                // without a visible window.
                stopSelf()
            }
    }

    /** Returns the current window bounds for bubble clamping and positioning. */
    private fun windowBounds(): android.graphics.Rect {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds
        } else {
            val metrics = resources.displayMetrics
            android.graphics.Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun panelButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#04120E"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor("#00D2A0"), 12)
            setOnClickListener { onClick() }
        }

    /** Mirrors what Anya is doing, and shows the yes/no buttons when she waits. */
    private fun observeState() {
        scope.launch {
            combine(AppState.status, AppState.caption, AppState.pending) { status, caption, pending ->
                Triple(status, caption, pending)
            }.collect { (status, caption, pending) ->
                val waiting = pending != null
                val busy = status != AnyaStatus.IDLE
                busyNow = busy
                panel?.visibility = if (waiting || busy) View.VISIBLE else View.GONE
                statusText?.text = when {
                    waiting -> "Agla step: ${pending!!.action.describe()}"
                    caption.isNotBlank() -> caption
                    status == AnyaStatus.LISTENING -> "Listening…"
                    status == AnyaStatus.THINKING -> "Soch rahi hoon…"
                    status == AnyaStatus.ACTING -> "Kaam kar rahi hoon…"
                    status == AnyaStatus.SPEAKING -> "Speaking…"
                    else -> ""
                }
                yesButton?.visibility = if (waiting) View.VISIBLE else View.GONE
                noButton?.visibility = if (waiting) View.VISIBLE else View.GONE
            }
        }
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
        root?.let { view -> runCatching { windowManager?.removeView(view) } }
        root = null
        super.onDestroy()
    }
}
