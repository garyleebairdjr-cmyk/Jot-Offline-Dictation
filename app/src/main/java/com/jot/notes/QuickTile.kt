package com.jot.notes

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick-settings tile: pull down the shade and tap to start or stop. The fastest discreet control. */
class QuickTile : TileService() {
    private val listener = { update() }

    override fun onStartListening() {
        Live.addListener(listener)
        update()
    }

    override fun onStopListening() {
        Live.removeListener(listener)
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (DictationService.isActive) {
            DictationService.stop(this)
            return
        }
        // Starting has to go through a (invisible) screen to be allowed the microphone.
        val i = Intent(this, ToggleActivity::class.java)
            .setAction(DictationService.ACTION_START)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }

    private fun update() {
        val t = qsTile ?: return
        t.state = when (Live.state) {
            Live.State.LISTENING, Live.State.LOADING -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.updateTile()
    }
}
