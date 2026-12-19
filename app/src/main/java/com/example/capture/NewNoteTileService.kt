package com.example.capture

import android.annotation.SuppressLint
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: one tap from the notification shade to a new note. */
class NewNoteTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val open = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(QuickCapture.pendingIntent(this, QuickCapture.ACTION_NEW_NOTE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(QuickCapture.intent(this, QuickCapture.ACTION_NEW_NOTE))
            }
        }
        if (isLocked) unlockAndRun { open() } else open()
    }
}
