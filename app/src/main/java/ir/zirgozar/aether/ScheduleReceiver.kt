package ir.zirgozar.aether

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat

/** Fires at the window boundaries. Not exported: only our own alarms reach it. */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val cfg = AetherConfig.load(context)
        if (!cfg.scheduleEnabled) return
        when (intent.action) {
            ScheduleManager.ACTION_WINDOW_START -> startWindow(context, cfg)
            ScheduleManager.ACTION_WINDOW_STOP -> stopWindow(context)
        }
        // Arm the next boundary before returning, so one failure cannot stop the schedule.
        ScheduleManager.arm(context, cfg)
    }

    private fun startWindow(context: Context, cfg: AetherConfig) {
        if (cfg.capEnforce && cfg.dailyDataCapMb > 0 &&
            UsageStatsManager.getTodayTotalBytes(context) >= cfg.dailyDataCapMb.toLong() * 1024L * 1024L
        ) {
            VpnStateStore.appendLog("[Schedule] شروع زمان‌بندی‌شده لغو شد: سقف مصرف روزانه پر است.")
            return
        }
        if (!cfg.proxyOnly && VpnService.prepare(context) != null) {
            VpnStateStore.appendLog("[Schedule] اجازه VPN داده نشده است؛ یک‌بار از برنامه تأیید کنید.")
            return
        }
        try {
            ContextCompat.startForegroundService(context, Intent(context, ZirgozarVpnService::class.java).apply {
                action = ZirgozarVpnService.ACTION_START
            })
            VpnStateStore.appendLog("[Schedule] شروع بازه زمانی؛ اتصال برقرار می‌شود.")
        } catch (t: Throwable) {
            VpnStateStore.appendLog("[Schedule] شروع خودکار ناموفق بود: ${t.message}")
        }
    }

    private fun stopWindow(context: Context) {
        try {
            context.startService(Intent(context, ZirgozarVpnService::class.java).apply {
                action = ZirgozarVpnService.ACTION_STOP
            })
            VpnStateStore.appendLog("[Schedule] پایان بازه زمانی؛ اتصال قطع می‌شود.")
        } catch (t: Throwable) {
            VpnStateStore.appendLog("[Schedule] توقف خودکار ناموفق بود: ${t.message}")
        }
    }
}
