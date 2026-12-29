package com.anyaagent.app.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Background keep-alive guide, matched to the phone the user actually has.
 *
 * Every OEM hides "let this app run in the background" in a different screen, so a generic
 * "check battery settings" is useless: Vivo users need the Vivo page, Redmi users the MIUI
 * autostart page. This picks the right page from Build.MANUFACTURER/BRAND (and OS markers
 * where available) and shows the steps that page expects, with the app-details page and
 * Android's battery-optimisation list as safe fallbacks on every device.
 */
object OemBattery {

    data class Guide(
        val brand: String,
        val steps: List<String>,
        val intents: List<Intent>
    )

    private fun intent(pkg: String, cls: String): Intent =
        Intent().setComponent(ComponentName(pkg, cls))

    private fun batteryIgnore(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun guide(context: Context): Guide {
        val maker = (Build.MANUFACTURER ?: "").lowercase()
        val brand = Build.BRAND?.lowercase() ?: ""
        val os = "${Build.DISPLAY.orEmpty()} ${Build.VERSION.INCREMENTAL.orEmpty()}".lowercase()
        val all = "$maker $brand"

        val isXiaomi = all.contains("xiaomi") || all.contains("redmi") || all.contains("poco")
        val isVivo = all.contains("vivo") || all.contains("iqoo")
        val isOppo = all.contains("oppo") || all.contains("realme") || all.contains("oneplus")
        val isSamsung = all.contains("samsung")
        val isHonor = all.contains("honor")
        val isHuawei = all.contains("huawei") || all.contains("harmony")
        val isTranssion = listOf("tecno", "infinix", "itel", "transsion", "spark", "phantom")
            .any { all.contains(it) }
        val isNothing = all.contains("nothing")
        val isMotorola = all.contains("motorola") || all.contains("moto")
        val isMeizu = all.contains("meizu") || all.contains("flyme")
        val isAsus = all.contains("asus") || all.contains("rog")

        val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return when {
            isXiaomi -> Guide(
                brand = if (os.contains("hyperos") || os.contains("hyper os") || os.contains("os2")) {
                    "Xiaomi / Redmi / POCO (HyperOS)"
                } else {
                    "Xiaomi / Redmi / POCO (MIUI / HyperOS)"
                },
                steps = listOf(
                    "Autostart ON",
                    "Battery saver → No restrictions",
                    "Lock this app in Recents (swipe down on the card)",
                    "In HyperOS also allow 'Start in background'"
                ),
                intents = listOf(
                    intent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    intent("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
                    intent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartDetailManagementActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isVivo && (os.contains("originos") || os.contains("origin os")) -> Guide(
                brand = "vivo / iQOO (OriginOS)",
                steps = listOf(
                    "i Manager → App manager → Autostart ON",
                    "Battery → Background power consumption → High",
                    "Allow background activity; lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                    intent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isVivo -> Guide(
                brand = "vivo / iQOO (Funtouch / OriginOS)",
                steps = listOf(
                    "Background power consumption → High",
                    "Autostart ON",
                    "Battery → Don't restrict this app"
                ),
                intents = listOf(
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    intent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                    intent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isOppo -> Guide(
                brand = "Oppo / Realme / OnePlus (ColorOS / OxygenOS / Realme UI)",
                steps = listOf(
                    "Allow auto launch",
                    "Battery → Allow background activity",
                    "Lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    intent("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                    intent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                    intent("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isSamsung -> Guide(
                brand = "Samsung (One UI)",
                steps = listOf(
                    "Battery → Background usage limits → never sleeping apps",
                    "Battery → Unrestricted",
                    "Turn off 'Put unused apps to sleep' for Anya"
                ),
                intents = listOf(
                    intent("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                    intent("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isHonor -> Guide(
                brand = "Honor (MagicOS)",
                steps = listOf(
                    "App launch → Manage manually → Auto-launch, Secondary launch, Run in background ON",
                    "Battery → Don't optimize this app",
                    "Lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                    intent("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isHuawei -> Guide(
                brand = "Huawei (EMUI / HarmonyOS)",
                steps = listOf(
                    "App launch → Manage manually → Auto-launch, Secondary launch, Run in background ON",
                    "Battery → More battery settings → Allow background activity",
                    "Do not optimise this app"
                ),
                intents = listOf(
                    intent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                    intent("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                    intent("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.bootstart.BootStartActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isTranssion -> Guide(
                brand = "Transsion (Tecno / Infinix / itel)",
                steps = listOf(
                    "Phone Master / Security → Auto-start ON",
                    "Battery → Power saving → No restrictions",
                    "Lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.transsion.phonemaster", "com.transsion.phonemaster.view.autostart.AutostartActivity"),
                    intent("com.transsion.phonemaster", "com.transsion.phonemaster.view.autostart.AutoStartActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isNothing -> Guide(
                brand = "Nothing (Nothing OS)",
                steps = listOf(
                    "Battery → Unrestricted",
                    "App info → Battery → Allow background activity"
                ),
                intents = listOf(appInfo, batteryIgnore())
            )
            isMotorola -> Guide(
                brand = "Motorola (My UX)",
                steps = listOf(
                    "Battery → Unrestricted / Don't optimise this app",
                    "App info → Battery → Allow background activity"
                ),
                intents = listOf(appInfo, batteryIgnore())
            )
            isMeizu -> Guide(
                brand = "Meizu (Flyme)",
                steps = listOf(
                    "Phone管家 / Security → Background management → Allow",
                    "Battery → Power optimization → Don't restrict Anya"
                ),
                intents = listOf(
                    intent("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
                    intent("com.meizu.safe", "com.meizu.safe.power.SmartPowerActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            isAsus -> Guide(
                brand = "ASUS (ZenUI / ROG UI)",
                steps = listOf(
                    "Auto-start manager → Allow",
                    "Battery → Unrestricted",
                    "Lock the app in Recents"
                ),
                intents = listOf(
                    intent("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"),
                    appInfo,
                    batteryIgnore()
                )
            )
            else -> Guide(
                brand = "This phone",
                steps = listOf(
                    "Battery → Unrestricted (or don't optimise this app)",
                    "Allow background activity"
                ),
                intents = listOf(batteryIgnore(), appInfo)
            )
        }
    }

    /** Opens the first page that exists on this phone. Returns false when none did. */
    fun open(context: Context): Boolean {
        for (i in guide(context).intents) {
            val ok = runCatching {
                context.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }
        return false
    }
}
