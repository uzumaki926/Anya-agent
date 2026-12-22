package com.turbospork.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.turbospork.agent.service.agent.AgentForegroundService
import com.turbospork.agent.ui.ApiKeySettingsScreen
import com.turbospork.agent.ui.HomeScreen
import com.turbospork.agent.ui.OnboardingScreen
import com.turbospork.agent.ui.PermissionUtils
import com.turbospork.agent.ui.PrivacySettingsScreen
import com.turbospork.agent.ui.theme.SporkAgentTheme
import com.turbospork.agent.ui.theme.SporkBg
import com.turbospork.agent.ui.theme.SporkSurface

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as SporkAgentApp
        val startTab = if (app.keystoreManager.isOnboardingDone()) 0 else 1

        setContent {
            SporkAgentTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current

                var selectedTab by remember { mutableIntStateOf(startTab) }
                var permissions by remember { mutableStateOf(PermissionUtils.checkAll(context)) }
                var configRevision by remember { mutableIntStateOf(0) }

                val uiState by app.agentController.uiState.collectAsStateWithLifecycle()

                val refreshPermissions = {
                    permissions = PermissionUtils.checkAll(context)
                    app.agentController.refreshBtDiagnostics()
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            refreshPermissions()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val micLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { refreshPermissions() }

                val btConnectLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { refreshPermissions() }

                val notifLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { refreshPermissions() }

                val projectionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                        AgentForegroundService.attachMediaProjection(
                            context = context,
                            resultCode = result.resultCode,
                            data = result.data!!
                        )
                    } else {
                        app.screenCaptureManager.onConsentDeniedOrCancelled(userInitiated = true)
                    }
                    refreshPermissions()
                }

                val requestMediaProjection = {
                    if (app.screenCaptureManager.tryBeginConsentRequest()) {
                        // Start the ForegroundService BEFORE createScreenCaptureIntent() for Vivo/OriginOS stability
                        AgentForegroundService.prepareForMediaProjection(context)
                        try {
                            app.screenCaptureManager.resetDenialFlagForManualRetry(keepInFlight = true)
                            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projectionLauncher.launch(mgr.createScreenCaptureIntent())
                        } catch (_: Exception) {
                            app.screenCaptureManager.onConsentDeniedOrCancelled(userInitiated = false)
                        }
                    }
                }

                val requestBluetoothConnect = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        btConnectLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        refreshPermissions()
                    }
                }

                val requestPostNotifications = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        refreshPermissions()
                    }
                }

                val tabs = remember {
                    listOf(
                        NavTab("Home", Icons.Rounded.Home),
                        NavTab("Setup", Icons.Rounded.CheckCircle),
                        NavTab("Privacy", Icons.Rounded.Lock),
                        NavTab("API & BT", Icons.Rounded.Settings)
                    )
                }

                val configuredCount = remember(configRevision) {
                    app.keystoreManager.getConfiguredProvidersInPriorityOrder().size
                }
                val strictPrivacy = remember(configRevision) { app.keystoreManager.isStrictPrivacyMode() }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = SporkBg,
                    bottomBar = {
                        NavigationBar(containerColor = SporkSurface) {
                            tabs.forEachIndexed { index, tab ->
                                NavigationBarItem(
                                    selected = selectedTab == index,
                                    onClick = {
                                        selectedTab = index
                                        refreshPermissions()
                                    },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            0 -> HomeScreen(
                                uiState = uiState,
                                permissions = permissions,
                                configuredProviderCount = configuredCount,
                                strictPrivacyOn = strictPrivacy,
                                onStartService = {
                                    AgentForegroundService.start(context)
                                    refreshPermissions()
                                },
                                onStopService = { AgentForegroundService.stop(context) },
                                onTogglePause = { app.agentController.togglePause() },
                                onPushToTalk = { app.agentController.triggerPushToTalk() },
                                onEmergencyStop = { app.agentController.emergencyStop() },
                                onToggleDryRun = { app.agentController.toggleDryRunPreview() },
                                onSubmitCommand = { cmd -> app.agentController.handleUserCommand(cmd) },
                                onResolveConfirmation = { ok -> app.agentController.resolveConfirmation(ok) },
                                onRequestVisualProjection = requestMediaProjection,
                                onClearLogs = { app.agentController.clearLogs() },
                                onOpenPermissions = { selectedTab = 1 },
                                onOpenApiSettings = { selectedTab = 3 }
                            )
                            1 -> OnboardingScreen(
                                permissions = permissions,
                                onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onRequestBluetoothConnect = requestBluetoothConnect,
                                onRequestPostNotifications = requestPostNotifications,
                                onRequestMediaProjection = requestMediaProjection,
                                onRefresh = refreshPermissions,
                                onContinueHome = {
                                    app.keystoreManager.setOnboardingDone(true)
                                    selectedTab = 0
                                }
                            )
                            2 -> PrivacySettingsScreen(
                                keystoreManager = app.keystoreManager,
                                onSettingsChanged = {
                                    configRevision++
                                    app.agentController.refreshPreferencesSnapshot()
                                }
                            )
                            3 -> ApiKeySettingsScreen(
                                keystoreManager = app.keystoreManager,
                                modelRouter = app.modelRouter,
                                providerHealthList = uiState.providerHealthList,
                                btDiagnostics = uiState.btDiagnostics,
                                onTestBluetoothAudio = { app.agentController.runBluetoothTest() },
                                onRefreshBluetoothDiagnostics = { app.agentController.refreshBtDiagnostics() },
                                onConfigChanged = {
                                    configRevision++
                                    app.agentController.refreshPreferencesSnapshot()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
