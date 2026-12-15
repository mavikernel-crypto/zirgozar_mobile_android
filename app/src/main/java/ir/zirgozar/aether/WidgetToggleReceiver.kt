package ir.zirgozar.aether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat

/**
 * Handles the home-screen widget's toggle button.
 *
 * This receiver is declared with android:exported="false" in the manifest, so only
 * PendingIntents created by this app can reach it. The previous exported provider
 * accepted a custom broadcast from any installed app, which could silently stop the VPN.
 */
class WidgetToggleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ZirgozarWidgetProvider.ACTION_WIDGET_TOGGLE) return

        val st = VpnStateStore.status
        if (st == "CONNECTED" || st == "CONNECTING") {
            context.startService(Intent(context, ZirgozarVpnService::class.java).apply {
                action = ZirgozarVpnService.ACTION_STOP
            })
        } else {
            val cfg = AetherConfig.load(context)
            val prepare = if (cfg.proxyOnly) null else VpnService.prepare(context)
            if (prepare != null) {
                // VPN permission not granted yet: the user must confirm in the app.
                context.startActivity(Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } else {
                ContextCompat.startForegroundService(context, Intent(context, ZirgozarVpnService::class.java).apply {
                    action = ZirgozarVpnService.ACTION_START
                })
            }
        }
        ZirgozarWidgetProvider.updateAllWidgets(context)
    }
}
