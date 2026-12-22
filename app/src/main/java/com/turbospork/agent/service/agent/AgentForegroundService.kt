package com.turbospork.agent.service.agent

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.turbospork.agent.MainActivity
import com.turbospork.agent.R
import com.turbospork.agent.SporkAgentApp
import com.turbospork.agent.service.voice.VoiceManager
import com.turbospork.agent.ui.FloatingOverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Resilient foreground service compliant with Android 14/15/16 foregroundServiceType rules.
 * Syncs Bluetooth SCO/A2DP audio diagnostics and honors Continuous vs Push-to-Talk mode.
 */
class AgentForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var voiceManager: VoiceManager
    private lateinit var app: SporkAgentApp
    private var projectionConsentActive = false

    override fun onCreate() {
        super.onCreate()
        app = application as SporkAgentApp
        createNotificationChannel()

        voiceManager = VoiceManager(
            context = this,
            onTranscript = { transcript -> app.agentController.handleUserCommand(transcript) },
            onBargeIn = { app.agentController.handleBargeIn() },
            onVoiceError = { err -> app.agentController.handleVoiceError(err) },
            onTranscriptWithAlternatives = { alts -> app.agentController.handleUserCommandAlternatives(alts) }
        )
        app.agentController.attachVoiceManager(voiceManager)

        serviceScope.launch {
            voiceManager.isListening.collectLatest { listening ->
                app.agentController.setListeningState(listening, voiceManager.partialText.value)
            }
        }
        serviceScope.launch {
            voiceManager.partialText.collectLatest { partial ->
                if (partial.isNotBlank()) {
                    app.agentController.setListeningState(voiceManager.isListening.value, partial)
                }
            }
        }
        serviceScope.launch {
            voiceManager.btDiagnostics.collectLatest { diag ->
                app.agentController.updateBtDiagnostics(diag)
            }
        }
        serviceScope.launch {
            voiceManager.micState.collectLatest { state ->
                app.agentController.updateMicState(state)
            }
        }
        serviceScope.launch {
            app.screenCaptureManager.blockedBanner.collectLatest { banner ->
                app.agentController.updateCaptureStatus(banner, app.screenCaptureManager.captureMode.value)
            }
        }
        serviceScope.launch {
            app.screenCaptureManager.captureMode.collectLatest { mode ->
                app.agentController.updateCaptureStatus(app.screenCaptureManager.blockedBanner.value, mode)
            }
        }
        serviceScope.launch {
            app.agentController.uiState.collectLatest { state ->
                if (_isRunning.value) {
                    updateNotification(state)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                app.agentController.emergencyStop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_RESUME -> {
                app.agentController.togglePause()
                return START_STICKY
            }
            ACTION_PREPARE_PROJECTION -> {
                // Pre-start foreground service before launching createScreenCaptureIntent()
                // (safe on Vivo FuntouchOS/OriginOS AND strict Android 14/15/16 FGS rules).
                val includeMpPre34 = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                val started = promoteToForeground(includeMediaProjection = includeMpPre34)
                if (started) {
                    _isRunning.value = true
                    app.agentController.setServiceRunning(true)
                    if (Settings.canDrawOverlays(this)) startOverlaySafely()
                }
                return START_STICKY
            }
            ACTION_ENABLE_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = getParcelableIntentExtra(intent, EXTRA_PROJECTION_DATA)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    projectionConsentActive = true
                    val promoted = promoteToForeground(includeMediaProjection = true)
                    val ok = if (promoted) {
                        app.agentController.screenCaptureManager.startSession(resultCode, data)
                    } else {
                        false
                    }
                    if (!ok) {
                        projectionConsentActive = false
                        app.agentController.screenCaptureManager.onConsentDeniedOrCancelled(userInitiated = false)
                        promoteToForeground(includeMediaProjection = false)
                    } else if (!_isRunning.value) {
                        _isRunning.value = true
                        app.agentController.setServiceRunning(true)
                        if (Settings.canDrawOverlays(this)) startOverlaySafely()
                    }
                } else {
                    app.agentController.screenCaptureManager.onConsentDeniedOrCancelled(userInitiated = true)
                    if (!_isRunning.value) {
                        stopSelf()
                    }
                }
                return START_STICKY
            }
        }

        val started = promoteToForeground(includeMediaProjection = projectionConsentActive)
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        app.agentController.setServiceRunning(true)

        voiceManager.setLanguage(app.keystoreManager.getSpeechLanguage())
        voiceManager.setPreferBluetoothAudio(app.keystoreManager.isPreferBluetoothAudio())
        voiceManager.setPreferOnlineSpeech(app.keystoreManager.isPreferOnlineSpeech())

        if (hasRecordAudioPermission() &&
            !app.agentController.uiState.value.isPaused &&
            app.keystoreManager.isContinuousListenMode()
        ) {
            voiceManager.startContinuousListening()
        }

        if (Settings.canDrawOverlays(this)) {
            startOverlaySafely()
        }

        return START_STICKY
    }

    private fun promoteToForeground(includeMediaProjection: Boolean): Boolean {
        val notification = buildNotification(app.agentController.uiState.value)

        var fgsType = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasRecordAudioPermission()) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (includeMediaProjection) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (includeMediaProjection) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasRecordAudioPermission()) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
        }

        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (_: SecurityException) {
            try {
                val fallbackType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fallbackType)
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun startOverlaySafely() {
        try {
            startService(Intent(this, FloatingOverlayService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun stopOverlaySafely() {
        try {
            stopService(Intent(this, FloatingOverlayService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(state: AgentUiState): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_PAUSE_RESUME),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when {
            state.isPaused -> "Paused · Tap Resume or Stop"
            state.currentThought.isNotBlank() -> state.currentThought.take(80)
            state.btDiagnostics.btMicRouteActive -> "BT Mic active · ${state.activeRouteLabel}"
            state.isListening -> "Listening · ${state.activeRouteLabel}"
            else -> "Ready · ${state.activeRouteLabel}"
        }

        val pauseLabel = if (state.isPaused) "Resume" else "Pause"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle("SporkAgent · ${state.status.label}")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent)
            .addAction(
                if (state.isPaused) R.drawable.ic_play else R.drawable.ic_pause,
                pauseLabel,
                pauseIntent
            )
            .addAction(R.drawable.ic_stop, "STOP", stopIntent)
            .build()
    }

    private fun updateNotification(state: AgentUiState) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun getParcelableIntentExtra(intent: Intent, key: String): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Intent::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    override fun onDestroy() {
        _isRunning.value = false
        projectionConsentActive = false
        app.agentController.setServiceRunning(false)
        app.agentController.detachVoiceManager()
        app.agentController.screenCaptureManager.releaseMediaProjection()
        voiceManager.release()
        stopOverlaySafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "spork_agent_fg_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.turbospork.agent.ACTION_START"
        const val ACTION_STOP = "com.turbospork.agent.ACTION_STOP"
        const val ACTION_PAUSE_RESUME = "com.turbospork.agent.ACTION_PAUSE_RESUME"
        const val ACTION_PREPARE_PROJECTION = "com.turbospork.agent.ACTION_PREPARE_PROJECTION"
        const val ACTION_ENABLE_PROJECTION = "com.turbospork.agent.ACTION_ENABLE_PROJECTION"

        const val EXTRA_PROJECTION_RESULT_CODE = "projection_result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (_: Exception) {
                context.stopService(Intent(context, AgentForegroundService::class.java))
            }
        }

        fun prepareForMediaProjection(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).setAction(ACTION_PREPARE_PROJECTION)
            ContextCompat.startForegroundService(context, intent)
        }

        fun attachMediaProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_ENABLE_PROJECTION
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
