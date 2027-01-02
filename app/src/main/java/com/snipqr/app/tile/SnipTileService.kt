package com.snipqr.app.tile

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.snipqr.app.R
import com.snipqr.app.capture.CaptureSessionService
import com.snipqr.app.capture.CaptureTriggerActivity

class SnipTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val launchCapture = {
            val triggerIntent = Intent(this, CaptureTriggerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            collapseAndLaunch(triggerIntent)
        }

        if (isLocked) {
            unlockAndRun(launchCapture)
        } else {
            launchCapture()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun collapseAndLaunch(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val options = ActivityOptions.makeBasic().apply {
                @Suppress("DEPRECATION")
                setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }.toBundle()
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_TRIGGER,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                options
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val sessionWarm = CaptureSessionService.isSessionActive.value
        tile.state = if (sessionWarm) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        tile.subtitle = getString(R.string.tile_subtitle)
        tile.updateTile()
    }

    companion object {
        private const val REQUEST_CODE_TRIGGER = 1001
    }
}
