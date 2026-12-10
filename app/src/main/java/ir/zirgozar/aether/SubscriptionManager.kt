package ir.zirgozar.aether

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

data class SubSource(
    val id: String,
    val name: String,
    val url: String,
    val nodeCount: Int = 0,
    val lastUpdatedMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("url", url)
        put("nodeCount", nodeCount)
        put("lastUpdatedMs", lastUpdatedMs)
    }

    companion object {
        fun fromJson(j: JSONObject): SubSource = SubSource(
            id = j.optString("id", UUID.randomUUID().toString().take(8)),
            name = j.optString("name", "اشتراک"),
            url = j.optString("url", ""),
            nodeCount = j.optInt("nodeCount", 0),
            lastUpdatedMs = j.optLong("lastUpdatedMs", 0L)
        )
    }
}

data class ProxyNode(
    val id: String,
    val subId: String,
    val name: String,
    val proto: String,
    val host: String,
    val port: Int,
    val link: String,
    val pingMs: Int = -1
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("subId", subId)
        put("name", name)
        put("proto", proto)
        put("host", host)
        put("port", port)
        put("link", link)
        put("pingMs", pingMs)
    }

    companion object {
        fun fromJson(j: JSONObject): ProxyNode = ProxyNode(
            id = j.optString("id", UUID.randomUUID().toString().take(8)),
            subId = j.optString("subId", "manual"),
            name = j.optString("name", "Node"),
            proto = j.optString("proto", "VLESS"),
            host = j.optString("host", ""),
            port = j.optInt("port", 443),
            link = j.optString("link", ""),
            pingMs = j.optInt("pingMs", -1)
        )
    }
}

object SubscriptionManager {
    private const val PREFS = "zirgozar_subs_prefs_v5"

