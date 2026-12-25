package com.anyaagent.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.anyaagent.app.core.AppState
import com.anyaagent.app.core.AnyaStatus
import com.anyaagent.app.llm.ModelRouter
import com.anyaagent.app.service.AgentForegroundService
import com.anyaagent.app.service.OverlayService
import com.anyaagent.app.service.ScreenAgentService
import com.anyaagent.app.ui.AnyaTheme
import com.anyaagent.app.ui.HomeScreen
import com.anyaagent.app.ui.OnboardingScreen
import com.anyaagent.app.ui.PermissionsScreen
import com.anyaagent.app.ui.PrivacyScreen
import com.anyaagent.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    /** When true, the QS tile or another launcher asked Anya to start listening immediately. */
    const val EXTRA_START_LISTENING = "com.anyaagent.app.START_LISTENING"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.load()
        setContent {
            AnyaTheme { AnyaRoot() }
        }

        maybeStartListeningFromTile(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        maybeStartListeningFromTile(intent)
    }

    override fun onResume() {
        super.onResume()
        maybeStartOverlay()
    }

    private fun maybeStartListeningFromTile(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_START_LISTENING, false) == true) {
            // QS tile fallback: Anya was asked to start listening from the tile.
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                AgentForegroundService.listen(this)
            } else {
                askMic()
            }
        }
    }

    private fun maybeStartOverlay() {
        val prefs = AnyaApp.prefs
        if (!prefs.overlayBubble) return
        if (!Settings.canDrawOverlays(this)) return
        runCatching { startService(Intent(this, OverlayService::class.java)) }
    }

    private fun accessibilityEnabled(): Boolean {
        if (ScreenAgentService.isRunning()) return true
        val expected = "$packageName/${ScreenAgentService::class.java.name}"
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    @Composable
    private fun AnyaRoot() {
        val context = LocalContext.current
        val prefs = AnyaApp.prefs
        val secure = AnyaApp.secure
        val router = AnyaApp.router

        var screen by remember {
            mutableStateOf(
                when {
                    prefs.onboardingDone -> "home"
                    !prefs.privacyAccepted -> "privacy_consent"
                    else -> "onboarding"
                }
            )
        }
        var tick by remember { mutableIntStateOf(0) }

        // The phone's own Back button: leave a sub-screen, or stop a running task.
        val liveStatus by com.anyaagent.app.core.AppState.status.collectAsState()
        androidx.activity.compose.BackHandler {
            if (screen != "home") {
                if (screen != "privacy_consent") screen = "home"
            } else if (liveStatus != AnyaStatus.IDLE) {
                AgentForegroundService.stop(context)
            }
        }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) tick++
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { tick++ }
        // Read tick during composition so the rows refresh when the permission dialog closes.
        tick.hashCode()

        val micGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val notifGranted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val overlayGranted = Settings.canDrawOverlays(context)
        val accessibilityOn = accessibilityEnabled()
        val hasKey = router.hasAnyKey()

        val askMic: () -> Unit = {
            val wanted = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS,
                // "kya message aaya" bina screen tap kiye padhne ke liye
                Manifest.permission.READ_SMS,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ANSWER_PHONE_CALLS
            )
            // BLUETOOTH_CONNECT is API 31+ only.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                wanted.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            permissionLauncher.launch(wanted.toTypedArray())
        }

        when (screen) {
            "onboarding" -> OnboardingScreen(
                hasKey = hasKey,
                accessibilityOn = accessibilityOn,
                overlayOn = overlayGranted,
                micOn = micGranted,
                notifOn = notifGranted,
                onOpenAccessibility = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                },
                onOpenOverlay = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                },
                onAskMic = askMic,
                onAskNotif = askMic,
                onOpenKeys = { screen = "settings" },
                onFinish = {
                    prefs.onboardingDone = true
                    screen = "home"
                    (context as? MainActivity)?.maybeStartOverlay()
                }
            )

            "settings" -> SettingsScreen(
                prefs = prefs,
                secure = secure,
                router = router,
                onBack = { screen = if (prefs.onboardingDone) "home" else "onboarding" },
                onOpenPrivacy = { screen = "privacy" },
                onOpenPermissions = { screen = "permissions" }
            )

            "privacy" -> PrivacyScreen(onBack = { screen = "settings" })

            "permissions" -> PermissionsScreen(onBack = { screen = "settings" })

            "privacy_consent" -> PrivacyScreen(
                onBack = { },
                consent = true,
                onAccept = {
                    prefs.privacyAccepted = true
                    screen = "onboarding"
                }
            )

            else -> HomeScreen(
                onOpenSettings = { screen = "settings" },
                onSend = { text -> handleSend(context, text) },
                onListen = {
                    if (micGranted) {
                        AgentForegroundService.listen(context)
                    } else {
                        askMic()
                    }
                },
                onConfirm = {
                    AgentForegroundService.confirm(context)
                },
                onCancelPending = {
                    AppState.clearPending()
                    AppState.setStatus(AnyaStatus.IDLE)
                    AppState.addAnya("Theek hai, ruk gayi.")
                }
            )
        }

        if (!accessibilityOn && screen == "home") {
            // Home screen still works; Anya explains what is missing when a task starts.
        }
        tick.hashCode()
    }

    private fun handleSend(context: android.content.Context, text: String) {
        val pending = AppState.pending.value
        if (pending != null) {
            val lower = text.trim().lowercase()
            val yes = listOf("haan", "han", "yes", "ok", "okay", "kar do", "kardo", "theek hai")
                .any { lower == it || lower.startsWith("$it ") }
            val no = listOf("nahi", "no", "mat karo", "cancel", "ruk")
                .any { lower == it || lower.startsWith("$it ") }
            when {
                yes -> {
                    AgentForegroundService.confirm(context)
                    return
                }
                no -> {
                    AppState.clearPending()
                    AppState.addUser(text)
                    AppState.addAnya("Theek hai, main ruk gayi.")
                    return
                }
            }
        }
        AgentForegroundService.run(context, text)
    }
}
