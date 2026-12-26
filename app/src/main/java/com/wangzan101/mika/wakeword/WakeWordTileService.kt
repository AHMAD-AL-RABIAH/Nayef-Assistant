package com.wangzan101.mika.wakeword

import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.MainActivity

/**
 * Quick Settings Tile so the user can toggle Nayef's always-on background voice listener
 * from anywhere with one swipe.
 */
class WakeWordTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val settings = WakeWordSettings.get(this)
        val currentlyEnabled = settings.config.value.enabled
        if (!currentlyEnabled && !WakeWordService.hasMicPermission(this)) {
            val openApp = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            runCatching { startActivityAndCollapse(openApp) }
            return
        }
        val next = settings.update { it.copy(enabled = !currentlyEnabled) }
        if (next.enabled) WakeWordService.start(this) else WakeWordService.stop(this)
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val cfg = WakeWordSettings.get(this).config.value
        tile.label = tr(R.string.wake_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.nayef_launcher_monochrome)
        tile.state = if (cfg.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
