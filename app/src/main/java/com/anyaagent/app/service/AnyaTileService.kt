package com.anyaagent.app.service

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings button so Anya can be called from anywhere. */
class AnyaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "AnyaAgent"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, AgentForegroundService::class.java)
            .setAction(AgentForegroundService.ACTION_LISTEN)
        runCatching { startForegroundService(intent) }
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }
}

