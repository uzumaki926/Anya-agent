package com.anyaagent.app.ui

import com.anyaagent.app.ui.theme.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Every permission the app needs, in one place. Runtime permissions are asked right here
 * (with a granted / not granted line); the special ones open the exact Android page.
 */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { tick++ }

    // Call assistant = Android's call screening role. Without it Anya cannot see the
    // incoming number while the phone is ringing (the role replaces READ_CALL_LOG).
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { tick++ }
    val roleManager = ctx.getSystemService(android.app.role.RoleManager::class.java)
    val callAssistantOn = roleManager?.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING) == true
    // The permission dialog result bumps `tick`; reading it here makes the rows recompose.
    val permissionTick = tick
    // Back from a Settings page (accessibility, overlay, role...): refresh the rows too.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun granted(perm: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) ==
            PackageManager.PERMISSION_GRANTED

    fun ask(vararg perms: String) {
        if (perms.isEmpty()) return
        launcher.launch(arrayOf(*perms))
    }

    val sdk = android.os.Build.VERSION.SDK_INT
    // Android 11/12 use READ_EXTERNAL_STORAGE; Android 13+ use READ_MEDIA_IMAGES/VIDEO.
    val photoPerms = if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO
        )
    } else {
        arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    val allRuntimePerms = buildList {
        add(android.Manifest.permission.RECORD_AUDIO)
        if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) add(android.Manifest.permission.POST_NOTIFICATIONS)
        add(android.Manifest.permission.READ_CONTACTS)
        add(android.Manifest.permission.READ_PHONE_STATE)
        add(android.Manifest.permission.ANSWER_PHONE_CALLS)
        add(android.Manifest.permission.CALL_PHONE)
        add(android.Manifest.permission.READ_CALL_LOG)
        add(android.Manifest.permission.READ_SMS)
        addAll(photoPerms)
        if (sdk >= android.os.Build.VERSION_CODES.S) add(android.Manifest.permission.BLUETOOTH_CONNECT)
    }

    fun open(action: String) {
        runCatching {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(LocalSpacing.current.md)
    ) {
        AnyaTopBar(title = "Permissions", onBack = onBack)
        Spacer(Modifier.height(LocalSpacing.current.sm))

        // One dialog for every runtime permission that is still missing (like Rox).
        TextButton(onClick = {
            val missing = allRuntimePerms.filter { !granted(it) }
            if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
        }) {
            Text("Sab permissions ek saath do")
        }

        PermissionRow(
            "Microphone",
            "Voice commands. Anya hears you only while she is listening — the mic is off otherwise.",
            granted(android.Manifest.permission.RECORD_AUDIO)
        ) { ask(android.Manifest.permission.RECORD_AUDIO) }
        if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
            PermissionRow(
                "Notifications",
                "Shows the running task's status, the Stop / Mic off buttons and the \"Did Anya do it right?\" question.",
                granted(android.Manifest.permission.POST_NOTIFICATIONS)
            ) { ask(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
        PermissionRow(
            "Contacts (name to number)",
            "Turns a spoken name (\"Satyam ko call karo\") into a phone number, and a number into a name. Contacts are never sent anywhere.",
            granted(android.Manifest.permission.READ_CONTACTS)
        ) { ask(android.Manifest.permission.READ_CONTACTS) }
        PermissionRow(
            "Phone state + answer calls",
            "Detects an incoming call, announces the caller and lets you answer or decline it from the notification.",
            granted(android.Manifest.permission.READ_PHONE_STATE) &&
                granted(android.Manifest.permission.ANSWER_PHONE_CALLS)
        ) {
            ask(
                android.Manifest.permission.READ_PHONE_STATE,
                android.Manifest.permission.ANSWER_PHONE_CALLS
            )
        }
        PermissionRow(
            "Call phone",
            "Places the call when you say \"Satyam ko call karo\". Without it Anya only opens the dialer with the number filled in.",
            granted(android.Manifest.permission.CALL_PHONE)
        ) { ask(android.Manifest.permission.CALL_PHONE) }
        PermissionRow(
            "Call log (report)",
            "Answers \"report\" — which calls came, were answered or missed. Read locally, never uploaded.",
            granted(android.Manifest.permission.READ_CALL_LOG)
        ) { ask(android.Manifest.permission.READ_CALL_LOG) }
        PermissionRow(
            "SMS (read)",
            "Answers \"kya message aaya?\" — reads the SMS inbox locally. Anya never sends SMS herself.",
            granted(android.Manifest.permission.READ_SMS)
        ) { ask(android.Manifest.permission.READ_SMS) }
        // Anya never sends SMS herself: she opens the SMS/WhatsApp compose screen,
        // so SEND_SMS is deliberately not requested (not declared in the manifest).
        PermissionRow(
            "Photos and videos (share)",
            "Lets Anya attach a photo or video when you ask her to share one.",
            photoPerms.all { granted(it) }
        ) { ask(*photoPerms) }
        if (sdk >= android.os.Build.VERSION_CODES.S) {
            PermissionRow(
                "Bluetooth headset",
                "Uses your Bluetooth headset's mic and speaker when connected; otherwise the phone's own.",
                granted(android.Manifest.permission.BLUETOOTH_CONNECT)
            ) { ask(android.Manifest.permission.BLUETOOTH_CONNECT) }
        }

        Spacer(Modifier.height(LocalSpacing.current.sm))
        Text("Special access", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        TextButton(onClick = { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
            Text("Screen Control (accessibility service)")
        }
        TextButton(onClick = { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }) {
            Text("Notification access")
        }
        TextButton(onClick = {
            if (roleManager != null) {
                runCatching {
                    roleLauncher.launch(roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING))
                }
            }
        }) {
            Text(if (callAssistantOn) "Call assistant: on" else "Call assistant (default call screening app)")
        }
        Text(
            text = "Call assistant on: Anya sees who is calling and can take a command during the call (speaker on, so the mic hears the call).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = {
            val appUri = Uri.parse("package:" + ctx.packageName)
            val targeted = runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, appUri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
            if (!targeted) open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        }) {
            Text("Display over other apps (floating bubble)")
        }
        TextButton(onClick = { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) {
            Text("Battery optimisation")
        }
        // Background keep-alive: the steps and the settings page match this phone's brand.
        val oem = com.anyaagent.app.core.OemBattery.guide(ctx)
        TextButton(onClick = { com.anyaagent.app.core.OemBattery.open(ctx) }) {
            Text("Background settings for ${oem.brand}")
        }
        Spacer(Modifier.height(LocalSpacing.current.xs))
        Text(
            oem.steps.joinToString("\n") { "• $it" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(LocalSpacing.current.sm))
        Text(
            "Android 12–16: keep 'Display over other apps' ON if you use the floating bubble or " +
                "want Anya to open apps while she is in the background. Android restricts starting " +
                "foreground services and activities from the background; voice input also " +
                "needs the microphone allowed while in use.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PermissionRow(label: String, why: String, granted: Boolean, onAsk: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = MaterialTheme.colorScheme.onSurface)
            Text(why, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (granted) "Granted" else "Not granted",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!granted) {
            TextButton(
                onClick = onAsk,
                modifier = Modifier.heightIn(min = Dimens.touchTarget)
            ) { Text("Allow") }
        }
    }
}
