package com.turbospork.agent.ui

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.turbospork.agent.MainActivity
import com.turbospork.agent.R
import com.turbospork.agent.SporkAgentApp
import com.turbospork.agent.service.agent.AgentStatus
import com.turbospork.agent.service.agent.AgentUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Lightweight native WindowManager floating overlay:
 * - Draggable status bubble with color-coded live agent state
 * - Expandable control pill with Push-to-Talk Mic, Pause/Resume, Open App & 1-tap Emergency STOP
 * - Non-touchable glowing tap-indicator dot shown ~180ms before dispatchGesture
 * - Compact floating Safety Confirmation card for destructive actions
 */
class FloatingOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var rootContainer: LinearLayout? = null
    private var bubbleView: ImageView? = null
    private var expandedPill: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var pauseBtnView: ImageView? = null
    private var rootParams: WindowManager.LayoutParams? = null

    private var tapDotView: View? = null
    private var confirmCardView: LinearLayout? = null

    private var isExpanded = false
    private lateinit var app: SporkAgentApp

    override fun onCreate() {
        super.onCreate()
        app = application as SporkAgentApp
        instance = this

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildBubbleOverlay()

        scope.launch {
            app.agentController.uiState.collectLatest { state ->
                updateBubbleVisuals(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun buildBubbleOverlay() {
        val wm = windowManager ?: return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val bubbleSize = dp(50)
        val bubble = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_mic))
            setColorFilter(Color.WHITE)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = createCircleDrawable(Color.parseColor("#141E28"), Color.parseColor("#00D2A0"), dp(3))
            elevation = dp(8).toFloat()
            contentDescription = "SporkAgent floating control"
        }

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(6), dp(8), dp(6))
            background = createRoundedDrawable(Color.parseColor("#EB0C1219"), Color.parseColor("#2B3B4D"), dp(26), dp(1))
            elevation = dp(8).toFloat()
        }

        val statusLabel = TextView(this).apply {
            text = "Idle"
            setTextColor(Color.parseColor("#EBF2F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(8), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(220)
        }

        // Push-to-talk / explicit barge-in mic button (routes via BT SCO/BLE headset when connected!)
        val pttBtn = createOverlayIconButton(R.drawable.ic_mic, "#0A3A33", "#00D2A0", "Speak / Interrupt") {
            app.agentController.triggerPushToTalk()
        }

        val pauseBtn = createOverlayIconButton(R.drawable.ic_pause, "#1C2937", "#EBF2F7", "Pause") {
            app.agentController.togglePause()
        }

        val stopBtn = createOverlayIconButton(R.drawable.ic_stop, "#FF5252", "#FFFFFF", "Emergency Stop") {
            app.agentController.emergencyStop()
        }

        val openBtn = createOverlayIconButton(R.drawable.ic_shield, "#1C2937", "#4DA3FF", "Open App") {
            val open = Intent(this@FloatingOverlayService, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            try {
                startActivity(open)
            } catch (_: Exception) {
            }
            toggleExpanded(false)
        }

        pill.addView(statusLabel)
        pill.addView(pttBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(5) })
        pill.addView(pauseBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(5) })
        pill.addView(stopBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(5) })
        pill.addView(openBtn, LinearLayout.LayoutParams(dp(34), dp(34)))

        container.addView(bubble, LinearLayout.LayoutParams(bubbleSize, bubbleSize))
        container.addView(
            pill,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(180)
        }

        attachDragAndTapListener(bubble, params)

        try {
            wm.addView(container, params)
            rootContainer = container
            bubbleView = bubble
            expandedPill = pill
            statusTextView = statusLabel
            pauseBtnView = pauseBtn
            rootParams = params
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun createOverlayIconButton(
        iconRes: Int,
        bgHex: String,
        tintHex: String,
        desc: String,
        onClick: () -> Unit
    ): ImageView {
        return ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            setColorFilter(Color.parseColor(tintHex))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = createCircleDrawable(Color.parseColor(bgHex), Color.TRANSPARENT, 0)
            contentDescription = desc
            setOnClickListener { onClick() }
        }
    }

    private fun attachDragAndTapListener(target: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        params.x = (initialX + dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(0)
                        try {
                            rootContainer?.let { windowManager?.updateViewLayout(it, params) }
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleExpanded(!isExpanded)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleExpanded(expand: Boolean) {
        isExpanded = expand
        expandedPill?.visibility = if (expand) View.VISIBLE else View.GONE
    }

    private fun updateBubbleVisuals(state: AgentUiState) {
        val strokeColor = when (state.status) {
            AgentStatus.LISTENING -> Color.parseColor("#00D2A0")
            AgentStatus.THINKING -> Color.parseColor("#4DA3FF")
            AgentStatus.ACTING -> Color.parseColor("#FFB74D")
            AgentStatus.SPEAKING -> Color.parseColor("#00E5FF")
            AgentStatus.INTERRUPTED -> Color.parseColor("#FF7043")
            AgentStatus.AWAITING_CONFIRMATION -> Color.parseColor("#FF9800")
            AgentStatus.RATE_LIMITED -> Color.parseColor("#FFC107")
            AgentStatus.ERROR -> Color.parseColor("#FF5252")
            AgentStatus.PAUSED -> Color.parseColor("#607D8B")
            AgentStatus.IDLE -> Color.parseColor("#455A64")
        }

        val iconRes = when {
            state.status == AgentStatus.ACTING || state.status == AgentStatus.THINKING -> R.drawable.ic_shield
            state.isPaused -> R.drawable.ic_pause
            else -> R.drawable.ic_mic
        }

        bubbleView?.apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes))
            background = createCircleDrawable(Color.parseColor("#E6141E28"), strokeColor, dp(3))
        }

        pauseBtnView?.setImageDrawable(
            ContextCompat.getDrawable(
                this,
                if (state.isPaused) R.drawable.ic_play else R.drawable.ic_pause
            )
        )

        statusTextView?.text = when {
            state.status == AgentStatus.RATE_LIMITED && state.rateLimitCountdownSec > 0 ->
                "429 (${state.rateLimitCountdownSec}s)"
            state.taskPillText.isNotBlank() ->
                state.taskPillText
            state.btDiagnostics.btMicRouteActive && state.status == AgentStatus.LISTENING ->
                "BT Mic · ${state.micState.label}"
            else -> "${state.status.label} · Mic: ${state.micState.label}"
        }

        if (state.taskPillText.isNotBlank() ||
            state.status == AgentStatus.ACTING ||
            state.status == AgentStatus.INTERRUPTED ||
            state.status == AgentStatus.ERROR ||
            state.status == AgentStatus.RATE_LIMITED
        ) {
            toggleExpanded(true)
        }
    }

    private fun showDotInternal(x: Int, y: Int) {
        mainHandler.post {
            hideDotInternal()
            val wm = windowManager ?: return@post
            if (!Settings.canDrawOverlays(this)) return@post

            val size = dp(38)
            val dot = View(this).apply {
                background = createCircleDrawable(Color.parseColor("#5500D2A0"), Color.parseColor("#00D2A0"), dp(3))
            }

            val params = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = (x - size / 2).coerceAtLeast(0)
                this.y = (y - size / 2).coerceAtLeast(0)
            }

            try {
                wm.addView(dot, params)
                tapDotView = dot
            } catch (_: Exception) {
            }
        }
    }

    private fun hideDotInternal() {
        mainHandler.post {
            tapDotView?.let { v ->
                try {
                    windowManager?.removeView(v)
                } catch (_: Exception) {
                }
            }
            tapDotView = null
        }
    }

    private fun showConfirmInternal(message: String) {
        mainHandler.post {
            hideConfirmInternal()
            val wm = windowManager ?: return@post
            if (!Settings.canDrawOverlays(this)) return@post

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = createRoundedDrawable(Color.parseColor("#F5141E28"), Color.parseColor("#FFB74D"), dp(16), dp(2))
                elevation = dp(12).toFloat()
            }

            val title = TextView(this).apply {
                text = "Safety Confirmation"
                setTextColor(Color.parseColor("#FFB74D"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }

            val body = TextView(this).apply {
                text = message
                setTextColor(Color.parseColor("#EBF2F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(6), 0, dp(12))
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }

            val cancelBtn = TextView(this).apply {
                text = "CANCEL"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = createRoundedDrawable(Color.parseColor("#FF5252"), Color.TRANSPARENT, dp(10), 0)
                setOnClickListener { app.agentController.resolveConfirmation(false) }
            }

            val confirmBtn = TextView(this).apply {
                text = "ALLOW TAP"
                setTextColor(Color.parseColor("#03231B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = createRoundedDrawable(Color.parseColor("#00D2A0"), Color.TRANSPARENT, dp(10), 0)
                setOnClickListener { app.agentController.resolveConfirmation(true) }
            }

            row.addView(
                cancelBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            )
            row.addView(confirmBtn)

            card.addView(title)
            card.addView(body)
            card.addView(row)

            val params = WindowManager.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.88f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                y = dp(90)
            }

            try {
                wm.addView(card, params)
                confirmCardView = card
            } catch (_: Exception) {
            }
        }
    }

    private fun hideConfirmInternal() {
        mainHandler.post {
            confirmCardView?.let { v ->
                try {
                    windowManager?.removeView(v)
                } catch (_: Exception) {
                }
            }
            confirmCardView = null
        }
    }

    private fun createCircleDrawable(fill: Int, stroke: Int, strokeWidth: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            if (strokeWidth > 0) setStroke(strokeWidth, stroke)
        }
    }

    private fun createRoundedDrawable(fill: Int, stroke: Int, radius: Int, strokeWidth: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius.toFloat()
            setColor(fill)
            if (strokeWidth > 0) setStroke(strokeWidth, stroke)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        mainHandler.removeCallbacksAndMessages(null)
        tapDotView?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        confirmCardView?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        rootContainer?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        rootContainer = null
        tapDotView = null
        confirmCardView = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        private var instance: FloatingOverlayService? = null

        fun showTapIndicator(x: Int, y: Int) {
            instance?.showDotInternal(x, y)
        }

        fun hideTapIndicator() {
            instance?.hideDotInternal()
        }

        fun showConfirmDialog(message: String) {
            instance?.showConfirmInternal(message)
        }

        fun hideConfirmDialog() {
            instance?.hideConfirmInternal()
        }
    }
}
