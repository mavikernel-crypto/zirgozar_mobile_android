package ir.zirgozar.aether

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONObject

object NetworkProfileManager {
    private const val PREFS = "zirgozar_net_profiles_v10"

    fun getCurrentNetworkType(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "wifi"
            val net = cm.activeNetwork ?: return "wifi"
            val caps = cm.getNetworkCapabilities(net) ?: return "wifi"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
                else -> "wifi"
            }
        } catch (_: Throwable) {
            "wifi"
        }
    }

    fun isAutoSwitchEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("auto_switch", false)

    fun setAutoSwitchEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("auto_switch", enabled).apply()
    }

    fun saveProfileForNetwork(context: Context, netType: String, cfg: AetherConfig) {
        val key = if (netType == "mobile") "profile_mobile" else "profile_wifi"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, cfg.toJson())
            .apply()
    }

    fun applyProfileForCurrentNetwork(context: Context): String? {
        if (!isAutoSwitchEnabled(context)) return null
        val netType = getCurrentNetworkType(context)
        val key = if (netType == "mobile") "profile_mobile" else "profile_wifi"
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
        return try {
            val cfg = AetherConfig.fromJson(raw)
            AetherConfig.save(context, cfg)
            if (netType == "mobile") "دیتای موبایل" else "Wi-Fi"
        } catch (_: Throwable) {
            null
        }
    }

    fun getStatusJson(context: Context): String {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = getCurrentNetworkType(context)
        val wifiRaw = sp.getString("profile_wifi", null)
        val mobRaw = sp.getString("profile_mobile", null)
        fun summary(raw: String?): String {
            if (raw.isNullOrBlank()) return "ذخیره نشده"
            return try {
                val j = JSONObject(raw)
                val eng = j.optString("activeEngine", "aether").uppercase()
                if (eng == "AETHER") "$eng (${j.optString("protocol", "masque").uppercase()} ${j.optString("transport", "h2").uppercase()})"
                else "$eng (${j.optString("selectedNodeLabel", "Node").ifBlank { "Custom" }})"
            } catch (_: Throwable) { "ذخیره شده" }
        }
        return JSONObject().apply {
            put("currentNetwork", cur)
            put("currentNetworkLabel", if (cur == "mobile") "دیتای موبایل (Cellular)" else "شبکه Wi-Fi")
            put("autoSwitch", isAutoSwitchEnabled(context))
            put("wifiProfile", summary(wifiRaw))
            put("mobileProfile", summary(mobRaw))
        }.toString()
    }
}
