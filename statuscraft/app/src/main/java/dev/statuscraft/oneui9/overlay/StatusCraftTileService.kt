package dev.statuscraft.oneui9.overlay

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.statuscraft.oneui9.MainActivity
import dev.statuscraft.oneui9.model.ConfigStore

class StatusCraftTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileClick() }
        } else {
            handleTileClick()
        }
    }

    private fun handleTileClick() {
        if (StatusBarOverlayService.isRunning) {
            ConfigStore.setOverlayDesired(this, false)
            stopService(Intent(this, StatusBarOverlayService::class.java))
            syncTileState(overrideRunning = false)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchMainActivityAndCollapse(launchIntent)
            return
        }
        ConfigStore.setOverlayDesired(this, true)
        try {
            startForegroundService(Intent(this, StatusBarOverlayService::class.java))
            syncTileState(overrideRunning = true)
        } catch (_: Throwable) {
            ConfigStore.setOverlayDesired(this, false)
            syncTileState()
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchMainActivityAndCollapse(launchIntent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    204,
                    launchIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: Throwable) {
        }
    }

    private fun syncTileState(overrideRunning: Boolean? = null) {
        val tile = qsTile ?: return
        val active = overrideRunning ?: StatusBarOverlayService.isRunning
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "StatusCraft"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "Active" else "Paused"
        }
        tile.updateTile()
    }
}
