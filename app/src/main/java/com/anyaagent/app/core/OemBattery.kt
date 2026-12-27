package com.anyaagent.app.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Background keep-alive guide, matched to the phone the user actually has.
 *
 * Every OEM hides "let this app run in the background" in a different screen, so a generic
 * "check battery settings" is useless: Vivo users need the Vivo page, Redmi users the MIUI
 * autostart page. This picks the right page from Build.MANUFACTURER and shows the steps
 * that page expects.
 */
object OemBattery {

    data class Guide(
        val brand: String,
        val steps: List<String>,
        val intents: List<Intent>
    )

    private fun intent(pkg: String, cls: String): Intent =
        Intent().setComponent(ComponentName(pkg, cls))

    fun guide(context: Context): Guide {
        val maker = (android.os.Build.MANUFACTURER ?: "").lowercase()
        val brand = android.os.Build.BRAND?.lowercase() ?: ""
        val isXiaomi = maker.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")
        val isVivo = maker.contains("vivo") || brand.contains("iqoo") || brand.contains("vivo")
        val isOppo = maker.contains("oppo") || brand.contains("realme") || brand.contains("oneplus")
        val isSamsung = maker.contains("samsung")
        val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return when {
            isXiaomi -> Guide(
                brand = "Redmi / Xiaomi (MIUI)",
                steps = listOf(
                    "Autostart ON",
                    "Battery saver → No restrictions",
                    "Lock this app in Recents (swipe down on the card)"
                ),
                intents = listOf(
                    intent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    intent("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
                    appInfo
                )
            )
            isVivo -> Guide(
                brand = "Vivo / iQOO (Funtouch)",
                steps = listOf(
                    "Background power consumption → High",
                    "Autostart ON",
                    "Battery → Don't restrict this app"
                ),
                intents = listOf(
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                    intent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    appInfo
                )
            )
            isOppo -> Guide(
                brand = "Oppo / Realme / OnePlus (ColorOS)",
                steps = listOf(
                    "Allow auto launch",
                    "Battery → Allow background activity",
                    "Lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    intent("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                    intent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                    appInfo
                )
            )
            isSamsung -> Guide(
                brand = "Samsung (One UI)",
                steps = listOf(
                    "Battery → Background usage limits → never sleeping apps",
                    "Battery → Unrestricted"
                ),
                intents = listOf(
                    intent("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                    intent("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                    appInfo
                )
            )
            else -> Guide(
                brand = "This phone",
                steps = listOf(
                    "Battery → Unrestricted (or don't optimise this app)",
                    "Allow background activity"
                ),
                intents = listOf(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    appInfo
                )
            )
        }
    }

    /** Opens the first page that exists on this phone. Returns false when none did. */
    fun open(context: Context): Boolean {
        for (i in guide(context).intents) {
            val ok = runCatching {
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }
        return false
    }
}
