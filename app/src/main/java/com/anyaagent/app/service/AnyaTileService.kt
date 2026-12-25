package com.anyaagent.app.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.anyaagent.app.MainActivity

/** Quick Settings button so Anya can be called from anywhere. */
class AnyaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (AgentForegroundService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "AnyaAgent"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // On Android 14/15 a tile tap can be refused as a background foreground-service
        // start. If that happens, fall back to opening MainActivity with EXTRA_START_LISTENING.
        val intent = Intent(this, AgentForegroundService::class.java)
            .setAction(AgentForegroundService.ACTION_LISTEN)
        val started = runCatching { startForegroundService(intent) }.isSuccess
        if (!started && !AgentForegroundService.running) {
            // Fallback: open the app so the user can tap Listen manually.
            val fallback = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_START_LISTENING, true)
            runCatching { startActivity(fallback) }
        }
        qsTile?.apply {
            state = if (AgentForegroundService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
