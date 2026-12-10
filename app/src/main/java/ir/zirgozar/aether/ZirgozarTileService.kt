package ir.zirgozar.aether

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class ZirgozarTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val st = VpnStateStore.status
        if (st == "CONNECTED" || st == "CONNECTING") {
            val stopIntent = Intent(this, ZirgozarVpnService::class.java).apply {
                action = ZirgozarVpnService.ACTION_STOP
            }
            startService(stopIntent)
        } else {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                val launch = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivityAndCollapse(launch)
            } else {
                val startIntent = Intent(this, ZirgozarVpnService::class.java).apply {
                    action = ZirgozarVpnService.ACTION_START
                }
                ContextCompat.startForegroundService(this, startIntent)
            }
        }
        syncTileUi()
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        when (VpnStateStore.status) {
            "CONNECTED" -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "زیرگذر متصل"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = VpnStateStore.statusMessage
                }
            }
            "CONNECTING" -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "در حال اتصال..."
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "زیرگذر"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "زیرگذر موبایل"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "خاموش"
                }
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestSync(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, ZirgozarTileService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
