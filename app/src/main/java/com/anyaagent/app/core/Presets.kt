package com.anyaagent.app.core

/**
 * Quick commands shown as chips on Home. Each one is an ordinary command the local
 * router already understands — the chip just saves the typing.
 */
object Presets {

    data class Preset(val label: String, val command: String)

    val all: List<Preset> = listOf(
        Preset("Torch", "torch on karo"),
        Preset("Alarm 7 baje", "7 baje ka alarm lagao"),
        Preset("Timer 5 min", "5 minute ka timer lagao"),
        Preset("Volume up", "volume badhao"),
        Preset("Battery", "battery kitni hai"),
        Preset("Screenshot", "screenshot lo"),
        Preset("WhatsApp", "whatsapp kholo"),
        Preset("Report", "report do")
    )
}
