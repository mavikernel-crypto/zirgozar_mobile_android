package ir.zirgozar.aether

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BackupManager {

    fun exportAllJson(context: Context): String {
        val root = JSONObject().apply {
            put("app", "ZirgozarMobile")
            put("version", 10)
            put("developer", "maviamin")
            put("exportedAt", System.currentTimeMillis())
            put("config", JSONObject(AetherConfig.load(context).toJson()))
            put("traffic", TrafficManager.load(context).toJson())
            put("subscriptions", JSONArray().apply {
                SubscriptionManager.loadSources(context).forEach { put(it.toJson()) }
            })
            put("nodes", JSONArray().apply {
                SubscriptionManager.loadNodes(context).forEach { put(it.toJson()) }
            })
            put("splitTunnel", JSONObject().apply {
                put("mode", SplitTunnelManager.getMode(context))
                put("packages", JSONArray().apply {
                    SplitTunnelManager.getSelectedPackages(context).forEach { put(it) }
                })
            })
        }
        return root.toString(2)
    }

    fun importAllJson(context: Context, rawJson: String): Pair<Boolean, String> {
        return try {
            val root = JSONObject(rawJson)
            if (root.optString("app") != "ZirgozarMobile") {
                return Pair(false, "فایل انتخاب‌شده یک فایل بکاپ معتبر زیرگذر نیست.")
            }
            root.optJSONObject("config")?.let {
                AetherConfig.save(context, AetherConfig.fromJson(it.toString()))
            }
            root.optJSONObject("traffic")?.let { j ->
                fun strList(key: String): List<String> {
                    val arr = j.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                }
                val rulesArr = j.optJSONArray("shuntRules") ?: JSONArray()
                val rules = (0 until rulesArr.length()).mapNotNull { idx -> rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) } }
                TrafficManager.save(
                    context,
                    TrafficSettings(
                        routeIr = j.optBoolean("routeIr", true),
                        blockAds = j.optBoolean("blockAds", true),
                        blockTorrent = j.optBoolean("blockTorrent", true),
                        blockQuic = j.optString("blockQuic", "auto"),
                        routeGames = j.optBoolean("routeGames", false),
                        gameDomains = strList("gameDomains"),
                        directDomains = strList("directDomains"),
                        directIps = strList("directIps"),
                        geoSource = j.optString("geoSource", "chocolate4u_lite"),
                        shuntRules = rules
                    )
                )
            }
            root.optJSONArray("subscriptions")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> SubSource.fromJson(o) } }
                SubscriptionManager.saveSources(context, list)
            }
            root.optJSONArray("nodes")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> ProxyNode.fromJson(o) } }
                SubscriptionManager.saveNodes(context, list)
            }
            root.optJSONObject("splitTunnel")?.let { st ->
                SplitTunnelManager.setMode(context, st.optString("mode", "all"))
                val arr = st.optJSONArray("packages") ?: JSONArray()
                val pkgs = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
                SplitTunnelManager.saveSelectedPackages(context, pkgs)
            }
            Pair(true, "تمام تنظیمات، اشتراک‌ها و قوانین با موفقیت بازیابی شدند!")
        } catch (t: Throwable) {
            Pair(false, "خطا در بازیابی فایل بکاپ: ${t.message}")
        }
    }
}
