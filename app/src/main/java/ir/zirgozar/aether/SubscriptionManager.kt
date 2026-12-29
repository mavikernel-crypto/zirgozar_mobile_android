package ir.zirgozar.aether

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ServerSocket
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
    val lastUpdatedMs: Long = 0L,
    val enabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("url", url)
        put("nodeCount", nodeCount)
        put("lastUpdatedMs", lastUpdatedMs)
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(j: JSONObject): SubSource = SubSource(
            id = j.optString("id", UUID.randomUUID().toString().take(8)),
            name = j.optString("name", "اشتراک"),
            url = j.optString("url", ""),
            nodeCount = j.optInt("nodeCount", 0),
            lastUpdatedMs = j.optLong("lastUpdatedMs", 0L),
            enabled = j.optBoolean("enabled", true)
        )
    }
}

data class ProxyNode(
    val id: String,
    val subId: String,
    val name: String,
    val flag: String,
    val proto: String,
    val host: String,
    val port: Int,
    val link: String,
    val pingMs: Int = -1,
    val pinned: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("subId", subId)
        put("name", name)
        put("flag", flag)
        put("proto", proto)
        put("host", host)
        put("port", port)
        put("link", link)
        put("pingMs", pingMs)
        put("pinned", pinned)
    }

    companion object {
        fun fromJson(j: JSONObject): ProxyNode = ProxyNode(
            id = j.optString("id", UUID.randomUUID().toString().take(8)),
            subId = j.optString("subId", "manual"),
            name = j.optString("name", "Node"),
            flag = j.optString("flag", "🌐"),
            proto = j.optString("proto", "VLESS"),
            host = j.optString("host", ""),
            port = j.optInt("port", 443),
            link = j.optString("link", ""),
            pingMs = j.optInt("pingMs", -1),
            pinned = j.optBoolean("pinned", false)
        )
    }
}

object SubscriptionManager {
    private const val PREFS = "zirgozar_subs_prefs_v7"

    private val FLAG_MAP = listOf(
        "germany" to "🇩🇪", "frankfurt" to "🇩🇪", " de " to "🇩🇪", "de-" to "🇩🇪",
        "netherlands" to "🇳🇱", "amsterdam" to "🇳🇱", " nl " to "🇳🇱", "nl-" to "🇳🇱",
        "united states" to "🇺🇸", "usa" to "🇺🇸", "new york" to "🇺🇸", " us " to "🇺🇸", "us-" to "🇺🇸",
        "finland" to "🇫🇮", "helsinki" to "🇫🇮", " fi " to "🇫🇮", "fi-" to "🇫🇮",
        "turkey" to "🇹🇷", "istanbul" to "🇹🇷", " tr " to "🇹🇷", "tr-" to "🇹🇷",
        "united kingdom" to "🇬🇧", "london" to "🇬🇧", " uk " to "🇬🇧", "gb-" to "🇬🇧",
        "france" to "🇫🇷", "paris" to "🇫🇷", " fr " to "🇫🇷", "fr-" to "🇫🇷",
        "singapore" to "🇸🇬", " sg " to "🇸🇬", "sg-" to "🇸🇬",
        "japan" to "🇯🇵", "tokyo" to "🇯🇵", " jp " to "🇯🇵", "jp-" to "🇯🇵",
        "canada" to "🇨🇦", "toronto" to "🇨🇦", " ca " to "🇨🇦", "ca-" to "🇨🇦",
        "switzerland" to "🇨🇭", "zurich" to "🇨🇭", " ch " to "🇨🇭",
        "sweden" to "🇸🇪", "stockholm" to "🇸🇪", " se " to "🇸🇪",
        "austria" to "🇦🇹", "vienna" to "🇦🇹", " at " to "🇦🇹",
        "dubai" to "🇦🇪", "uae" to "🇦🇪", " ae " to "🇦🇪",
        "poland" to "🇵🇱", "warsaw" to "🇵🇱", " pl " to "🇵🇱",
        "iran" to "🇮🇷", "tehran" to "🇮🇷", " ir " to "🇮🇷"
    )

