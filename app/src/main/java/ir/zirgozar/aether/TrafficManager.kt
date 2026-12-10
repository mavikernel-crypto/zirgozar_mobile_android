package ir.zirgozar.aether

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class ShuntRule(
    val id: String,
    val remarks: String,
    val action: String,
    val domains: List<String>,
    val ips: List<String>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("remarks", remarks)
        put("action", action)
        put("domains", JSONArray(domains))
        put("ips", JSONArray(ips))
    }

    companion object {
        fun fromJson(j: JSONObject): ShuntRule {
            val domArr = j.optJSONArray("domains") ?: JSONArray()
            val ipArr = j.optJSONArray("ips") ?: JSONArray()
            val doms = (0 until domArr.length()).mapNotNull { domArr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
            val ips = (0 until ipArr.length()).mapNotNull { ipArr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
            return ShuntRule(
                id = j.optString("id", UUID.randomUUID().toString().take(8)),
                remarks = j.optString("remarks", "Rule"),
                action = j.optString("action", "proxy"),
                domains = doms,
                ips = ips
            )
        }
    }
}

data class TrafficSettings(
    val routeIr: Boolean = true,
    val blockAds: Boolean = true,
    val blockTorrent: Boolean = true,
    val blockQuic: String = "auto",
    val routeGames: Boolean = false,
    val gameDomains: List<String> = listOf("geosite:category-games"),
    val directDomains: List<String> = emptyList(),
    val directIps: List<String> = emptyList(),
    val geoSource: String = "chocolate4u_lite",
    val shuntRules: List<ShuntRule> = listOf(
        ShuntRule(
            id = "sr_tg",
            remarks = "تلگرام و هوش مصنوعی (تونل)",
            action = "proxy",
            domains = listOf("domain:telegram.org", "domain:t.me", "domain:openai.com", "domain:chatgpt.com", "domain:gemini.google.com"),
            ips = listOf("91.108.4.0/22", "149.154.160.0/20")
        )
    )
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("routeIr", routeIr)
        put("blockAds", blockAds)
        put("blockTorrent", blockTorrent)
        put("blockQuic", blockQuic)
        put("routeGames", routeGames)
        put("gameDomains", JSONArray(gameDomains))
        put("directDomains", JSONArray(directDomains))
        put("directIps", JSONArray(directIps))
        put("geoSource", geoSource)
        put("shuntRules", JSONArray().apply { shuntRules.forEach { put(it.toJson()) } })
    }
}

object TrafficManager {
    private const val PREFS = "zirgozar_traffic_prefs_v7"
    private const val FULL_GEOSITE_MIN_BYTES = 3_500_000L

    fun getGeoDir(context: Context): File = File(context.filesDir, "geo").apply { mkdirs() }

