package com.kotha.voice

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: turn the floating mic on/off from the notification shade. */
class VoxaTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        L.init(this)
        update()
    }

    override fun onClick() {
        super.onClick()
        if (OverlayService.running) {
            OverlayService.stop(this)
            qsTile?.let { it.state = Tile.STATE_INACTIVE; it.updateTile() }
            return
        }
        // Starting through a (invisible) activity lets Android give the mic permission to the service.
        val intent = Intent(this, StarterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun update() {
        val t = qsTile ?: return
        t.state = if (OverlayService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Voxa"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            t.subtitle = if (OverlayService.running) L.t("মাইক চালু", "Mic on") else L.t("বন্ধ", "Off")
        }
        t.updateTile()
    }
}
