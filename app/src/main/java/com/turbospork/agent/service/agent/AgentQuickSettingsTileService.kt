package com.turbospork.agent.service.agent

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.turbospork.agent.MainActivity

/**
 * Quick Settings Tile letting the user start or stop SporkAgent straight from the notification shade.
 */
class AgentQuickSettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (AgentForegroundService.isRunning.value) {
            AgentForegroundService.stop(this)
            refreshTile(running = false)
        } else {
            try {
                AgentForegroundService.start(this)
                refreshTile(running = true)
            } catch (_: Exception) {
                // On Android 14+ if FGS start from background is restricted, open MainActivity cleanly
                val openIntent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        0,
                        openIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(openIntent)
                }
            }
        }
    }

    private fun refreshTile(running: Boolean = AgentForegroundService.isRunning.value) {
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (running) "SporkAgent ON" else "SporkAgent"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (running) "Listening" else "Tap to start"
        }
        tile.updateTile()
    }
}