    fun ensureBundledGeo(context: Context) {
        val dir = getGeoDir(context)
        for (name in listOf("geoip.dat", "geosite.dat")) {
            val target = File(dir, name)
            if (!target.exists() || target.length() < 1024L) {
                try {
                    context.assets.open("geo/$name").use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun load(context: Context): TrafficSettings {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("settings_json", null) ?: return TrafficSettings()
        return try {
            val j = JSONObject(raw)
            fun strList(key: String, def: List<String> = emptyList()): List<String> {
                val arr = j.optJSONArray(key) ?: return def
                return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
            }
            val rulesArr = j.optJSONArray("shuntRules")
            val rules = if (rulesArr != null) {
                (0 until rulesArr.length()).mapNotNull { idx -> rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) } }
            } else TrafficSettings().shuntRules
            TrafficSettings(
                routeIr = j.optBoolean("routeIr", true),
                blockAds = j.optBoolean("blockAds", true),
                blockTorrent = j.optBoolean("blockTorrent", true),
                blockQuic = j.optString("blockQuic", "auto"),
                routeGames = j.optBoolean("routeGames", false),
                gameDomains = strList("gameDomains", listOf("geosite:category-games")),
                directDomains = strList("directDomains"),
                directIps = strList("directIps"),
                geoSource = j.optString("geoSource", "chocolate4u_lite"),
                shuntRules = rules
            )
        } catch (_: Throwable) {
            TrafficSettings()
        }
    }

    fun save(context: Context, settings: TrafficSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("settings_json", settings.toJson().toString())
            .apply()
    }

    fun getGeoStatusJson(context: Context): String {
        ensureBundledGeo(context)
        val dir = getGeoDir(context)
        val geoip = File(dir, "geoip.dat")
        val geosite = File(dir, "geosite.dat")
        val isFullSite = geosite.exists() && geosite.length() >= FULL_GEOSITE_MIN_BYTES
        return JSONObject().apply {
            put("geoipPresent", geoip.exists() && geoip.length() > 1024L)
            put("geoipSize", if (geoip.exists()) geoip.length() else 0L)
            put("geositePresent", geosite.exists() && geosite.length() > 1024L)
            put("geositeSize", if (geosite.exists()) geosite.length() else 0L)
            put("geositeEdition", if (isFullSite) "Full" else "Lite (IR)")
        }.toString()
    }

    fun updateGeoFiles(context: Context, sourceId: String): Pair<Boolean, String> {
        val (ipUrl, siteUrl) = when (sourceId) {
            "chocolate4u_full" -> Pair(
                "https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release/geoip.dat",
                "https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release/geosite.dat"
            )
            "loyalsoldier" -> Pair(
                "https://cdn.jsdelivr.net/gh/Loyalsoldier/v2ray-rules-dat@release/geoip.dat",
                "https://cdn.jsdelivr.net/gh/Loyalsoldier/v2ray-rules-dat@release/geosite.dat"
            )
            else -> Pair(
                "https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release/geoip-lite.dat",
                "https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release/geosite-lite.dat"
            )
        }
        val dir = getGeoDir(context)
        return try {
            downloadFile(ipUrl, File(dir, "geoip.dat"))
            downloadFile(siteUrl, File(dir, "geosite.dat"))
            val cur = load(context)
            save(context, cur.copy(geoSource = sourceId))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("last_geo_update_ms", System.currentTimeMillis()).apply()
            Pair(true, "فایل‌های GeoIP و Geosite با موفقیت به‌روزرسانی شدند.")
        } catch (t: Throwable) {
            Pair(false, "خطا در دانلود فایل‌های مسیریابی: ${t.message}")
        }
    }

    fun needsAutoGeoUpdate(context: Context): Boolean {
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last_geo_update_ms", 0L)
        return System.currentTimeMillis() - last > 86_400_000L
    }

    private fun downloadFile(urlStr: String, dest: File) {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 45000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Zirgozar-Mobile/7.0")
        }
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
        conn.inputStream.use { input -> FileOutputStream(tmp).use { output -> input.copyTo(output) } }
        conn.disconnect()
        if (tmp.length() < 1024L) {
            tmp.delete()
            throw IllegalStateException("فایل دانلود شده ناقص است")
        }
        if (dest.exists()) dest.delete()
        tmp.renameTo(dest)
    }

    fun buildXrayConfig(
        context: Context,
        appCfg: AetherConfig,
        xraySocksPort: Int,
        xrayHttpPort: Int,
        backendSocksPort: Int,
        upstreamChainPort: Int = 0
    ): String {
        ensureBundledGeo(context)
        val geoDir = getGeoDir(context)
        val geoipFile = File(geoDir, "geoip.dat")
        val geositeFile = File(geoDir, "geosite.dat")
        val hasGeoIp = geoipFile.exists() && geoipFile.length() > 1024L
        val hasGeoSite = geositeFile.exists() && geositeFile.length() > 1024L
        val hasFullGeoSite = geositeFile.exists() && geositeFile.length() >= FULL_GEOSITE_MIN_BYTES
        val traffic = load(context)

        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))

        // Real Split-DNS: Iranian domains resolve cleanly via direct DNS, foreign domains resolve safely
        val dnsServers = JSONArray()
        if (traffic.routeIr) {
            val irDnsDoms = mutableListOf("regexp:.*\\.ir$")
            if (hasGeoSite) irDnsDoms.add(0, "geosite:ir")
            dnsServers.put(JSONObject().apply {
                put("address", "localhost")
                put("domains", JSONArray(irDnsDoms))
                put("skipFallback", true)
            })
        }
        dnsServers.put("8.8.8.8")
        root.put("dns", JSONObject().apply {
            put("servers", dnsServers)
            put("queryStrategy", "UseIPv4")
        })

