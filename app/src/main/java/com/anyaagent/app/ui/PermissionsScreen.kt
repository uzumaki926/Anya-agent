package com.anyaagent.app.ui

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
fun PermissionsScreen(onBack: () -> Unit, onAskPhone: () -> Unit = {}) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { tick++ }
    // Read tick during composition so the rows refresh when the permission dialog closes.
    tick.hashCode()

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
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = AnyaInk)
            }
            Text("Permissions", style = MaterialTheme.typography.headlineSmall, color = AnyaInk)
        }
        Spacer(Modifier.height(8.dp))

        PermissionRow("Microphone", granted(android.Manifest.permission.RECORD_AUDIO)) {
            ask(android.Manifest.permission.RECORD_AUDIO)
        }
        if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
            PermissionRow("Notifications", granted(android.Manifest.permission.POST_NOTIFICATIONS)) {
                ask(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        PermissionRow("Contacts (name to number)", granted(android.Manifest.permission.READ_CONTACTS)) {
            ask(android.Manifest.permission.READ_CONTACTS)
        }
        PermissionRow("Phone state + answer calls", granted(android.Manifest.permission.READ_PHONE_STATE) &&
            granted(android.Manifest.permission.ANSWER_PHONE_CALLS)) {
            ask(
                android.Manifest.permission.READ_PHONE_STATE,
                android.Manifest.permission.ANSWER_PHONE_CALLS
            )
        }
        PermissionRow("Call phone", granted(android.Manifest.permission.CALL_PHONE)) {
            ask(android.Manifest.permission.CALL_PHONE)
        }
        PermissionRow("Call log (report)", granted(android.Manifest.permission.READ_CALL_LOG)) {
            ask(android.Manifest.permission.READ_CALL_LOG)
        }
        PermissionRow("SMS (read)", granted(android.Manifest.permission.READ_SMS)) {
            ask(android.Manifest.permission.READ_SMS)
        }
        // Anya never sends SMS herself: she opens the SMS/WhatsApp compose screen,
        // so SEND_SMS is deliberately not requested (not declared in the manifest).
        PermissionRow(
            "Photos and videos (share)",
            photoPerms.all { granted(it) }
        ) {
            ask(*photoPerms)
        }
        if (sdk >= android.os.Build.VERSION_CODES.S) {
            PermissionRow("Bluetooth headset", granted(android.Manifest.permission.BLUETOOTH_CONNECT)) {
                ask(android.Manifest.permission.BLUETOOTH_CONNECT)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("Special access", style = MaterialTheme.typography.titleSmall, color = AnyaInk)
        TextButton(onClick = { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
            Text("Screen Control (accessibility service)")
        }
        TextButton(onClick = onAskPhone) { Text("SMS, call log and contacts (Ask Anya to read or send)") }

        TextButton(onClick = { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }) {
            Text("Notification access")
        }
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
        TextButton(onClick = {
            val intents = listOf(
                Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                Intent().setClassName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:" + ctx.packageName))
            )
            for (i in intents) {
                if (runCatching {
                        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.isSuccess) break
            }
        }) { Text("Autostart / background settings (MIUI / Vivo)") }

        Spacer(Modifier.height(12.dp))
        Text(
            "MIUI: Autostart ON, Battery saver = No restrictions. Vivo: Background power consumption = High, Autostart ON.",
            style = MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Android 12–16: keep 'Display over other apps' ON if you use the floating bubble or " +
                "want Anya to open apps while she is in the background. Android restricts starting " +
                "foreground services and activities from the background; wake-word listening also " +
                "needs the microphone allowed while in use.",
            style = MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onAsk: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = AnyaInk)
            Text(
                if (granted) "Granted" else "Not granted",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) AnyaAccent else AnyaMuted
            )
        }
        if (!granted) {
            TextButton(onClick = onAsk) { Text("Allow") }
        }
    }
}
