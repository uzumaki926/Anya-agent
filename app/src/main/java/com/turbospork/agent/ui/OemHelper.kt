package com.turbospork.agent.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale

data class OemGuidance(
    val brandLabel: String,
    val steps: List<String>,
    val hasAutostartDeepLink: Boolean
)

/**
 * Compatibility helper for aggressive OEM background task killers across
 * Vivo/iQOO (FuntouchOS/OriginOS), Xiaomi/Redmi/POCO (MIUI/HyperOS),
 * Oppo/Realme/OnePlus (ColorOS/OxygenOS), Tecno/Infinix/itel (HiOS/XOS),
 * Samsung (One UI), and Huawei/Honor.
 *
 * Every deep-link intent is checked via resolveActivity and wrapped in try/catch,
 * falling back cleanly to App Details / Battery settings.
 */
object OemHelper {

    private val manufacturer: String
        get() = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase(Locale.ROOT)

    fun getGuidance(): OemGuidance {
        val m = manufacturer
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemGuidance(
                brandLabel = "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
                steps = listOf(
                    "Enable Autostart for SporkAgent.",
                    "Set Battery Saver to 'No restrictions'.",
                    "In App Permissions -> Other permissions, enable 'Display pop-up windows while running in background'.",
                    "Lock SporkAgent in Recents (long-press card -> padlock icon)."
                ),
                hasAutostartDeepLink = true
            )
            m.contains("vivo") || m.contains("iqoo") -> OemGuidance(
                brandLabel = "Vivo / iQOO (FuntouchOS / OriginOS)",
                steps = listOf(
                    "Open iManager / Background Power Consumption -> set SporkAgent to 'High background power usage' or 'Don't restrict'.",
                    "Enable Autostart / Associated startup for SporkAgent.",
                    "Turn on 'Floating window' / 'Display over other apps'.",
                    "If sideloaded on Android 13+, open App Info -> 3-dots menu -> Allow restricted settings before Accessibility."
                ),
                hasAutostartDeepLink = true
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemGuidance(
                brandLabel = "Oppo / Realme / OnePlus (ColorOS / OxygenOS)",
                steps = listOf(
                    "Enable Auto-launch / Allow background activity in App Info -> Battery usage.",
                    "Disable 'Pause app activity if unused'.",
                    "Turn off Sleep Standby Optimization if Accessibility stops overnight.",
                    "Lock SporkAgent in Recents."
                ),
                hasAutostartDeepLink = true
            )
            m.contains("tecno") || m.contains("infinix") || m.contains("itel") || m.contains("transsion") -> OemGuidance(
                brandLabel = "Tecno / Infinix / itel (HiOS / XOS)",
                steps = listOf(
                    "Open Phone Master -> Toolbox -> Auto-start Management -> enable SporkAgent.",
                    "In Settings -> Battery -> App power management -> set SporkAgent to 'Unrestricted' / disable Power Boost killing.",
                    "Lock SporkAgent in Recents so HiOS/XOS doesn't kill Accessibility.",
                    "On Android 13+, open App Info -> 3-dots menu -> Allow restricted settings before turning on Accessibility."
                ),
                hasAutostartDeepLink = true
            )
            m.contains("samsung") -> OemGuidance(
                brandLabel = "Samsung (One UI)",
                steps = listOf(
                    "App Info -> Battery -> select 'Unrestricted'.",
                    "Device Care -> Battery -> Background usage limits -> add SporkAgent to 'Never auto sleeping apps'.",
                    "On Android 13+, open App Info -> 3-dots -> Allow restricted settings before Accessibility."
                ),
                hasAutostartDeepLink = true
            )
            m.contains("huawei") || m.contains("honor") -> OemGuidance(
                brandLabel = "Huawei / Honor (EMUI / MagicOS)",
                steps = listOf(
                    "Settings -> Apps -> App launch -> disable 'Manage automatically' for SporkAgent.",
                    "Enable Auto-launch, Secondary launch, and Run in background."
                ),
                hasAutostartDeepLink = true
            )
            else -> OemGuidance(
                brandLabel = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} (Android ${Build.VERSION.RELEASE})",
                steps = listOf(
                    "Set Battery usage to 'Unrestricted' so Android doesn't kill the voice listener.",
                    "If sideloaded on Android 13+, open App Info -> 3-dots menu -> 'Allow restricted settings' before enabling Accessibility."
                ),
                hasAutostartDeepLink = false
            )
        }
    }

    /**
     * Tries OEM-specific autostart / background power manager activities in order,
     * falling back cleanly to App Info or Battery Optimization Settings.
     */
    fun openOemBackgroundSettings(context: Context): Boolean {
        val candidates = listOf(
            // Xiaomi / Redmi / POCO (MIUI / HyperOS)
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity"),
            // Vivo / iQOO
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"),
            // Oppo / Realme / OnePlus (ColorOS / OxygenOS)
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            // Tecno / Infinix / itel (Transsion Phone Master)
            ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity"),
            ComponentName("com.transsion.phonemaster", "com.transsion.phonemaster.MainActivity"),
            // Samsung Device Care
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            // Huawei / Honor
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
        )

        val pm = context.packageManager
        for (component in candidates) {
            try {
                val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Exception) {
                // OEM changed or restricted this component; continue to next candidate
            }
        }

        // Safe universal fallback: App Info Settings (also where Android 13+ "Allow restricted settings" lives!)
        return openAppDetailsSettings(context)
    }

    fun openAppDetailsSettings(context: Context): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
