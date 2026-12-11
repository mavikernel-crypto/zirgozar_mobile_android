package ir.zirgozar.aether

import android.app.PendingIntent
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
            startService(Intent(this, ZirgozarVpnService::class.java).apply {
                action = ZirgozarVpnService.ACTION_STOP
            })
        } else {
            val cfg = AetherConfig.load(this)
            val prepareIntent = if (cfg.proxyOnly) null else VpnService.prepare(this)
            if (prepareIntent != null) {
                val launch = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    val pi = PendingIntent.getActivity(
                        this, 301, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(launch)
                }
            } else {
                ContextCompat.startForegroundService(this, Intent(this, ZirgozarVpnService::class.java).apply {
                    action = ZirgozarVpnService.ACTION_START
                })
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
                    tile.subtitle = VpnStateStore.exitIpInfo.ifBlank { VpnStateStore.statusMessage }
                }
            }
            "CONNECTING" -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "در حال اتصال..."
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "maviamin"
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "زیرگذر موبایل"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "خاموش"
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
