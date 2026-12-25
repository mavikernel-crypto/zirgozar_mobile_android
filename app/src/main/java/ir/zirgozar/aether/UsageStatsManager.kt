package ir.zirgozar.aether

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object UsageStatsManager {
    private const val PREFS = "zirgozar_usage_stats_v10"
    private val dateFmt = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    private val shortFmt = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("MM/dd", Locale.US) }

    private fun todayKey(): String = (dateFmt.get() ?: SimpleDateFormat("yyyy-MM-dd", Locale.US)).format(Date())

    @Synchronized
    fun recordDelta(context: Context, rxDelta: Long, txDelta: Long) {
        if (rxDelta <= 0L && txDelta <= 0L) return
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("daily_json", "{}") ?: "{}"
        val root = try { JSONObject(raw) } catch (_: Throwable) { JSONObject() }
        val key = todayKey()
        val entry = root.optJSONObject(key) ?: JSONObject()
        entry.put("rx", entry.optLong("rx", 0L) + rxDelta.coerceAtLeast(0L))
        entry.put("tx", entry.optLong("tx", 0L) + txDelta.coerceAtLeast(0L))
        root.put(key, entry)

        // Prune entries older than 35 days
        val cutoffCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -35) }
        val cutoffKey = (dateFmt.get() ?: SimpleDateFormat("yyyy-MM-dd", Locale.US)).format(cutoffCal.time)
        val keys = root.keys().asSequence().toList()
        for (k in keys) {
            if (k < cutoffKey) root.remove(k)
        }
        sp.edit().putString("daily_json", root.toString()).apply()
    }

    @Synchronized
    fun getAnalyticsJson(context: Context): String {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("daily_json", "{}") ?: "{}"
        val root = try { JSONObject(raw) } catch (_: Throwable) { JSONObject() }

        val today = todayKey()
        val todayObj = root.optJSONObject(today) ?: JSONObject()
        val todayRx = todayObj.optLong("rx", 0L)
        val todayTx = todayObj.optLong("tx", 0L)

        var monthRx = 0L
        var monthTx = 0L
        val cal30 = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -30) }
        val key30 = (dateFmt.get() ?: SimpleDateFormat("yyyy-MM-dd", Locale.US)).format(cal30.time)
        val allKeys = root.keys().asSequence().toList()
        for (k in allKeys) {
            if (k >= key30) {
                val o = root.optJSONObject(k) ?: continue
                monthRx += o.optLong("rx", 0L)
                monthTx += o.optLong("tx", 0L)
            }
        }

        val last7 = JSONArray()
        for (offset in 6 downTo 0) {
            val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val k = (dateFmt.get() ?: SimpleDateFormat("yyyy-MM-dd", Locale.US)).format(c.time)
            val o = root.optJSONObject(k) ?: JSONObject()
            val rx = o.optLong("rx", 0L)
            val tx = o.optLong("tx", 0L)
            last7.put(JSONObject().apply {
                put("date", k)
                put("label", (shortFmt.get() ?: SimpleDateFormat("MM/dd", Locale.US)).format(c.time))
                put("rx", rx)
                put("tx", tx)
                put("total", rx + tx)
            })
        }

        return JSONObject().apply {
            put("todayTotal", todayRx + todayTx)
            put("todayRx", todayRx)
            put("todayTx", todayTx)
            put("monthTotal", monthRx + monthTx)
            put("monthRx", monthRx)
            put("monthTx", monthTx)
            put("last7Days", last7)
        }.toString()
    }

    @Synchronized
    fun getTodayTotalBytes(context: Context): Long {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("daily_json", "{}") ?: "{}"
        val root = try { JSONObject(raw) } catch (_: Throwable) { JSONObject() }
        val entry = root.optJSONObject(todayKey()) ?: return 0L
        return entry.optLong("rx", 0L) + entry.optLong("tx", 0L)
    }

    @Synchronized
    fun shouldFireDailyCapAlert(context: Context, capMb: Int): Boolean {
        if (capMb <= 0) return false
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = todayKey()
        if (sp.getString("last_cap_alert_day", "") == today) return false
        val totalBytes = getTodayTotalBytes(context)
        val capBytes = capMb.toLong() * 1024L * 1024L
        if (totalBytes >= capBytes) {
            sp.edit().putString("last_cap_alert_day", today).apply()
            return true
        }
        return false
    }

    @Synchronized
    fun clearStats(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun fetchExitIpInfo(socksPort: Int): String {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        // Primary HTTPS provider: ipwho.is
        try {
            val conn = (URL("https://ipwho.is/").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Soomali/15.0")
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" }
                conn.disconnect()
                val j = JSONObject(body)
                if (j.optBoolean("success", false)) {
                    val ip = j.optString("ip", "")
                    val cc = j.optString("country_code", "").uppercase(Locale.US)
                    val country = j.optString("country", "")
                    val flag = countryCodeToFlag(cc)
                    if (ip.isNotBlank()) return "$flag $country • $ip"
                }
            } else {
                conn.disconnect()
            }
        } catch (_: Throwable) {
        }
        // Fallback HTTPS provider: api.ip.sb
        return try {
            val conn = (URL("https://api.ip.sb/geoip").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Soomali/15.0")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return ""
            }
            val body = conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" }
            conn.disconnect()
            val j = JSONObject(body)
            val ip = j.optString("ip", "")
            val cc = j.optString("country_code", "").uppercase(Locale.US)
            val country = j.optString("country", "")
            val flag = countryCodeToFlag(cc)
            if (ip.isNotBlank()) "$flag $country • $ip" else ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun countryCodeToFlag(cc: String): String {
        if (cc.length != 2) return "🌐"
        val c1 = Character.codePointAt(cc, 0) - 0x41 + 0x1F1E6
        val c2 = Character.codePointAt(cc, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(c1)) + String(Character.toChars(c2))
    }
}