    fun loadSources(context: Context): MutableList<SubSource> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sources", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> SubSource.fromJson(o) } }.toMutableList()
    }

    fun saveSources(context: Context, list: List<SubSource>) {
        val arr = JSONArray().apply { list.forEach { put(it.toJson()) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("sources", arr.toString()).apply()
    }

    fun loadNodes(context: Context): MutableList<ProxyNode> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("nodes", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> ProxyNode.fromJson(o) } }.toMutableList()
    }

    fun saveNodes(context: Context, list: List<ProxyNode>) {
        val arr = JSONArray().apply { list.forEach { put(it.toJson()) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("nodes", arr.toString()).apply()
    }

    fun getStateJson(context: Context): String {
        val sources = loadSources(context)
        val nodes = loadNodes(context)
        val activeLink = AetherConfig.load(context).customNodeLink
        return JSONObject().apply {
            put("sources", JSONArray().apply { sources.forEach { put(it.toJson()) } })
            put("nodes", JSONArray().apply { nodes.forEach { put(it.toJson()) } })
            put("activeLink", activeLink)
        }.toString()
    }

    fun addAndFetchSubscription(context: Context, name: String, url: String): Pair<Boolean, String> {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return Pair(false, "لینک اشتراک باید با http:// یا https:// شروع شود.")
        }
        val cleanName = name.trim().ifEmpty {
            Uri.parse(cleanUrl).host ?: "اشتراک جدید"
        }
        val sources = loadSources(context)
        val existingIdx = sources.indexOfFirst { it.url == cleanUrl }
        val subId = if (existingIdx >= 0) sources[existingIdx].id else "sub_" + System.currentTimeMillis()
        val entry = SubSource(id = subId, name = cleanName, url = cleanUrl)
        if (existingIdx >= 0) sources[existingIdx] = entry else sources.add(entry)
        saveSources(context, sources)
        return refreshSubscription(context, subId)
    }

    fun refreshSubscription(context: Context, subId: String): Pair<Boolean, String> {
        val sources = loadSources(context)
        val idx = sources.indexOfFirst { it.id == subId }
        if (idx < 0) return Pair(false, "اشتراک یافت نشد.")
        val sub = sources[idx]

        return try {
            val conn = (URL(sub.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "v2rayNG/1.9.10 Zirgozar-Mobile/5.0")
            }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("خطای سرور: HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
            conn.disconnect()

            val parsed = parseSubscriptionBody(sub.id, body)
            if (parsed.isEmpty()) {
                return Pair(false, "هیچ سرور معتبری در این لینک اشتراک پیدا نشد.")
            }

            val allNodes = loadNodes(context).filter { it.subId != sub.id }.toMutableList()
            allNodes.addAll(parsed)
            saveNodes(context, allNodes)

            sources[idx] = sub.copy(nodeCount = parsed.size, lastUpdatedMs = System.currentTimeMillis())
            saveSources(context, sources)

            Pair(true, "${parsed.size} سرور از «${sub.name}» دریافت شد.")
        } catch (t: Throwable) {
            Pair(false, "خطا در دریافت اشتراک: ${t.message}")
        }
    }

    fun deleteSubscription(context: Context, subId: String) {
        val sources = loadSources(context).filter { it.id != subId }
        saveSources(context, sources)
        val nodes = loadNodes(context).filter { it.subId != subId }
        saveNodes(context, nodes)
    }

    fun importRawLinks(context: Context, rawText: String): Int {
        val parsed = parseSubscriptionBody("manual", rawText)
        if (parsed.isEmpty()) return 0
        val allNodes = loadNodes(context)
        val existingLinks = allNodes.map { it.link }.toSet()
        var added = 0
        for (n in parsed) {
            if (n.link !in existingLinks) {
                allNodes.add(0, n)
                added++
            }
        }
        saveNodes(context, allNodes)
        return added
    }

    fun clearAllNodes(context: Context) {
        saveNodes(context, emptyList())
        val updatedSources = loadSources(context).map { it.copy(nodeCount = 0) }
        saveSources(context, updatedSources)
    }

    fun pingAllNodes(context: Context): Int {
        val nodes = loadNodes(context)
        if (nodes.isEmpty()) return 0
        val pool = Executors.newFixedThreadPool(10)
        val tasks = nodes.map { node ->
            Callable {
                val ms = measureTcpPing(node.host, node.port)
                node.copy(pingMs = ms)
            }
        }
        val results = pool.invokeAll(tasks).map { it.get() }
        pool.shutdown()

        val sorted = results.sortedWith(compareBy({ it.pingMs <= 0 }, { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }))
        saveNodes(context, sorted)
        return sorted.count { it.pingMs > 0 }
    }

    fun selectFastestNode(context: Context): ProxyNode? {
        pingAllNodes(context)
        val nodes = loadNodes(context)
        val best = nodes.firstOrNull { it.pingMs > 0 } ?: nodes.firstOrNull() ?: return null
        activateNode(context, best.id)
        return best
    }

    fun activateNode(context: Context, nodeId: String): ProxyNode? {
        val node = loadNodes(context).find { it.id == nodeId } ?: return null
        val cur = AetherConfig.load(context)
        if (node.link.startsWith("aether://", ignoreCase = true)) {
            val parsed = AetherConfig.parseAetherUri(node.link, cur) ?: return null
            AetherConfig.save(context, parsed.copy(selectedNodeLabel = node.name))
        } else {
            AetherConfig.save(
                context,
                cur.copy(
                    activeEngine = "xray",
                    customNodeLink = node.link,
                    selectedNodeLabel = node.name
                )
            )
        }
        return node
    }

    private fun measureTcpPing(host: String, port: Int): Int {
        if (host.isBlank() || port !in 1..65535) return -1
        return try {
            val t0 = SystemClock.elapsedRealtime()
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 2500)
            }
            (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun parseSubscriptionBody(subId: String, raw: String): List<ProxyNode> {
        val text = if (
            raw.contains("vless://") ||
            raw.contains("vmess://") ||
            raw.contains("trojan://") ||
            raw.contains("ss://") ||
            raw.contains("aether://")
        ) {
            raw
        } else {
            try {
                val cleaned = raw.replace("\\s+".toRegex(), "")
                String(Base64.decode(cleaned, Base64.DEFAULT), Charsets.UTF_8)
            } catch (_: Throwable) {
                raw
            }
        }

        val out = mutableListOf<ProxyNode>()
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val node = parseSingleLink(subId, line)
            if (node != null) out.add(node)
        }
        return out
    }

    private fun parseSingleLink(subId: String, link: String): ProxyNode? {
        return try {
            when {
                link.startsWith("vless://", ignoreCase = true) -> {
                    val uri = Uri.parse(link)
                    val host = uri.host ?: return null
                    val port = if (uri.port > 0) uri.port else 443
                    val remark = uri.fragment?.let { Uri.decode(it) }?.trim().takeIf { !it.isNullOrEmpty() } ?: "$host:$port"
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark, "VLESS", host, port, link)
                }
                link.startsWith("trojan://", ignoreCase = true) -> {
                    val uri = Uri.parse(link)
                    val host = uri.host ?: return null
                    val port = if (uri.port > 0) uri.port else 443
                    val remark = uri.fragment?.let { Uri.decode(it) }?.trim().takeIf { !it.isNullOrEmpty() } ?: "$host:$port"
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark, "TROJAN", host, port, link)
                }
                link.startsWith("vmess://", ignoreCase = true) -> {
                    val b64 = link.substring("vmess://".length).substringBefore("#").trim()
                    val j = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
                    val host = j.optString("add")
                    val port = j.optInt("port", 443)
                    if (host.isEmpty()) return null
                    val remark = j.optString("ps").trim().ifEmpty { "$host:$port" }
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark, "VMESS", host, port, link)
                }
                link.startsWith("ss://", ignoreCase = true) -> {
                    val remark = if (link.contains("#")) Uri.decode(link.substringAfter("#")).trim() else ""
                    val body = link.substring("ss://".length).substringBefore("#").substringBefore("?").trim()
                    val full = if (!body.contains("@")) {
                        String(Base64.decode(body, Base64.URL_SAFE or Base64.NO_WRAP or Base64.DEFAULT), Charsets.UTF_8)
                    } else body
                    val hostPart = full.substringAfterLast("@").trimEnd('/')
                    val host = hostPart.substringBeforeLast(":")
                    val port = hostPart.substringAfterLast(":").toIntOrNull() ?: 443
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark.ifEmpty { "$host:$port" }, "SS", host, port, link)
                }
                link.startsWith("aether://", ignoreCase = true) -> {
                    val remark = if (link.contains("#")) Uri.decode(link.substringAfter("#")).trim() else "Aether Node"
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark.ifEmpty { "Aether" }, "AETHER", "cloudflare.com", 443, link)
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
