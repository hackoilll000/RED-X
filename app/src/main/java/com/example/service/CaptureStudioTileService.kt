package com.example.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.CaptureStudioApp
import com.example.MainActivity
import com.example.core.model.RecordingState
import com.example.core.model.StudioFormatters
import com.example.core.reliability.RecordingController

/**
 * Android Quick Settings tile (API 24+) showing live recording state.
 * Stops active recording immediately via RecordingController, or opens Screen Setup when idle.
 */
class CaptureStudioTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CaptureStudioApp ?: return
        if (RecordingController.isActiveState(app.telemetry.value.state)) {
            RecordingController.dispatchStop(this)
        } else {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(FloatingControlService.EXTRA_OPEN_SCREEN_SETUP, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this,
                    401,
                    intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pi)
            } else {
                startActivityAndCollapseLegacy(intent)
            }
        }
        refreshTile()
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun startActivityAndCollapseLegacy(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val t = (application as? CaptureStudioApp)?.telemetry?.value ?: return
        when (t.state) {
            RecordingState.RECORDING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "REC ${StudioFormatters.formatDuration(t.elapsedMs)}"
            }
            RecordingState.PAUSED -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "PAUSED"
            }
            RecordingState.FINALIZING -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.label = "Saving..."
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Red T-Rex Recorder"
            }
        }
        tile.updateTile()
    }
}
