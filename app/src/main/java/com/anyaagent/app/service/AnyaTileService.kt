package com.anyaagent.app.service

import android.app.PendingIntent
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isLocked) {
            unlockAndRun { activate() }
        } else {
            activate()
        }
    }

    private fun activate() {
        // On Android 14/15 a tile tap can be refused as a background foreground-service
        // start. If that happens, open Anya in the foreground (a visible tile tap is a
        // user-initiated activity launch) and start listening from there instead.
        val started = runCatching { AgentForegroundService.listen(this) }.getOrDefault(false)
        if (!started) {
            runCatching {
                val open = Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(com.anyaagent.app.core.ListenTrigger.EXTRA_START_LISTENING, true)
                val intent = com.anyaagent.app.core.ListenTrigger.attach(this, open)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    // API 34+ refuses startActivity from a TileService while the QS panel
                    // is up; startActivityAndCollapse works in that case.
                    startActivityAndCollapse(
                        PendingIntent.getActivity(
                            this, 0,
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                } else {
                    startActivity(intent)
                }
            }
        }
        qsTile?.apply {
            state = if (started) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
