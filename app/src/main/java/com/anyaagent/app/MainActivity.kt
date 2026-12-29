package com.anyaagent.app

import com.anyaagent.app.ui.theme.*
import androidx.compose.material3.MaterialTheme
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
import com.anyaagent.app.ui.HomeScreen
import com.anyaagent.app.ui.LiveCallScreen
import com.anyaagent.app.ui.OnboardingScreen
import com.anyaagent.app.ui.PermissionsScreen
import com.anyaagent.app.ui.PrivacyScreen
import com.anyaagent.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private var startListeningOnLaunch = false
    private var listenRequestRejected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15/16 enforce edge-to-edge (no opt-out on API 36). Draw edge to edge
        // and let Scaffold/insets keep controls clear of the status and gesture bars.
        enableEdgeToEdge()
        AppState.load()
        // Exported launcher activity: a raw EXTRA_START_LISTENING from another app
        // must not open the microphone. Only our Quick Settings tile has the nonce.
        handleListenIntent(intent)
        setContent {
            AnyaTheme { AnyaRoot() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleListenIntent(intent)
        maybeStartListeningFromTile()
    }

    private fun handleListenIntent(intent: Intent?) {
        val requested = com.anyaagent.app.core.ListenTrigger.isRequested(intent)
        startListeningOnLaunch = com.anyaagent.app.core.ListenTrigger.isValid(this, intent)
        listenRequestRejected = requested && !startListeningOnLaunch
    }

    override fun onResume() {
        super.onResume()
        maybeStartOverlay()
        maybeStartListeningFromTile()
    }

    /** Fallback path when the Quick Settings tile could not start the FGS in background. */
    private fun maybeStartListeningFromTile() {
        if (listenRequestRejected) {
            listenRequestRejected = false
            AppState.addAnya(
                "Voice start request expire ho gaya. Quick Settings tile dobara dabao.",
                error = true
            )
        }
        if (!startListeningOnLaunch) return
        startListeningOnLaunch = false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            if (!AgentForegroundService.listen(this)) {
                AppState.addAnya(
                    "Listening start nahi hui. Anya ko foreground me khol ke dobara try karo.",
                    error = true
                )
            }
        } else {
            AppState.addAnya("Microphone permission chahiye. App khol ke allow karo.", error = true)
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

        // gate = the first-run flow; once passed, the app is a four-tab shell.
        var gate by remember {
            mutableStateOf(
                when {
                    prefs.onboardingDone -> "app"
                    !prefs.privacyAccepted -> "privacy_consent"
                    else -> "onboarding"
                }
            )
        }
        var tab by remember { mutableStateOf("home") }
        var sub by remember { mutableStateOf<String?>(null) }
        var tick by remember { mutableIntStateOf(0) }

        // The phone's own Back button: leave a sub-screen, or stop a running task.
        val liveStatus by com.anyaagent.app.core.AppState.status.collectAsState()
        val inCall by com.anyaagent.app.core.AppState.inCall.collectAsState()
        androidx.activity.compose.BackHandler {
            when {
                gate != "app" -> Unit
                inCall -> AgentForegroundService.endLiveCall(context)
                sub != null -> sub = null
                tab != "home" -> tab = "home"
                liveStatus != AnyaStatus.IDLE -> AgentForegroundService.stop(context)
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

        val micGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val notifGranted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val overlayGranted = Settings.canDrawOverlays(context)
        val accessibilityOn = accessibilityEnabled()
        val hasKey = router.hasAnyKey()

        // The microphone prompt asks for the microphone and notifications only. The rest
        // (SMS, call log, contacts, phone state) are asked for separately, on their own
        // button in Settings -> Permissions, so consent is per purpose.
        val askMic: () -> Unit = {
            // POST_NOTIFICATIONS exists from Android 13 (API 33); on Android 11/12
            // notifications are controlled by the app's system setting instead.
            val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                wanted.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(wanted.toTypedArray())
        }
        if (gate == "privacy_consent") {
            PrivacyScreen(
                onBack = { },
                consent = true,
                onAccept = {
                    prefs.privacyAccepted = true
                    gate = "onboarding"
                }
            )
        } else if (gate == "onboarding") {
            OnboardingScreen(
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
                onOpenKeys = {
                    prefs.onboardingDone = true
                    gate = "app"
                    tab = "settings"
                },
                onFinish = {
                    prefs.onboardingDone = true
                    gate = "app"
                    (context as? MainActivity)?.maybeStartOverlay()
                },
                keylessConsent = prefs.keylessConsent,
                onKeylessConsent = { prefs.keylessConsent = it }
            )
        } else if (inCall) {
            LiveCallScreen(
                onEnd = { AgentForegroundService.endLiveCall(context) },
                onMute = { AgentForegroundService.toggleCallMute(context) },
                onSendText = { text -> handleSend(context, text) },
                onConfirm = { AgentForegroundService.confirm(context) },
                onCancelPending = {
                    AppState.clearPending()
                    AppState.setStatus(AnyaStatus.IDLE)
                    AppState.addAnya("Theek hai, ruk gayi.")
                }
            )
        } else {
            AppShell(
                tab = tab,
                sub = sub,
                tick = tick,
                onTab = { id -> tab = id; sub = null },
                onSub = { id -> sub = id },
                prefs = prefs,
                secure = secure,
                router = router,
                onSend = { text -> handleSend(context, text) },
                onListen = {
                    if (micGranted) {
                        AgentForegroundService.listen(context)
                    } else {
                        askMic()
                    }
                },
                onConfirm = { AgentForegroundService.confirm(context) },
                onCancelPending = {
                    AppState.clearPending()
                    AppState.setStatus(AnyaStatus.IDLE)
                    AppState.addAnya("Theek hai, ruk gayi.")
                },
                onLiveCall = {
                    if (micGranted) {
                        AgentForegroundService.startLiveCall(context)
                    } else {
                        askMic()
                    }
                }
            )
        }
    }

    /**
     * The four-tab shell: Home, Tasks, Activity, Settings. Sub-screens (permissions,
     * privacy) open on top of the current tab and return to it with Back.
     */
    @Composable
    private fun AppShell(
        tab: String,
        sub: String?,
        tick: Int,
        onTab: (String) -> Unit,
        onSub: (String) -> Unit,
        prefs: com.anyaagent.app.core.Prefs,
        secure: com.anyaagent.app.core.SecureStore,
        router: ModelRouter,
        onSend: (String) -> Unit,
        onListen: () -> Unit,
        onConfirm: () -> Unit,
        onCancelPending: () -> Unit,
        onLiveCall: () -> Unit,
    ) {
        val animationsOn = animationsEnabled(LocalContext.current)
        val tabs = listOf(
            Triple("home", "Home", Icons.Default.Home),
            Triple("tasks", "Tasks", Icons.Default.List),
            Triple("activity", "Activity", Icons.Default.Notifications),
            Triple("settings", "Settings", Icons.Default.Settings)
        )
        val page: @Composable () -> Unit = {
            // A short cross-fade when the tab or the sub-screen changes.
            androidx.compose.animation.Crossfade(
                targetState = (sub ?: tab),
                animationSpec = if (animationsOn) Motion.short() else androidx.compose.animation.core.tween(0),
                label = "anya-page"
            ) { pageId ->
                when {
                    pageId == "privacy" -> PrivacyScreen(onBack = { onTab(tab) })
                    pageId == "permissions" -> PermissionsScreen(onBack = { onTab(tab) })
                    pageId == "tasks" -> com.anyaagent.app.ui.TasksScreen(tick)
                    pageId == "activity" -> com.anyaagent.app.ui.ActivityScreen(tick)
                    pageId == "settings" -> SettingsScreen(
                        prefs = prefs,
                        secure = secure,
                        router = router,
                        onBack = null,
                        onOpenPrivacy = { onSub("privacy") },
                        onOpenPermissions = { onSub("permissions") }
                    )
                    else -> HomeScreen(
                        onSend = onSend,
                        onListen = onListen,
                        onConfirm = onConfirm,
                        onCancelPending = onCancelPending,
                        onLiveCall = onLiveCall
                    )
                }
            }
        }

        // Phone: bottom NavigationBar. Wide window (tablet / foldable unfolded): a
        // NavigationRail on the side, the same four destinations.
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = androidx.compose.ui.Modifier.fillMaxSize()
        ) {
            if (maxWidth >= 600.dp) {
                androidx.compose.foundation.layout.Row(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize()
                ) {
                    androidx.compose.material3.NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.75f)
                    ) {
                        tabs.forEach { (id, label, icon) ->
                            androidx.compose.material3.NavigationRailItem(
                                selected = tab == id && sub == null,
                                onClick = { onTab(id) },
                                icon = {
                                    androidx.compose.material3.Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (tab == id) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                label = {
                                    androidx.compose.material3.Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (tab == id) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                )
                            )
                        }
                    }
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier
                            .weight(1f)
                            .fillMaxSize()
                    ) { page() }
                }
            } else {
                androidx.compose.material3.Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        androidx.compose.material3.NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 0.dp
                        ) {
                            tabs.forEach { (id, label, icon) ->
                                NavigationBarItem(
                                    selected = tab == id && sub == null,
                                    onClick = { onTab(id) },
                                    icon = {
                                        androidx.compose.material3.Icon(
                                            imageVector = icon,
                                            contentDescription = label,
                                            tint = if (tab == id) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    label = {
                                        androidx.compose.material3.Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (tab == id) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                        indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    )
                                )
                            }
                        }
                    }
                ) { padding ->
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier
                            .padding(padding)
                            .fillMaxSize()
                    ) { page() }
                }
            }
        }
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