    fun detectFlag(name: String): String {
        val padded = " ${name.lowercase()} "
        for ((kw, flag) in FLAG_MAP) {
            if (padded.contains(kw)) return flag
        }
        return "🌐"
    }

    const val PATTERNIHA_SUB_ID = "sub_patterniha_free"
    const val PATTERNIHA_SUB_URL = "https://raw.githubusercontent.com/patterniha/Free-Configs/main/configs.txt"
    const val TOP100_SUB_ID = "sub_top100_free"
    const val TOP100_SUB_URL = "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/top100.txt"

    fun ensureDefaultFreeSubs(context: Context) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getBoolean("seeded_free_subs_v9", false)) return
        val existing = loadSourcesInternal(context)
        if (existing.none { it.url == PATTERNIHA_SUB_URL }) {
            existing.add(0, SubSource(PATTERNIHA_SUB_ID, "Patterniha-F (عمومی / اختیاری)", PATTERNIHA_SUB_URL, enabled = false))
        }
        if (existing.none { it.url == TOP100_SUB_URL }) {
            existing.add(SubSource(TOP100_SUB_ID, "Top 100 (عمومی / اختیاری)", TOP100_SUB_URL, enabled = false))
        }
        saveSources(context, existing)
        sp.edit().putBoolean("seeded_free_subs_v9", true).apply()
    }

    private fun loadSourcesInternal(context: Context): MutableList<SubSource> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sources", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> SubSource.fromJson(o) } }.toMutableList()
    }

    fun loadSources(context: Context): MutableList<SubSource> {
        ensureDefaultFreeSubs(context)
        return loadSourcesInternal(context)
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

    private const val AETHER_BUILTIN_SUB_ID = "aether_builtin"

    fun ensureBuiltinAetherNodes(context: Context) {
        val nodes = loadNodes(context)
        val hasBuiltin = nodes.any { it.subId == AETHER_BUILTIN_SUB_ID }
        if (!hasBuiltin) {
            val psiNode = ProxyNode(
                id = "aether_psi_de",
                subId = AETHER_BUILTIN_SUB_ID,
                name = "Aether + سایفون (آلمان DE)",
                flag = "🇩🇪",
                proto = "AETHER+PSI",
                host = "162.159.198.231",
                port = 443,
                link = AetherConfig.DEFAULT_ZIRGOZAR_LINK
            )
            val directNode = ProxyNode(
                id = "aether_direct_warp",
                subId = AETHER_BUILTIN_SUB_ID,
                name = "Aether آزاد (بدون سایفون)",
                flag = "🛡️",
                proto = "AETHER",
                host = "162.159.198.231",
                port = 443,
                link = "aether://162.159.198.231:443?protocol=masque&scan=balanced&ip=both&transport=h2&sni=chatgpt.com&psiphon=off#Aether-Direct"
            )
            nodes.add(0, directNode)
            nodes.add(0, psiNode)
            saveNodes(context, nodes)
        }
    }

    fun saveCurrentAetherAsNode(context: Context): ProxyNode {
        val cfg = AetherConfig.load(context)
        val link = cfg.toShareLink()
        val hasPsi = cfg.psiphon.isNotBlank() && cfg.psiphon != "off"
        val label = if (hasPsi) {
            "Aether + سایفون (${cfg.region.ifBlank { "Auto" }}) • ${cfg.remark.ifBlank { "سفارشی" }}"
        } else {
            "Aether آزاد (${cfg.protocol.uppercase()}) • ${cfg.remark.ifBlank { "سفارشی" }}"
        }
        val flag = if (hasPsi) detectFlag(cfg.region) else "🛡️"
        val host = cfg.peer.substringBeforeLast(":").ifBlank { "162.159.198.231" }
        val port = cfg.peer.substringAfterLast(":").toIntOrNull() ?: 443
        val node = ProxyNode(
            id = "aether_" + UUID.randomUUID().toString().take(8),
            subId = AETHER_BUILTIN_SUB_ID,
            name = label,
            flag = flag,
            proto = if (hasPsi) "AETHER+PSI" else "AETHER",
            host = host,
            port = port,
            link = link
        )
        val nodes = loadNodes(context)
        nodes.removeAll { it.link == link }
        nodes.add(0, node)
        saveNodes(context, nodes)
        return node
    }

    fun saveAetherConfigAsNode(context: Context, cfg: AetherConfig, customTitle: String = "", pingMs: Int = 0): ProxyNode {
        ensureBuiltinAetherNodes(context)
        val link = cfg.toShareLink()
        val hasPsi = cfg.psiphon.isNotBlank() && cfg.psiphon != "off"
        val hasTor = cfg.tor.isNotBlank() && cfg.tor != "off"
        val label = customTitle.trim().ifBlank {
            when {
                hasTor -> "Aether + Tor • ${cfg.peer.ifBlank { "Auto" }}"
                hasPsi -> "Aether + سایفون (${cfg.region.ifBlank { "Auto" }})"
                else -> "Aether (${cfg.protocol.uppercase()}/${cfg.transport.uppercase()}) • ${cfg.peer.ifBlank { "Auto" }}"
            }
        }
        val flag = when {
            hasTor -> "🧅"
            hasPsi -> detectFlag(cfg.region)
            else -> "🛡️"
        }
        val host = cfg.peer.substringBeforeLast(":").ifBlank { "162.159.198.231" }
        val port = cfg.peer.substringAfterLast(":").toIntOrNull() ?: 443
        val protoTag = when {
            hasTor -> "AETHER+TOR"
            hasPsi -> "AETHER+PSI"
            else -> "AETHER"
        }
        val node = ProxyNode(
            id = "aether_" + UUID.randomUUID().toString().take(8),
            subId = AETHER_BUILTIN_SUB_ID,
            name = label,
            flag = flag,
            proto = protoTag,
            host = host,
            port = port,
            link = link,
            pingMs = pingMs
        )
        val nodes = loadNodes(context)
        nodes.removeAll { it.link == link }
        nodes.add(0, node)
        saveNodes(context, nodes)
        return node
    }

    fun loadActiveNodes(context: Context): MutableList<ProxyNode> {
        ensureBuiltinAetherNodes(context)
        val disabledSubIds = loadSources(context).filter { !it.enabled }.map { it.id }.toSet()
        return loadNodes(context).filter { it.subId !in disabledSubIds }.toMutableList()
    }

    fun toggleSubscriptionEnabled(context: Context, subId: String, enabled: Boolean): Boolean {
        val sources = loadSources(context)
        val idx = sources.indexOfFirst { it.id == subId }
        if (idx < 0) return false
        sources[idx] = sources[idx].copy(enabled = enabled)
        saveSources(context, sources)
        return true
    }

    fun toggleNodePin(context: Context, nodeId: String): Boolean {
        val nodes = loadNodes(context)
        val idx = nodes.indexOfFirst { it.id == nodeId }
        if (idx < 0) return false
        val newPinned = !nodes[idx].pinned
        nodes[idx] = nodes[idx].copy(pinned = newPinned)
        saveNodes(context, nodes)
        return newPinned
    }

    fun getStateJson(context: Context): String {
        val sources = loadSources(context)
        val nodes = loadActiveNodes(context)
        val cfg = AetherConfig.load(context)
        val activeLink = if (cfg.activeEngine == "aether") cfg.toShareLink() else cfg.customNodeLink
        return JSONObject().apply {
            put("sources", JSONArray().apply { sources.forEach { put(it.toJson()) } })
            put("nodes", JSONArray().apply { nodes.forEach { put(it.toJson()) } })
            put("activeLink", activeLink)
        }.toString()
    }

    fun addAndFetchSubscription(context: Context, name: String, url: String): Pair<Boolean, String> {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://")) {
            return Pair(false, "لینک اشتراک باید با http:// یا https:// شروع شود.")
        }
        val cleanName = name.trim().ifEmpty { Uri.parse(cleanUrl).host ?: "اشتراک جدید" }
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
        if (!sub.enabled) return Pair(false, "این اشتراک غیرفعال است؛ ابتدا کلید فعال‌سازی آن را روشن کنید.")

        return try {
            val conn = (URL(sub.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "v2rayNG/1.9.10 Soomali/15.0")
            }
            if (conn.responseCode !in 200..299) throw IllegalStateException("خطای سرور: HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
            conn.disconnect()

            val parsed = applyKeywordFilters(context, parseSubscriptionBody(sub.id, body))
            if (parsed.isEmpty()) return Pair(false, "هیچ سرور معتبری در این لینک اشتراک پیدا نشد.")

            val oldNodes = loadNodes(context)
            val pinnedLinks = oldNodes.filter { it.subId == sub.id && it.pinned }.map { it.link }.toSet()
            val mergedParsed = parsed.map { if (it.link in pinnedLinks) it.copy(pinned = true) else it }
            val allNodes = oldNodes.filter { it.subId != sub.id }.toMutableList()
            allNodes.addAll(mergedParsed)
            saveNodes(context, allNodes)

            sources[idx] = sub.copy(nodeCount = parsed.size, lastUpdatedMs = System.currentTimeMillis())
            saveSources(context, sources)

            Pair(true, "${parsed.size} سرور از «${sub.name}» دریافت شد.")
        } catch (t: Throwable) {
            Pair(false, "خطا در دریافت اشتراک: ${t.message}")
        }
    }

    fun refreshStaleSubscriptions(context: Context) {
        val now = System.currentTimeMillis()
        for (src in loadSources(context)) {
            if (now - src.lastUpdatedMs > 86_400_000L) {
                refreshSubscription(context, src.id)
            }
        }
    }

    fun deleteSubscription(context: Context, subId: String) {
        saveSources(context, loadSources(context).filter { it.id != subId })
        saveNodes(context, loadNodes(context).filter { it.subId != subId })
    }

    fun importRawLinks(context: Context, rawText: String): Int {
        val trimmed = rawText.trim()
        if (trimmed.lowercase().contains("[interface]") && trimmed.lowercase().contains("[peer]")) {
            val ep = trimmed.lines().firstOrNull { it.trim().lowercase().startsWith("endpoint") }
                ?.substringAfter("=")?.trim() ?: "wireguard:51820"
            val host = ep.substringBeforeLast(":")
            val port = ep.substringAfterLast(":").toIntOrNull() ?: 51820
            val node = ProxyNode(UUID.randomUUID().toString().take(10), "manual", "WireGuard ($host)", "🛡️", "WG-CONF", host, port, trimmed)
            val all = loadNodes(context)
            all.add(0, node)
            saveNodes(context, all)
            activateNode(context, node.id)
            return 1
        }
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
        saveSources(context, loadSources(context).map { it.copy(nodeCount = 0) })
    }

    private fun measureHttp204ViaSocks(socksPort: Int, timeoutMs: Int = 4000): Int {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
            val conn = (URL("https://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                useCaches = false
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code == 204 || code == 200) (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1) else -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun measureRealDelayViaTempXray(context: Context, node: ProxyNode): Int {
        val outbound = TrafficManager.parseXrayOutbound(node.link) ?: return -1
        val isPat = node.subId == PATTERNIHA_SUB_ID ||
                node.link.contains("fm=", ignoreCase = true) ||
                node.link.contains("security=none", ignoreCase = true)
        val coreId = if (isPat) "patterniha" else "xray"
        val bin = CoreManager.resolveBinary(context, coreId) ?: CoreManager.resolveBinary(context, "xray") ?: return -1

        val freePort = try {
            ServerSocket(0).use { it.localPort }
        } catch (_: Throwable) {
            return -1
        }
        val tmpCfg = File(context.cacheDir, "ping-real-$freePort.json")
        var proc: Process? = null
        return try {
            val cfgJson = JSONObject().apply {
                put("log", JSONObject().put("loglevel", "none"))
                put("inbounds", JSONArray().put(JSONObject().apply {
                    put("listen", "127.0.0.1")
                    put("port", freePort)
                    put("protocol", "socks")
                    put("settings", JSONObject().put("auth", "noauth").put("udp", false))
                }))
                put("outbounds", JSONArray().put(outbound))
            }
            tmpCfg.writeText(cfgJson.toString())
            proc = ProcessBuilder(listOf(bin.absolutePath, "run", "-c", tmpCfg.absolutePath)).apply {
                directory(context.cacheDir)
                redirectErrorStream(true)
                environment()["GOMAXPROCS"] = "1"
                environment()["GOMEMLIMIT"] = "16MiB"
                environment()["GOGC"] = "25"
            }.start()

            var opened = false
            val startWait = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - startWait < 1500L && proc.isAlive) {
                if (measureTcpPing("127.0.0.1", freePort, 150) > 0) {
                    opened = true
                    break
                }
                try { Thread.sleep(80) } catch (_: Throwable) { break }
            }
            if (!opened) return -1
            measureHttp204ViaSocks(freePort, 4000)
        } catch (_: Throwable) {
            -1
        } finally {
            try { proc?.destroy(); if (proc != null && !proc.waitFor(400, java.util.concurrent.TimeUnit.MILLISECONDS)) proc.destroyForcibly() } catch (_: Throwable) {}
            try { tmpCfg.delete() } catch (_: Throwable) {}
        }
    }

    fun pingSingleNode(context: Context, nodeId: String): Int {
        val nodes = loadNodes(context)
        val idx = nodes.indexOfFirst { it.id == nodeId }
        if (idx < 0) return -1
        val node = nodes[idx]
        val cfg = AetherConfig.load(context)
        val isActiveNow = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused &&
                ((cfg.activeEngine == "aether" && node.link == cfg.toShareLink()) || cfg.customNodeLink == node.link)

        val ms = when {
            isActiveNow -> measureHttp204ViaSocks(ZirgozarVpnService.XRAY_SOCKS_PORT, 4000)
            node.proto in setOf("VLESS", "VMESS", "TROJAN", "SS") -> {
                val realMs = measureRealDelayViaTempXray(context, node)
                if (realMs > 0) realMs else measureTcpPing(node.host, node.port)
            }
            else -> {
                val p1 = measureTcpPing(node.host, node.port)
                val p2 = if (p1 > 0) measureTcpPing(node.host, node.port) else -1
                if (p1 > 0 && p2 > 0) (p1 + p2) / 2 else p1
            }
        }
        nodes[idx] = node.copy(pingMs = ms)
        saveNodes(context, nodes)
        return ms
    }

    fun pingAllNodes(context: Context): Int {
        val nodes = loadActiveNodes(context)
        if (nodes.isEmpty()) return 0
        val pool = Executors.newFixedThreadPool(10)
        val results = try {
            val tasks = nodes.map { node ->
                Callable { node.copy(pingMs = measureTcpPing(node.host, node.port)) }
            }
            pool.invokeAll(tasks).map { it.get() }
        } finally {
            pool.shutdownNow()
        }
        val sorted = results.sortedWith(compareBy({ it.pingMs <= 0 }, { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }))
        val disabledIds = loadSources(context).filter { !it.enabled }.map { it.id }.toSet()
        val hiddenNodes = loadNodes(context).filter { it.subId in disabledIds }
        saveNodes(context, sorted + hiddenNodes)
        return sorted.count { it.pingMs > 0 }
    }

    fun selectFastestNode(context: Context): ProxyNode? {
        pingAllNodes(context)
        val nodes = loadActiveNodes(context)
        val best = nodes.firstOrNull { it.pingMs > 0 } ?: nodes.firstOrNull() ?: return null
        activateNode(context, best.id)
        return best
    }

    fun selectNextFailoverNode(context: Context, currentLink: String): ProxyNode? {
        val active = loadActiveNodes(context).filter { it.link != currentLink }
        if (active.isEmpty()) return null
        val pinnedBest = active.filter { it.pinned }.sortedWith(
            compareBy({ it.pingMs <= 0 }, { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs })
        ).firstOrNull()
        val fastOther = active.filter { !it.pinned && it.pingMs > 0 }.minByOrNull { it.pingMs }
        val aetherFallback = active.firstOrNull { it.proto.startsWith("AETHER") }
        val candidate = pinnedBest ?: fastOther ?: aetherFallback ?: active.firstOrNull() ?: return null
        activateNode(context, candidate.id)
        return candidate
    }

    fun activateNode(context: Context, nodeId: String): ProxyNode? {
        val node = loadNodes(context).find { it.id == nodeId } ?: return null
        val cur = AetherConfig.load(context)
        when {
            node.proto == "CLASH-YAML" -> {
                AetherConfig.save(context, cur.copy(activeEngine = "mihomo", mihomoConfig = node.link, customNodeLink = node.link, selectedNodeLabel = node.name))
            }
            node.proto == "SINGBOX-JSON" -> {
                AetherConfig.save(context, cur.copy(activeEngine = "singbox", customNodeLink = node.link, selectedNodeLabel = node.name))
            }
            node.link.startsWith("aether://", ignoreCase = true) -> {
                val parsed = AetherConfig.parseAetherUri(node.link, cur) ?: return null
                AetherConfig.save(context, parsed.copy(selectedNodeLabel = node.name))
            }
            SingBoxConfigBuilder.isSingBoxInput(node.link) -> {
                AetherConfig.save(context, cur.copy(activeEngine = "singbox", customNodeLink = node.link, selectedNodeLabel = node.name))
            }
            else -> {
                val isPatterniha = node.subId == PATTERNIHA_SUB_ID ||
                    node.link.contains("fm=", ignoreCase = true) ||
                    node.link.contains("security=none", ignoreCase = true)
                val eng = if (isPatterniha) "patterniha" else "xray"
                AetherConfig.save(context, cur.copy(activeEngine = eng, customNodeLink = node.link, selectedNodeLabel = node.name))
            }
        }
        return node
    }


    private fun applyKeywordFilters(context: Context, nodes: List<ProxyNode>): List<ProxyNode> {
        val cfg = AetherConfig.load(context)
        val keeps = cfg.subKeepFilter.split(",", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val discards = cfg.subDiscardFilter.split(",", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return nodes.filter { n ->
            val hay = (n.name + " " + n.host).lowercase()
            val keepOk = keeps.isEmpty() || keeps.any { hay.contains(it) }
            val discardHit = discards.any { hay.contains(it) }
            keepOk && !discardHit
        }
    }

    // Two-stage Real-Delay Sift: Stage 1 TCP connect, Stage 2 TLS/socket stability double-check on top candidates
    fun realDelaySift(context: Context): Pair<Int, ProxyNode?> {
        val nodes = loadActiveNodes(context)
        if (nodes.isEmpty()) return Pair(0, null)
        val pool = Executors.newFixedThreadPool(12)
        val finalSorted = try {
            // Stage 1: fast TCP handshake
            val stage1 = pool.invokeAll(nodes.map { node ->
                Callable { node.copy(pingMs = measureTcpPing(node.host, node.port)) }
            }).map { it.get() }
            val alive = stage1.filter { it.pingMs > 0 }.sortedBy { it.pingMs }
            val dead = stage1.filter { it.pingMs <= 0 }

            // Stage 2: verify top 12 responsive nodes with 2 consecutive probes and take average real delay
            val top12 = alive.take(12)
            val restAlive = alive.drop(12)
            val verifiedTop = pool.invokeAll(top12.map { node ->
                Callable {
                    val p1 = measureTcpPing(node.host, node.port)
                    val p2 = if (p1 > 0) measureTcpPing(node.host, node.port) else -1
                    val avg = if (p1 > 0 && p2 > 0) (p1 + p2) / 2 else -1
                    node.copy(pingMs = avg)
                }
            }).map { it.get() }

            (verifiedTop.filter { it.pingMs > 0 }.sortedBy { it.pingMs }) +
                    restAlive +
                    verifiedTop.filter { it.pingMs <= 0 } +
                    dead
        } finally {
            pool.shutdownNow()
        }
        val disabledIds = loadSources(context).filter { !it.enabled }.map { it.id }.toSet()
        val hiddenNodes = loadNodes(context).filter { it.subId in disabledIds }
        saveNodes(context, finalSorted + hiddenNodes)
        val best = finalSorted.firstOrNull { it.pingMs > 0 }
        if (best != null) activateNode(context, best.id)
        return Pair(finalSorted.count { it.pingMs > 0 }, best)
    }

    // Speed Benchmark (Mbps) through active tunnel with multi-mirror fallback (avoids Cloudflare 403 on Psiphon/Tor exits)
    fun runSpeedBenchmark(): JSONObject {
        val mirrors = listOf(
            "https://speed.cloudflare.com/__down?bytes=2000000",
            "https://cachefly.cachefly.net/10mb.test",
            "https://proof.ovh.net/files/10Mb.dat"
        )
        val maxBytes = 2_000_000L
        var lastErr = "سرورهای تست سرعت پاسخ ندادند"
        val useProxy = VpnStateStore.status == "CONNECTED" && ZirgozarVpnService.liveSocksPort > 0
        val socksProxy = if (useProxy) {
            java.net.Proxy(java.net.Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))
        } else {
            null
        }

        for (mirrorUrl in mirrors) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(mirrorUrl)
                conn = if (socksProxy != null) {
                    url.openConnection(socksProxy) as HttpURLConnection
                } else {
                    url.openConnection() as HttpURLConnection
                }
                conn.connectTimeout = 8000
                conn.readTimeout = 14000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                conn.setRequestProperty("Range", "bytes=0-${maxBytes - 1}")
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastErr = "HTTP $code"
                    conn.disconnect()
                    continue
                }
                val t0 = SystemClock.elapsedRealtime()
                var totalBytes = 0L
                conn.inputStream.use { input ->
                    val buf = ByteArray(16384)
                    while (totalBytes < maxBytes) {
                        val toRead = minOf(buf.size.toLong(), maxBytes - totalBytes).toInt()
                        val r = input.read(buf, 0, toRead)
                        if (r <= 0) break
                        totalBytes += r
                    }
                }
                conn.disconnect()
                if (totalBytes < 65_536L) {
                    lastErr = "داده ناکافی ($totalBytes بایت)"
                    continue
                }
                val dtSec = ((SystemClock.elapsedRealtime() - t0).coerceAtLeast(50L)) / 1000.0
                val mbps = (totalBytes * 8.0) / (dtSec * 1_000_000.0)
                return JSONObject().apply {
                    put("ok", true)
                    put("mbps", String.format(java.util.Locale.US, "%.1f", mbps))
                    put("bytes", totalBytes)
                    put("message", "سرعت واقعی دانلود تونل: ${String.format(java.util.Locale.US, "%.1f", mbps)} Mbps")
                }
            } catch (t: Throwable) {
                lastErr = (t.message ?: t.javaClass.simpleName).take(100)
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return JSONObject().apply {
            put("ok", false)
            put("message", "خطا در تست سرعت: $lastErr")
        }
    }

    private fun measureTcpPing(host: String, port: Int, timeoutMs: Int = 2500): Int {
        if (host.isBlank() || port !in 1..65535) return -1
        return try {
            val t0 = SystemClock.elapsedRealtime()
            Socket().use { s -> s.connect(InetSocketAddress(host, port), timeoutMs) }
            (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun parseSubscriptionBody(subId: String, raw: String): List<ProxyNode> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.contains("\"outbounds\"")) {
            return listOf(ProxyNode(
                id = "sb_" + UUID.randomUUID().toString().take(8),
                subId = subId,
                name = "Sing-box JSON Profile",
                flag = "📦",
                proto = "SINGBOX-JSON",
                host = "1.1.1.1",
                port = 443,
                link = trimmed
            ))
        }
        if (trimmed.contains("proxies:") && (trimmed.contains("proxy-groups:") || trimmed.contains("type:"))) {
            return listOf(ProxyNode(
                id = "clash_" + UUID.randomUUID().toString().take(8),
                subId = subId,
                name = "Clash / Mihomo YAML Profile",
                flag = "🌐",
                proto = "CLASH-YAML",
                host = "1.1.1.1",
                port = 443,
                link = trimmed
            ))
        }
        val schemes = listOf("vless://", "vmess://", "trojan://", "ss://", "hy2://", "hysteria2://", "tuic://", "anytls://", "shadowtls://", "wireguard://", "wg://", "aether://")
        val text = if (schemes.any { raw.contains(it, ignoreCase = true) }) {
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
            parseSingleLink(subId, line)?.let { out.add(it) }
        }
        return out
    }

    private fun parseSingleLink(subId: String, link: String): ProxyNode? {
        return try {
            val low = link.lowercase()
            when {
                low.startsWith("vless://") -> parseUriNode(subId, link, "VLESS", 443)
                low.startsWith("trojan://") -> parseUriNode(subId, link, "TROJAN", 443)
                low.startsWith("hy2://") || low.startsWith("hysteria2://") -> parseUriNode(subId, link, "HY2", 443)
                low.startsWith("tuic://") -> parseUriNode(subId, link, "TUIC", 443)
                low.startsWith("anytls://") -> parseUriNode(subId, link, "ANYTLS", 443)
                low.startsWith("shadowtls://") -> parseUriNode(subId, link, "SHADOWTLS", 443)
                low.startsWith("wireguard://") || low.startsWith("wg://") -> parseUriNode(subId, link, "WG", 51820)
                low.startsWith("vmess://") -> {
                    val b64 = link.substring("vmess://".length).substringBefore("#").trim()
                    val j = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
                    val host = j.optString("add")
                    val port = j.optInt("port", 443)
                    if (host.isEmpty()) return null
                    val remark = j.optString("ps").trim().ifEmpty { "$host:$port" }
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark, detectFlag(remark), "VMESS", host, port, link)
                }
                low.startsWith("ss://") -> {
                    val remark = if (link.contains("#")) Uri.decode(link.substringAfter("#")).trim() else ""
                    val body = link.substring("ss://".length).substringBefore("#").substringBefore("?").trim()
                    val full = if (!body.contains("@")) {
                        String(Base64.decode(body, Base64.URL_SAFE or Base64.NO_WRAP or Base64.DEFAULT), Charsets.UTF_8)
                    } else body
                    val hostPart = full.substringAfterLast("@").trimEnd('/')
                    val host = hostPart.substringBeforeLast(":")
                    val port = hostPart.substringAfterLast(":").toIntOrNull() ?: 443
                    val name = remark.ifEmpty { "$host:$port" }
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, name, detectFlag(name), "SS", host, port, link)
                }
                low.startsWith("aether://") -> {
                    val remark = if (link.contains("#")) Uri.decode(link.substringAfter("#")).trim() else "Aether Node"
                    ProxyNode(UUID.randomUUID().toString().take(10), subId, remark.ifEmpty { "Aether" }, "🛡️", "AETHER", "cloudflare.com", 443, link)
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseUriNode(subId: String, link: String, proto: String, defaultPort: Int): ProxyNode? {
        val uri = Uri.parse(link)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else defaultPort
        val remark = uri.fragment?.let { Uri.decode(it) }?.trim().takeIf { !it.isNullOrEmpty() } ?: "$host:$port"
        return ProxyNode(UUID.randomUUID().toString().take(10), subId, remark, detectFlag(remark), proto, host, port, link)
    }
}
