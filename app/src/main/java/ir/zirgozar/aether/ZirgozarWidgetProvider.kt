package ir.zirgozar.aether

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

class ZirgozarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_TOGGLE) {
            val st = VpnStateStore.status
            if (st == "CONNECTED" || st == "CONNECTING") {
                context.startService(Intent(context, ZirgozarVpnService::class.java).apply {
                    action = ZirgozarVpnService.ACTION_STOP
                })
            } else {
                val cfg = AetherConfig.load(context)
                val prepare = if (cfg.proxyOnly) null else VpnService.prepare(context)
                if (prepare != null) {
                    context.startActivity(Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } else {
                    ContextCompat.startForegroundService(context, Intent(context, ZirgozarVpnService::class.java).apply {
                        action = ZirgozarVpnService.ACTION_START
                    })
                }
            }
            updateAllWidgets(context)
        }
    }

    companion object {
        const val ACTION_WIDGET_TOGGLE = "ir.zirgozar.aether.WIDGET_TOGGLE"

        fun updateAllWidgets(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, ZirgozarWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildRemoteViews(context)
                for (id in ids) {
                    mgr.updateAppWidget(id, views)
                }
            } catch (_: Throwable) {
            }
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_zirgozar)
            val isConnected = VpnStateStore.status == "CONNECTED"
            val isConnecting = VpnStateStore.status == "CONNECTING"

            views.setTextViewText(R.id.widget_title, "زیرگذر موبایل • maviamin")
            val subText = if (isConnected && VpnStateStore.exitIpInfo.isNotBlank()) {
                VpnStateStore.exitIpInfo
            } else {
                VpnStateStore.statusMessage
            }
            views.setTextViewText(R.id.widget_status, subText)
            views.setTextViewText(
                R.id.widget_speed,
                "↓ ${fmtBytes(VpnStateStore.rxSpeedBps)}/s  ↑ ${fmtBytes(VpnStateStore.txSpeedBps)}/s"
            )
            views.setTextViewText(
                R.id.widget_toggle_btn,
                when {
                    isConnected -> "قطع"
                    isConnecting -> "توقف"
                    else -> "اتصال"
                }
            )
            views.setInt(
                R.id.widget_toggle_btn,
                "setBackgroundResource",
                if (isConnected) R.drawable.widget_btn_on else R.drawable.widget_btn_off
            )

            val toggleIntent = Intent(context, ZirgozarWidgetProvider::class.java).apply {
                action = ACTION_WIDGET_TOGGLE
            }
            val togglePi = PendingIntent.getBroadcast(
                context, 201, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePi)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openPi = PendingIntent.getActivity(
                context, 202, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPi)
            return views
        }

        private fun fmtBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB")
            var i = 0
            var v = bytes.toDouble()
            while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
            return if (i == 0) "${v.toInt()} B" else String.format("%.1f %s", v, units[i])
        }
    }
}
