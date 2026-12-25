package com.anyaagent.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.net.Uri
import android.content.Intent
import android.os.Build

/**
 * Everything about permissions lives here, so the main Settings screen stays short.
 * Each row opens the exact Android page that toggles that permission.
 * Rows are API-gated: e.g. BLUETOOTH_CONNECT only appears on API 31+,
 * READ_MEDIA_IMAGES/VIDEO on API 33+, POST_NOTIFICATIONS on API 33+.
 */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val sdk = Build.VERSION.SDK_INT
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                androidx.compose.material3.Icon(
                    Icons.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = AnyaInk
                )
            }
            Text(
                text = "Permissions",
                style = MaterialTheme.typography.headlineSmall,
                color = AnyaInk
            )
        }

        Spacer(Modifier.height(8.dp))

        TextButton(onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent("android.settings.ACCESSIBILITY_SETTINGS")
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }) { Text("Screen Control (accessibility service)") }

        TextButton(onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }) { Text("Notification access") }

        TextButton(onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.parse("package:" + ctx.packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }) { Text("App permissions (mic, contacts, SMS, call)") }

        // Media permission row — API-gated.
        val photoPerms = if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ uses READ_MEDIA_IMAGES / READ_MEDIA_VIDEO.
            listOf(
                android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            // Android 11/12 use READ_EXTERNAL_STORAGE.
            listOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        TextButton(onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.parse("package:" + ctx.packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }) { Text("Media access (${photoPerms.joinToString(", ")}")) }

        // Notifications — API 33+
        if (sdk >= android.os.Build.VERSION_CODES.TIRAMISU) {
            TextButton(onClick = {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }) { Text("Notifications (POST_NOTIFICATIONS)") }
        }

        // Bluetooth — API 31+
        if (sdk >= android.os.Build.VERSION_CODES.S) {
            TextButton(onClick = {
                val appUri = Uri.parse("package:" + ctx.packageName)
                val targeted = runCatching {
                    ctx.startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, appUri)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.isSuccess
                if (!targeted) {
                    runCatching {
                        ctx.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }) { Text("Bluetooth headset (BLUETOOTH_CONNECT)") }
        }

        // MIUI autostart, then Vivo's, then the plain app-info page.
        TextButton(onClick = {
            val intents = listOf(
                android.content.Intent().setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                ),
                android.content.Intent().setClassName(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                ),
                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.parse("package:" + ctx.packageName))
            )
            for (i in intents) {
                val ok = runCatching {
                    ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (ok) break
            }
        }) { Text("Autostart / background settings") }

        TextButton(onClick = {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }) { Text("Battery optimisation") }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "MIUI: Autostart ON, Battery saver = No restrictions. Vivo: Background power consumption = High, Autostart ON. Without both, Android turns the accessibility service off.",
            style = MaterialTheme.typography.labelSmall,
            color = AnyaMuted
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}
