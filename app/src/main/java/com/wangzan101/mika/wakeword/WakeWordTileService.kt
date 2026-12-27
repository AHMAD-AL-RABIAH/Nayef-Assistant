package com.wangzan101.mika.wakeword

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr

/**
 * Quick Settings Tile that pops the glowing Gemini-style Nayef voice sheet instantly from any screen.
 */
class WakeWordTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, NayefVoiceOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this, 472, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            runCatching { startActivityAndCollapse(pending) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { startActivityAndCollapse(intent) }
        }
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
