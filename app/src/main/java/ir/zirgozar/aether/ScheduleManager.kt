package ir.zirgozar.aether

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * Daily time-window scheduling: connect at scheduleStartMin, disconnect at scheduleStopMin.
 *
 * Uses inexact alarms (no SCHEDULE_EXACT_ALARM permission). Android Doze can delay an
 * alarm by minutes; the UI should say so. Re-armed on every config save, on boot,
 * and after each alarm fires.
 */
object ScheduleManager {
    const val ACTION_WINDOW_START = "ir.zirgozar.aether.SCHEDULE_START"
    const val ACTION_WINDOW_STOP = "ir.zirgozar.aether.SCHEDULE_STOP"
    private const val REQ_START = 9101
    private const val REQ_STOP = 9102

    fun arm(context: Context, cfg: AetherConfig) {
        cancel(context)
        if (!cfg.scheduleEnabled) return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        // A window with start == stop is empty: arm nothing rather than a zero-length window.
        if (cfg.scheduleStartMin == cfg.scheduleStopMin) return
        schedule(context, am, REQ_START, ACTION_WINDOW_START, nextTriggerMillis(cfg.scheduleStartMin))
        schedule(context, am, REQ_STOP, ACTION_WINDOW_STOP, nextTriggerMillis(cfg.scheduleStopMin))
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        for ((req, action) in listOf(REQ_START to ACTION_WINDOW_START, REQ_STOP to ACTION_WINDOW_STOP)) {
            val pi = pendingFor(context, req, action, PendingIntent.FLAG_NO_CREATE)
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }
    }

    private fun schedule(context: Context, am: AlarmManager, req: Int, action: String, atMillis: Long) {
        val pi = pendingFor(context, req, action, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
    }

    private fun pendingFor(context: Context, req: Int, action: String, extraFlags: Int): PendingIntent? {
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, req, intent, extraFlags or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Next occurrence of the given minute of day, strictly in the future. */
    fun nextTriggerMillis(minuteOfDay: Int, now: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
            set(Calendar.MINUTE, minuteOfDay % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** True when minuteOfDay is inside [startMin, stopMin), including windows that cross midnight. */
    fun inWindow(minuteOfDay: Int, startMin: Int, stopMin: Int): Boolean =
        if (startMin <= stopMin) minuteOfDay in startMin until stopMin
        else minuteOfDay >= startMin || minuteOfDay < stopMin

    fun currentMinuteOfDay(now: Long = System.currentTimeMillis()): Int {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }
}
