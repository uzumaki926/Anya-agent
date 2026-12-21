package com.turbospork.agent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService
import com.turbospork.agent.service.media.ScreenCaptureManager
import com.turbospork.agent.service.notification.SmartNotificationListener

data class PermissionStatusSnapshot(
    val hasInternet: Boolean = true,
    val hasMic: Boolean = false,
    val hasBluetoothConnect: Boolean = true,
    val hasPostNotifications: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasAccessibility: Boolean = false,
    val hasNotificationListener: Boolean = false,
    val hasMediaProjectionSession: Boolean = false,
    val ignoresBatteryOptimizations: Boolean = false
)

object PermissionUtils {

    fun checkAll(context: Context): PermissionStatusSnapshot {
        val mic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val btConnect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val postNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager

        return PermissionStatusSnapshot(
            hasInternet = true,
            hasMic = mic,
            hasBluetoothConnect = btConnect,
            hasPostNotifications = postNotif,
            hasOverlay = Settings.canDrawOverlays(context),
            hasAccessibility = ScreenControlAccessibilityService.isAccessibilityEnabledInSettings(context),
            hasNotificationListener = SmartNotificationListener.isNotificationAccessEnabled(context),
            hasMediaProjectionSession = ScreenCaptureManager.isProjectionActive.value,
            ignoresBatteryOptimizations = pm.isIgnoringBatteryOptimizations(context.packageName)
        )
    }

    fun openOverlaySettings(context: Context) {
        safeLaunch(
            context,
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        ) { OemHelper.openAppDetailsSettings(context) }
    }

    fun openAccessibilitySettings(context: Context) {
        safeLaunch(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) {
            OemHelper.openAppDetailsSettings(context)
        }
    }

    fun openNotificationListenerSettings(context: Context) {
        safeLaunch(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) {
            OemHelper.openAppDetailsSettings(context)
        }
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        safeLaunch(
            context,
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
        ) {
            safeLaunch(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) {
                OemHelper.openOemBackgroundSettings(context)
            }
        }
    }

    private fun safeLaunch(context: Context, intent: Intent, fallback: () -> Unit) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
            fallback()
        }
    }
}
