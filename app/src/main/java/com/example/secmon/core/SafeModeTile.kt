package com.example.secmon.core

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile for Safe Mode. One tap turns the lockdown on from anywhere;
 * turning it off opens SecMon, where exit is hold-to-confirm.
 */
class SafeModeTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        runCatching { com.example.secmon.AppGraph.init(applicationContext) }
        refresh()
    }

    override fun onClick() {
        super.onClick()
        runCatching { com.example.secmon.AppGraph.init(applicationContext) }
        if (SafeMode.state.value.active) {
            val intent = Intent(this, Class.forName("com.example.secmon.ui.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } else {
            SafeMode.enable(applicationContext)
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = SafeMode.state.value.active
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Safe Mode"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (on) "Lockdown on" else "Tap to lock down"
        }
        tile.updateTile()
    }
}
