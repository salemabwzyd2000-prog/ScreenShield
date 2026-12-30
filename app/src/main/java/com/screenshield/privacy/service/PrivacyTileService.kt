package com.screenshield.privacy.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.screenshield.privacy.data.PrivacyPreferences
import com.screenshield.privacy.ui.MainActivity

/**
 * Quick Settings Panel tile — mirrors the Galaxy S26 Ultra Quick Panel toggle.
 */
class PrivacyTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this, 0, intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_TOGGLE_MANUAL)
        syncTile(toggleOptimistic = true)
    }

    private fun syncTile(toggleOptimistic: Boolean = false) {
        val tile = qsTile ?: return
        val prefs = PrivacyPreferences(this)
        if (!Settings.canDrawOverlays(this)) {
            tile.state = Tile.STATE_UNAVAILABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(com.screenshield.privacy.R.string.tile_needs_permission)
            }
            tile.updateTile()
            return
        }

        val status = PrivacyOverlayService.statusFlow.value
        val active = if (toggleOptimistic) !status.isManualActive else (status.isRunning && status.isManualActive)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(prefs.mode.labelRes)
        }
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context,
                    ComponentName(context, PrivacyTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
