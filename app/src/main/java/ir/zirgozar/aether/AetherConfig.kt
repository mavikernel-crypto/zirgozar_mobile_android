package ir.zirgozar.aether

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File

data class AetherConfig(
    val activeEngine: String = "aether",
    val customNodeLink: String = "",
    val selectedNodeLabel: String = "",
    val mihomoConfig: String = "",
    val protocol: String = "masque",
    val transport: String = "h2",
    val scan: String = "balanced",
    val ip: String = "both",
    val noize: String = "firewall",
    val fragment: Boolean = false,
    val quickReconnect: Boolean = true,
    val ech: Boolean = false,
    val fingerprint: String = "firefox",
    val peer: String = "162.159.198.231:443",
    val innerPeer: String = "",
    val sni: String = "chatgpt.com",
    val remark: String = "111111",
    val psiphon: String = "chain",            // off, chain, reverse, only
    val psiphonMode: String = "direct",       // auto, direct, cdn
    val region: String = "DE",                // DE, NL, US, GB, AT, FR, CH, SE, CA, SG, JP, ""
    val tor: String = "off",                  // off, chain, reverse, only
    val allowLan: Boolean = false,
    val lanUser: String = "",
    val lanPass: String = "",
    val autoFailover: Boolean = true,
    val ipv6Protect: Boolean = true,
    val autoUpdate24h: Boolean = true,
    val githubRepo: String = "aminjamalibme-pixel/zirgozar-mobile",
    val perfProfile: String = "low",
    val privacyShield: Boolean = false,
    val chainMode: String = "off"
) {
    fun toJson(): String {
        return JSONObject().apply {
            put("activeEngine", activeEngine)
            put("customNodeLink", customNodeLink)
            put("selectedNodeLabel", selectedNodeLabel)
            put("mihomoConfig", mihomoConfig)
            put("protocol", protocol)
            put("transport", transport)
            put("scan", scan)
            put("ip", ip)
            put("noize", noize)
            put("fragment", fragment)
            put("quickReconnect", quickReconnect)
            put("ech", ech)
            put("fingerprint", fingerprint)
            put("peer", peer)
            put("innerPeer", innerPeer)
            put("sni", sni)
            put("remark", remark)
            put("psiphon", psiphon)
            put("psiphonMode", psiphonMode)
            put("region", region)
            put("tor", tor)
            put("allowLan", allowLan)
            put("lanUser", lanUser)
            put("lanPass", lanPass)
            put("autoFailover", autoFailover)
            put("ipv6Protect", ipv6Protect)
            put("autoUpdate24h", autoUpdate24h)
            put("githubRepo", githubRepo)
            put("perfProfile", perfProfile)
            put("privacyShield", privacyShield)
            put("chainMode", chainMode)
            put("shareLink", toShareLink())
        }.toString()
    }

    fun toShareLink(): String {
        val sb = StringBuilder("aether://")
        if (peer.isNotBlank() && (protocol == "masque" || protocol == "wg")) sb.append(peer.trim())
        sb.append("?protocol=").append(Uri.encode(protocol))
        sb.append("&scan=").append(Uri.encode(scan))
        sb.append("&ip=").append(Uri.encode(ip))
        sb.append("&transport=").append(Uri.encode(transport))
        if (sni.isNotBlank()) sb.append("&sni=").append(Uri.encode(sni.trim()))
        if (fingerprint.isNotBlank() && fingerprint != "chrome") sb.append("&fingerprint=").append(Uri.encode(fingerprint))
        if (noize.isNotBlank() && noize != "firewall") sb.append("&noize=").append(Uri.encode(noize))
        if (psiphon.isNotBlank() && psiphon != "off") {
            sb.append("&psiphon=").append(Uri.encode(psiphon))
            if (psiphonMode.isNotBlank()) sb.append("&psiphon_mode=").append(Uri.encode(psiphonMode))
            if (region.isNotBlank()) sb.append("&region=").append(Uri.encode(region.trim().uppercase()))
        }
        if (tor.isNotBlank() && tor != "off") {
            sb.append("&tor=").append(Uri.encode(tor))
        }
        if (fragment) sb.append("&fragment=1")
        if (ech) sb.append("&ech=1")
        if (peer.isNotBlank() && protocol !in listOf("masque", "wg")) sb.append("&outer=").append(Uri.encode(peer.trim()))
        if (innerPeer.isNotBlank()) sb.append("&inner=").append(Uri.encode(innerPeer.trim()))
        sb.append("#").append(Uri.encode(remark.ifBlank { "111111" }))
        return sb.toString()
    }

    fun buildAetherCommand(
        aetherBin: File,
        stateDir: File,
        socksPort: Int,
        forceScanOnly: Boolean = false,
        upstreamSocksPort: Int = 0,
        psiphonBin: File? = null,
        lyrebirdBin: File? = null
    ): List<String> {
        val auxPort = socksPort + 2
        val effPsiphon = if (forceScanOnly) "off" else psiphon.lowercase()
        val effTor = if (forceScanOnly) "off" else tor.lowercase()

        // Match Zirgozar 5.9.19-r2 bind logic: if Psiphon or Tor is in chain mode, it owns socksPort and WARP binds auxPort
        val mainBind = if (effPsiphon == "chain" || effTor == "chain") "127.0.0.1:$auxPort" else "127.0.0.1:$socksPort"
        val carrierBind = if ((effTor == "chain" && effPsiphon == "reverse") || (effTor == "reverse" && effPsiphon == "chain")) {
            "127.0.0.1:0"
        } else {
            "127.0.0.1:$auxPort"
        }

        val cmd = mutableListOf(
            aetherBin.absolutePath,
            "--config", File(stateDir, "identity.toml").absolutePath,
            "--masque-config", File(stateDir, "aether-masque.toml").absolutePath,
            "--wg-config", File(stateDir, "aether-wg.toml").absolutePath,
            "--bind", mainBind,
            "--scan", scan,
            "--ip", if (ip in listOf("v4", "v6", "both")) ip else "both",
            "--perf", if (perfProfile in listOf("low", "medium", "high")) perfProfile else "low"
        )

        when (protocol) {
            "wg", "masque", "mim" -> { cmd.add("--protocol"); cmd.add(protocol) }
            "wg-over-masque" -> { cmd.add("--protocol"); cmd.add("gool") }
            "gool" -> cmd.add("--gool-classic")
            else -> { cmd.add("--protocol"); cmd.add("masque") }
        }
        if (protocol in listOf("masque", "wg-over-masque", "mim")) {
            if (transport == "h2") cmd.add("--h2") else cmd.add("--h3")
        }
        val validNoize = when (protocol) {
            "wg", "gool" -> if (noize in listOf("light", "balanced", "aggressive", "off")) noize else "balanced"
            else -> if (noize in listOf("firewall", "gfw", "off")) noize else "firewall"
        }
        cmd.add("--noize"); cmd.add(validNoize)
        if (fragment) cmd.add("--fragment")
        if (ech) { cmd.add("--ech"); cmd.add("auto"); cmd.add("--ech-dns"); cmd.add("udp://8.8.8.8") }
        if (quickReconnect && !forceScanOnly) cmd.add("--quick-reconnect") else cmd.add("--no-quick-reconnect")
        if (sni.isNotBlank() && protocol in listOf("masque", "wg-over-masque", "mim")) {
            cmd.add("--masque-sni"); cmd.add(sni.trim())
        }
        val ciphers = when (fingerprint) {
            "semi-python" -> "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA:ECDHE-ECDSA-AES128-SHA256:ECDHE-RSA-AES128-SHA256"
            "firefox" -> "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-RSA-AES128-SHA:ECDHE-RSA-AES256-SHA:AES128-GCM-SHA256:AES256-GCM-SHA384:AES128-SHA:AES256-SHA"
            "go" -> "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES128-SHA:ECDHE-RSA-AES128-SHA:ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA"
            else -> ""
        }
        if (ciphers.isNotEmpty()) { cmd.add("--tls-ciphers"); cmd.add(ciphers); cmd.add("--disable-grease") }

        // Psiphon integration (Zirgozar 5.9.19-r2 spec)
        when (effPsiphon) {
            "chain" -> {
                cmd.add("--psiphon")
                cmd.add("--psiphon-bind"); cmd.add("127.0.0.1:$socksPort")
            }
            "reverse" -> {
                cmd.add("--psiphon-reverse")
                cmd.add("--psiphon-bind"); cmd.add(carrierBind)
            }
            "only" -> {
                cmd.add("--psiphon-only")
            }
        }
        if (effPsiphon != "off") {
            if (psiphonMode in listOf("auto", "direct", "cdn")) {
                cmd.add("--psiphon-mode"); cmd.add(psiphonMode)
            }
            if (region.isNotBlank()) {
                cmd.add("--psiphon-region"); cmd.add(region.trim().uppercase())
            }
            val psiDataDir = File(stateDir, "psiphon_data").apply { mkdirs() }
            cmd.add("--psiphon-dir"); cmd.add(psiDataDir.absolutePath)
            if (psiphonBin != null && psiphonBin.exists()) {
                cmd.add("--psiphon-bin"); cmd.add(psiphonBin.absolutePath)
            }
        }

        // Tor integration (Zirgozar 5.9.19-r2 spec)
        when (effTor) {
            "chain" -> {
                cmd.add("--tor")
                cmd.add("--tor-bind"); cmd.add("127.0.0.1:$socksPort")
            }
            "reverse" -> {
                cmd.add("--tor-reverse")
                cmd.add("--tor-bind"); cmd.add(carrierBind)
            }
            "only" -> {
                cmd.add("--tor-only")
            }
        }
        if (effTor != "off" && lyrebirdBin != null && lyrebirdBin.exists()) {
            cmd.add("--tor-pt"); cmd.add(lyrebirdBin.absolutePath)
        }

        if (!forceScanOnly && peer.isNotBlank()) {
            when (protocol) {
                "gool" -> { cmd.add("--wiw-outer"); cmd.add(peer) }
                "mim" -> { cmd.add("--mim-outer"); cmd.add(peer) }
                else -> { cmd.add("--peer"); cmd.add(peer) }
            }
        }
        if (!forceScanOnly && innerPeer.isNotBlank()) {
            when (protocol) {
                "wg-over-masque" -> { cmd.add("--gool-peer"); cmd.add(innerPeer) }
                "gool" -> { cmd.add("--wiw-inner"); cmd.add(innerPeer) }
                "mim" -> { cmd.add("--mim-inner"); cmd.add(innerPeer) }
            }
        }
        if (upstreamSocksPort > 0) {
            cmd.add("--upstream")
            cmd.add("socks5://127.0.0.1:$upstreamSocksPort")
        }
        return cmd
    }

    companion object {
        private const val PREFS = "zirgozar_mobile_prefs_v10_2"
        const val DEFAULT_ZIRGOZAR_LINK =
            "aether://162.159.198.231:443?protocol=masque&scan=balanced&ip=both&transport=h2&sni=chatgpt.com&psiphon=chain&psiphon_mode=direct&region=DE#111111"

        fun load(context: Context): AetherConfig {
            val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AetherConfig(
                activeEngine = sp.getString("activeEngine", "aether") ?: "aether",
                customNodeLink = sp.getString("customNodeLink", "") ?: "",
                selectedNodeLabel = sp.getString("selectedNodeLabel", "") ?: "",
                mihomoConfig = sp.getString("mihomoConfig", "") ?: "",
                protocol = sp.getString("protocol", "masque") ?: "masque",
                transport = sp.getString("transport", "h2") ?: "h2",
                scan = sp.getString("scan", "balanced") ?: "balanced",
                ip = sp.getString("ip", "both") ?: "both",
                noize = sp.getString("noize", "firewall") ?: "firewall",
                fragment = sp.getBoolean("fragment", false),
                quickReconnect = sp.getBoolean("quickReconnect", true),
                ech = sp.getBoolean("ech", false),
                fingerprint = sp.getString("fingerprint", "firefox") ?: "firefox",
                peer = sp.getString("peer", "162.159.198.231:443") ?: "162.159.198.231:443",
                innerPeer = sp.getString("innerPeer", "") ?: "",
                sni = sp.getString("sni", "chatgpt.com") ?: "chatgpt.com",
                remark = sp.getString("remark", "111111") ?: "111111",
                psiphon = sp.getString("psiphon", "chain") ?: "chain",
                psiphonMode = sp.getString("psiphonMode", "direct") ?: "direct",
                region = sp.getString("region", "DE") ?: "DE",
                tor = sp.getString("tor", "off") ?: "off",
                allowLan = sp.getBoolean("allowLan", false),
                lanUser = sp.getString("lanUser", "") ?: "",
                lanPass = sp.getString("lanPass", "") ?: "",
                autoFailover = sp.getBoolean("autoFailover", true),
                ipv6Protect = sp.getBoolean("ipv6Protect", true),
                autoUpdate24h = sp.getBoolean("autoUpdate24h", true),
                githubRepo = sp.getString("githubRepo", "aminjamalibme-pixel/zirgozar-mobile") ?: "aminjamalibme-pixel/zirgozar-mobile",
                perfProfile = sp.getString("perfProfile", "low") ?: "low",
                privacyShield = sp.getBoolean("privacyShield", false),
                chainMode = sp.getString("chainMode", "off") ?: "off"
            )
        }

        fun save(context: Context, cfg: AetherConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("activeEngine", cfg.activeEngine)
                .putString("customNodeLink", cfg.customNodeLink)
                .putString("selectedNodeLabel", cfg.selectedNodeLabel)
                .putString("mihomoConfig", cfg.mihomoConfig)
                .putString("protocol", cfg.protocol)
                .putString("transport", cfg.transport)
                .putString("scan", cfg.scan)
                .putString("ip", cfg.ip)
                .putString("noize", cfg.noize)
                .putBoolean("fragment", cfg.fragment)
                .putBoolean("quickReconnect", cfg.quickReconnect)
                .putBoolean("ech", cfg.ech)
                .putString("fingerprint", cfg.fingerprint)
                .putString("peer", cfg.peer)
                .putString("innerPeer", cfg.innerPeer)
                .putString("sni", cfg.sni)
                .putString("remark", cfg.remark)
                .putString("psiphon", cfg.psiphon)
                .putString("psiphonMode", cfg.psiphonMode)
                .putString("region", cfg.region)
                .putString("tor", cfg.tor)
                .putBoolean("allowLan", cfg.allowLan)
                .putString("lanUser", cfg.lanUser)
                .putString("lanPass", cfg.lanPass)
                .putBoolean("autoFailover", cfg.autoFailover)
                .putBoolean("ipv6Protect", cfg.ipv6Protect)
                .putBoolean("autoUpdate24h", cfg.autoUpdate24h)
                .putString("githubRepo", cfg.githubRepo)
                .putString("perfProfile", cfg.perfProfile)
                .putBoolean("privacyShield", cfg.privacyShield)
                .putString("chainMode", cfg.chainMode)
                .apply()
        }

        fun fromJson(raw: String): AetherConfig {
            val j = JSONObject(raw)
            return AetherConfig(
                activeEngine = j.optString("activeEngine", "aether"),
                customNodeLink = j.optString("customNodeLink", "").trim(),
                selectedNodeLabel = j.optString("selectedNodeLabel", "").trim(),
                mihomoConfig = j.optString("mihomoConfig", ""),
                protocol = j.optString("protocol", "masque"),
                transport = j.optString("transport", "h2"),
                scan = j.optString("scan", "balanced"),
                ip = j.optString("ip", "both"),
                noize = j.optString("noize", "firewall"),
                fragment = j.optBoolean("fragment", false),
                quickReconnect = j.optBoolean("quickReconnect", true),
                ech = j.optBoolean("ech", false),
                fingerprint = j.optString("fingerprint", "firefox"),
                peer = j.optString("peer", "").trim(),
                innerPeer = j.optString("innerPeer", "").trim(),
                sni = j.optString("sni", "chatgpt.com").trim().ifEmpty { "chatgpt.com" },
                remark = j.optString("remark", "111111").trim().ifEmpty { "111111" },
                psiphon = j.optString("psiphon", "chain").trim().ifEmpty { "off" },
                psiphonMode = j.optString("psiphonMode", "direct").trim().ifEmpty { "direct" },
                region = j.optString("region", "DE").trim().uppercase(),
                tor = j.optString("tor", "off").trim().ifEmpty { "off" },
                allowLan = j.optBoolean("allowLan", false),
                lanUser = j.optString("lanUser", "").trim(),
                lanPass = j.optString("lanPass", "").trim(),
                autoFailover = j.optBoolean("autoFailover", true),
                ipv6Protect = j.optBoolean("ipv6Protect", true),
                autoUpdate24h = j.optBoolean("autoUpdate24h", true),
                githubRepo = j.optString("githubRepo", "aminjamalibme-pixel/zirgozar-mobile").trim().ifEmpty { "aminjamalibme-pixel/zirgozar-mobile" },
                perfProfile = j.optString("perfProfile", "low"),
                privacyShield = j.optBoolean("privacyShield", false),
                chainMode = j.optString("chainMode", "off")
            )
        }

        fun parseAetherUri(link: String, existing: AetherConfig? = null): AetherConfig? {
            val trimmed = link.trim()
            if (!trimmed.startsWith("aether://", ignoreCase = true)) return null
            val rawRemark = if (trimmed.contains("#")) Uri.decode(trimmed.substringAfter("#")).trim() else ""
            val withoutScheme = trimmed.substring("aether://".length).substringBefore("#")
            val hostPart = withoutScheme.substringBefore("?").trim().trimEnd('/')
            val queryPart = if (withoutScheme.contains("?")) withoutScheme.substringAfter("?") else ""
            val uri = Uri.parse("https://aether.local/?$queryPart")
            val proto = uri.getQueryParameter("protocol") ?: "masque"
            val transport = uri.getQueryParameter("transport") ?: "h2"
            val scan = uri.getQueryParameter("scan") ?: "balanced"
            val ip = uri.getQueryParameter("ip") ?: "both"
            val defaultNoize = if (proto in listOf("wg", "gool")) "balanced" else "firewall"
            val noize = uri.getQueryParameter("noize") ?: defaultNoize
            val fragment = (uri.getQueryParameter("fragment") ?: "0") in listOf("1", "true", "yes")
            val quick = (uri.getQueryParameter("quick_reconnect") ?: "1") !in listOf("0", "false", "no")
            val ech = (uri.getQueryParameter("ech") ?: "0") in listOf("1", "true", "yes", "auto")
            val fingerprint = uri.getQueryParameter("fingerprint") ?: "firefox"
            val psiphon = uri.getQueryParameter("psiphon") ?: "off"
            val psiphonMode = uri.getQueryParameter("psiphon_mode") ?: "direct"
            val region = (uri.getQueryParameter("region") ?: uri.getQueryParameter("psiphon_region") ?: "").uppercase()
            val tor = uri.getQueryParameter("tor") ?: "off"
            val peer = hostPart.ifEmpty {
                uri.getQueryParameter("endpoint") ?: uri.getQueryParameter("outer") ?: uri.getQueryParameter("peer") ?: ""
            }
            val inner = uri.getQueryParameter("inner") ?: ""
            val sni = uri.getQueryParameter("sni") ?: "chatgpt.com"
            return (existing ?: AetherConfig()).copy(
                activeEngine = "aether",
                protocol = proto,
                transport = transport,
                scan = scan,
                ip = ip,
                noize = noize,
                fragment = fragment,
                quickReconnect = quick,
                ech = ech,
                fingerprint = fingerprint,
                peer = peer,
                innerPeer = inner,
                sni = sni,
                psiphon = psiphon,
                psiphonMode = psiphonMode,
                region = region,
                tor = tor,
                remark = rawRemark.ifEmpty { existing?.remark ?: "111111" }
            )
        }
    }
}
