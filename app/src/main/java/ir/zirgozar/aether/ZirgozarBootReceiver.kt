package ir.zirgozar.aether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat

class ZirgozarBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val cfg = AetherConfig.load(context)
        ScheduleManager.arm(context, cfg)
        if (!cfg.startOnBoot) return
        if (cfg.proxyOnly || VpnService.prepare(context) == null) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ZirgozarVpnService::class.java).apply {
                        action = ZirgozarVpnService.ACTION_START
                    }
                )
            } catch (_: Throwable) {
            }
        }
    }
}