        val hasLanAuth = appCfg.allowLan && appCfg.lanUser.isNotBlank() && appCfg.lanPass.isNotBlank()
        val authAccounts = if (hasLanAuth) {
            JSONArray().put(JSONObject().put("user", appCfg.lanUser).put("pass", appCfg.lanPass))
        } else null

        val inbounds = JSONArray().apply {
            // Localhost SOCKS5 for Android TUN (always noauth on 127.0.0.1)
            put(JSONObject().apply {
                put("tag", "socks-in")
                put("listen", "127.0.0.1")
                put("port", xraySocksPort)
                put("protocol", "socks")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", true)
                })
                put("sniffing", JSONObject().apply {
                    put("enabled", true)
                    put("destOverride", JSONArray(listOf("http", "tls", "quic")))
                    put("routeOnly", true)
                })
            })
            if (appCfg.allowLan) {
                put(JSONObject().apply {
                    put("tag", "lan-http-in")
                    put("listen", "0.0.0.0")
                    put("port", xrayHttpPort)
                    put("protocol", "http")
                    if (authAccounts != null) {
                        put("settings", JSONObject().put("accounts", authAccounts))
                    }
                    put("sniffing", JSONObject().apply {
                        put("enabled", true)
                        put("destOverride", JSONArray(listOf("http", "tls", "quic")))
                        put("routeOnly", true)
                    })
                })
                put(JSONObject().apply {
                    put("tag", "lan-socks-in")
                    put("listen", "0.0.0.0")
                    put("port", xrayHttpPort + 1)
                    put("protocol", "socks")
                    put("settings", JSONObject().apply {
                        put("auth", if (authAccounts != null) "password" else "noauth")
                        if (authAccounts != null) put("accounts", authAccounts)
                        put("udp", true)
                    })
                    put("sniffing", JSONObject().apply {
                        put("enabled", true)
                        put("destOverride", JSONArray(listOf("http", "tls", "quic")))
                        put("routeOnly", true)
                    })
                })
            }
        }
        root.put("inbounds", inbounds)

        val isNodeOverAether = appCfg.chainMode == "node_over_aether" &&
            (appCfg.activeEngine == "xray" || appCfg.activeEngine == "patterniha") &&
            appCfg.customNodeLink.isNotBlank()

        val isAetherOverNode = appCfg.chainMode == "aether_over_node" &&
            appCfg.activeEngine == "aether" &&
            appCfg.customNodeLink.isNotBlank() &&
            upstreamChainPort > 0

        val parsedCustom = if (appCfg.customNodeLink.isNotBlank()) parseXrayOutbound(appCfg.customNodeLink) else null

        val proxyOutbound = when {
            isNodeOverAether && parsedCustom != null -> {
                parsedCustom.put("proxySettings", JSONObject().put("tag", "aether-entry"))
                parsedCustom
            }
            (appCfg.activeEngine == "xray" || appCfg.activeEngine == "patterniha") && parsedCustom != null -> parsedCustom
            else -> socksBackendOutbound(backendSocksPort)
        }

        if (isAetherOverNode && parsedCustom != null) {
            inbounds.put(JSONObject().apply {
                put("tag", "chain-up-in")
                put("listen", "127.0.0.1")
                put("port", upstreamChainPort)
                put("protocol", "socks")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", true)
                })
            })
        }

        val outbounds = JSONArray().apply {
            put(proxyOutbound)
            if (isNodeOverAether) {
                put(socksBackendOutbound(backendSocksPort).put("tag", "aether-entry"))
            }
            if (isAetherOverNode && parsedCustom != null) {
                put(JSONObject(parsedCustom.toString()).put("tag", "chain-up-out"))
            }
            put(JSONObject().apply {
                put("tag", "direct")
                put("protocol", "freedom")
                put("streamSettings", JSONObject().put("sockopt", JSONObject().put("domainStrategy", "UseIPv4")))
            })
            put(JSONObject().apply {
                put("tag", "block")
                put("protocol", "blackhole")
                put("settings", JSONObject().put("response", JSONObject().put("type", "http")))
            })
        }
        root.put("outbounds", outbounds)

        val rules = JSONArray()

        if (isAetherOverNode) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("inboundTag", JSONArray(listOf("chain-up-in")))
                put("outboundTag", "chain-up-out")
            })
        }

        // 1. Private & Local IPs -> direct
        val privateIps = mutableListOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8")
        if (hasGeoIp) privateIps.add(0, "geoip:private")
        rules.put(JSONObject().apply {
            put("type", "field")
            put("ip", JSONArray(privateIps))
            put("outboundTag", "direct")
        })

        // 2. User Shunt Rules
        for (sr in traffic.shuntRules) {
            val validDoms = sr.domains.filter { filterGeoSiteToken(it, hasGeoSite, hasFullGeoSite) }
            val validIps = sr.ips.filter { filterGeoIpToken(it, hasGeoIp) }
            if (validDoms.isNotEmpty()) {
                rules.put(JSONObject().apply {
                    put("type", "field")
                    put("domain", JSONArray(validDoms))
                    put("outboundTag", sr.action)
                })
            }
            if (validIps.isNotEmpty()) {
                rules.put(JSONObject().apply {
                    put("type", "field")
                    put("ip", JSONArray(validIps))
                    put("outboundTag", sr.action)
                })
            }
        }

        // 3. Direct Domains & IPs
        val cleanDirectDoms = traffic.directDomains.filter { filterGeoSiteToken(it, hasGeoSite, hasFullGeoSite) }
        if (cleanDirectDoms.isNotEmpty()) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("domain", JSONArray(cleanDirectDoms))
                put("outboundTag", "direct")
            })
        }
        val cleanDirectIps = traffic.directIps.filter { filterGeoIpToken(it, hasGeoIp) }
        if (cleanDirectIps.isNotEmpty()) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("ip", JSONArray(cleanDirectIps))
                put("outboundTag", "direct")
            })
        }

        // 4. Block Ads (Lite-safe)
        if (traffic.blockAds) {
            val adDomains = if (hasFullGeoSite) {
                listOf("geosite:category-ads-all")
            } else {
                listOf(
                    "domain:doubleclick.net", "domain:googlesyndication.com", "domain:googleadservices.com",
                    "domain:admob.com", "domain:yektanet.com", "domain:tapsell.ir", "domain:adivery.com", "domain:sabavision.com"
                )
            }
            rules.put(JSONObject().apply {
                put("type", "field")
                put("domain", JSONArray(adDomains))
                put("outboundTag", "block")
            })
        }

        // 5. Block BitTorrent
        if (traffic.blockTorrent) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("protocol", JSONArray(listOf("bittorrent")))
                put("outboundTag", "block")
            })
        }

        // 6. Block QUIC (UDP 443) — Fixed auto mode! Blocks UDP 443 on H2/TCP transports so browsers don't stall
        val shouldBlockQuic = when (traffic.blockQuic) {
            "1" -> true
            "auto" -> (appCfg.activeEngine == "aether" && appCfg.transport == "h2") || appCfg.activeEngine == "xray" || appCfg.activeEngine == "patterniha"
            else -> false
        }
        if (shouldBlockQuic) {
            rules.put(JSONObject().apply {
                put("type", "field")
                put("network", "udp")
                put("port", "443")
                put("outboundTag", "block")
            })
        }

        // 7. Direct Game Sites
        if (traffic.routeGames) {
            val gDoms = traffic.gameDomains.filter { filterGeoSiteToken(it, hasGeoSite, hasFullGeoSite) }
            if (gDoms.isNotEmpty()) {
                rules.put(JSONObject().apply {
                    put("type", "field")
                    put("domain", JSONArray(gDoms))
                    put("outboundTag", "direct")
                })
            }
        }

        // 8. Iran Traffic Split
        if (traffic.routeIr) {
            val irDoms = mutableListOf("regexp:.*\\.ir$")
            if (hasGeoSite) irDoms.add(0, "geosite:ir")
            rules.put(JSONObject().apply {
                put("type", "field")
                put("domain", JSONArray(irDoms))
                put("outboundTag", "direct")
            })
            if (hasGeoIp) {
                rules.put(JSONObject().apply {
                    put("type", "field")
                    put("ip", JSONArray(listOf("geoip:ir")))
                    put("outboundTag", "direct")
                })
            }
        }

        // 9. Catch-all -> proxy
        rules.put(JSONObject().apply {
            put("type", "field")
            put("port", "0-65535")
            put("outboundTag", "proxy")
        })

        root.put("routing", JSONObject().apply {
            put("domainStrategy", "IPIfNonMatch")
            put("rules", rules)
        })

        return root.toString(2)
    }

    private fun filterGeoSiteToken(token: String, hasGeoSite: Boolean, hasFullGeoSite: Boolean): Boolean {
        if (token.startsWith("geosite:")) {
            val cat = token.removePrefix("geosite:").lowercase()
            return if (cat == "ir" || cat == "private") hasGeoSite else hasFullGeoSite
        }
        if (token.startsWith("ext:")) return hasFullGeoSite
        return true
    }

    private fun filterGeoIpToken(token: String, hasGeoIp: Boolean): Boolean {
        if (token.startsWith("geoip:") || token.startsWith("ext:")) return hasGeoIp
        return true
    }

    private fun socksBackendOutbound(port: Int): JSONObject {
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "socks")
            put("settings", JSONObject().apply {
                put("servers", JSONArray().apply {
                    put(JSONObject().apply {
                        put("address", "127.0.0.1")
                        put("port", port)
                    })
                })
            })
        }
    }

    fun parseXrayOutbound(rawLink: String): JSONObject? {
        val link = rawLink.trim().lines().firstOrNull { it.trim().isNotEmpty() }?.trim() ?: return null
        return try {
            when {
                link.startsWith("vless://", ignoreCase = true) -> parseVless(link)
                link.startsWith("trojan://", ignoreCase = true) -> parseTrojan(link)
                link.startsWith("vmess://", ignoreCase = true) -> parseVmess(link)
                link.startsWith("ss://", ignoreCase = true) -> parseShadowsocks(link)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseVless(link: String): JSONObject? {
        val uri = Uri.parse(link)
        val uuid = uri.userInfo ?: return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val security = uri.getQueryParameter("security") ?: "none"
        val type = uri.getQueryParameter("type") ?: "tcp"
        val sni = uri.getQueryParameter("sni") ?: host
        val fp = uri.getQueryParameter("fp") ?: "chrome"
        val flow = uri.getQueryParameter("flow") ?: ""
        val path = uri.getQueryParameter("path") ?: "/"
        val hostHeader = uri.getQueryParameter("host") ?: host
        val pbk = uri.getQueryParameter("pbk") ?: ""
        val sid = uri.getQueryParameter("sid") ?: ""
        val fm = uri.getQueryParameter("fm") ?: ""
        val cs = uri.getQueryParameter("cs") ?: ""
        val ech = uri.getQueryParameter("ech") ?: ""

        val user = JSONObject().apply {
            put("id", uuid)
            put("encryption", "none")
            if (flow.isNotEmpty()) put("flow", flow)
        }
        val vnext = JSONArray().put(JSONObject().apply {
            put("address", host)
            put("port", port)
            put("users", JSONArray().put(user))
        })
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "vless")
            put("settings", JSONObject().put("vnext", vnext))
            put("streamSettings", buildStreamSettings(type, security, sni, fp, path, hostHeader, pbk, sid, fm, cs, ech))
        }
    }

    private fun parseTrojan(link: String): JSONObject? {
        val uri = Uri.parse(link)
        val pass = uri.userInfo ?: return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val security = uri.getQueryParameter("security") ?: "tls"
        val type = uri.getQueryParameter("type") ?: "tcp"
        val sni = uri.getQueryParameter("sni") ?: host
        val fp = uri.getQueryParameter("fp") ?: "chrome"
        val path = uri.getQueryParameter("path") ?: "/"
        val hostHeader = uri.getQueryParameter("host") ?: host
        val pbk = uri.getQueryParameter("pbk") ?: ""
        val sid = uri.getQueryParameter("sid") ?: ""
        val fm = uri.getQueryParameter("fm") ?: ""
        val cs = uri.getQueryParameter("cs") ?: ""
        val ech = uri.getQueryParameter("ech") ?: ""

        val servers = JSONArray().put(JSONObject().apply {
            put("address", host)
            put("port", port)
            put("password", pass)
        })
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "trojan")
            put("settings", JSONObject().put("servers", servers))
            put("streamSettings", buildStreamSettings(type, security, sni, fp, path, hostHeader, pbk, sid, fm, cs, ech))
        }
    }

    private fun parseVmess(link: String): JSONObject? {
        val b64 = link.substring("vmess://".length).substringBefore("#").trim()
        val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        val j = JSONObject(decoded)
        val host = j.optString("add")
        val port = j.optInt("port", 443)
        val uuid = j.optString("id")
        if (host.isEmpty() || uuid.isEmpty()) return null
        val net = j.optString("net", "tcp")
        val tls = j.optString("tls", "none")
        val sni = j.optString("sni", host).ifEmpty { host }
        val path = j.optString("path", "/")
        val hostHeader = j.optString("host", host).ifEmpty { host }

        val user = JSONObject().apply {
            put("id", uuid)
            put("alterId", j.optInt("aid", 0))
            put("security", j.optString("scy", "auto"))
        }
        val vnext = JSONArray().put(JSONObject().apply {
            put("address", host)
            put("port", port)
            put("users", JSONArray().put(user))
        })
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "vmess")
            put("settings", JSONObject().put("vnext", vnext))
            put("streamSettings", buildStreamSettings(net, tls, sni, "chrome", path, hostHeader, "", "", "", "", ""))
        }
    }

    private fun parseShadowsocks(link: String): JSONObject? {
        val body = link.substring("ss://".length).substringBefore("#").substringBefore("?").trim()
        val decodedFull = if (!body.contains("@")) {
            String(Base64.decode(body, Base64.URL_SAFE or Base64.NO_WRAP or Base64.DEFAULT), Charsets.UTF_8)
        } else body
        val userPart = decodedFull.substringBeforeLast("@")
        val hostPart = decodedFull.substringAfterLast("@").trimEnd('/')
        val cred = if (userPart.contains(":")) userPart else {
            String(Base64.decode(userPart, Base64.URL_SAFE or Base64.NO_WRAP or Base64.DEFAULT), Charsets.UTF_8)
        }
        val method = cred.substringBefore(":")
        val password = cred.substringAfter(":")
        val host = hostPart.substringBeforeLast(":")
        val port = hostPart.substringAfterLast(":").toIntOrNull() ?: return null

        val servers = JSONArray().put(JSONObject().apply {
            put("address", host)
            put("port", port)
            put("method", method)
            put("password", password)
        })
        return JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "shadowsocks")
            put("settings", JSONObject().put("servers", servers))
        }
    }

    private fun buildStreamSettings(
        network: String, security: String, sni: String, fp: String,
        path: String, hostHeader: String, pbk: String, sid: String,
        fm: String = "", cs: String = "", ech: String = ""
    ): JSONObject {
        return JSONObject().apply {
            put("network", network)
            put("security", security)
            if (security == "tls") {
                put("tlsSettings", JSONObject().apply {
                    put("serverName", sni)
                    put("fingerprint", fp)
                    put("allowInsecure", false)
                    if (cs.isNotBlank()) put("cipherSuites", cs)
                    if (ech.isNotBlank()) put("echConfigList", ech)
                })
            } else if (security == "reality") {
                put("realitySettings", JSONObject().apply {
                    put("serverName", sni)
                    put("fingerprint", fp)
                    put("publicKey", pbk)
                    put("shortId", sid)
                })
            }
            when (network) {
                "ws" -> put("wsSettings", JSONObject().apply {
                    put("path", path)
                    put("headers", JSONObject().put("Host", hostHeader))
                })
                "grpc" -> put("grpcSettings", JSONObject().put("serviceName", path.trimStart('/')))
                "httpupgrade" -> put("httpupgradeSettings", JSONObject().apply {
                    put("path", path)
                    put("host", hostHeader)
                })
                "xhttp", "splithttp" -> put("xhttpSettings", JSONObject().apply {
                    put("path", path)
                    put("host", hostHeader)
                })
            }
            if (fm.trim().startsWith("{")) {
                try {
                    put("finalmask", JSONObject(fm.trim()))
                } catch (_: Throwable) {}
            }
        }
    }
}
