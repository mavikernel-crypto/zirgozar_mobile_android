package ir.zirgozar.aether

object SurvivalLayersManager {

    // TCP/443 Clean IPs exclusively for MASQUE HTTP/2 (excludes 162.159.192.x / 195.x UDP ranges)
    val OFFLINE_CLEAN_IPS = listOf(
        "162.159.198.231:443",
        "162.159.198.175:443",
        "162.159.198.227:443",
        "162.159.198.2:443",
        "162.159.199.2:443"
    )

    // Dedicated UDP endpoints & alternate ports for pure Cloudflare WARP WireGuard
    val OFFLINE_WG_UDP_ENDPOINTS = listOf(
        "162.159.192.11:894",
        "162.159.192.11:2408",
        "162.159.192.1:500",
        "162.159.195.1:1701",
        "162.159.192.2:4500",
        "162.159.195.2:987"
    )

    val ALTERNATE_WG_PORTS = listOf(
        894, 2408, 500, 1701, 4500, 987, 854, 864, 908, 942, 1070, 2371, 4198, 7156, 8854
    )

    val DEFAULT_TOR_PT_BRIDGES = emptyList<String>()

    fun isWireGuardRange(endpoint: String): Boolean {
        val h = extractHostOnly(endpoint)
        return h.startsWith("162.159.192.") || h.startsWith("162.159.195.")
    }

    fun extractHostOnly(endpoint: String): String {
        val clean = endpoint.trim()
        if (clean.startsWith("[")) {
            val end = clean.indexOf("]")
            if (end > 1) return clean.substring(1, end)
        }
        return clean.substringBefore(":").ifBlank { "162.159.198.231" }
    }

    fun injectCleanIpIntoWorkerLink(rawLink: String, cleanEndpoint: String): String {
        val link = rawLink.trim()
        if (!link.startsWith("vless://", ignoreCase = true) && !link.startsWith("trojan://", ignoreCase = true)) {
            return link
        }
        return try {
            val cleanIp = extractHostOnly(cleanEndpoint)
            val hashIdx = link.indexOf('#')
            val frag = if (hashIdx >= 0) link.substring(hashIdx) else "#Soomali-Worker-XHTTP"
            val withoutFrag = if (hashIdx >= 0) link.substring(0, hashIdx) else link

            val schemeEnd = withoutFrag.indexOf("://") + 3
            val scheme = withoutFrag.substring(0, schemeEnd)
            val rest = withoutFrag.substring(schemeEnd)

            val atIdx = rest.indexOf('@')
            if (atIdx <= 0) return link
            val userInfo = rest.substring(0, atIdx)
            val afterAt = rest.substring(atIdx + 1)

            val qIdx = afterAt.indexOf('?')
            val hostPort = if (qIdx >= 0) afterAt.substring(0, qIdx) else afterAt
            val queryStr = if (qIdx >= 0) afterAt.substring(qIdx + 1) else ""

            val origHost = hostPort.substringBefore(":")
            val port = if (hostPort.contains(":")) hostPort.substringAfter(":").ifBlank { "443" } else "443"

            val params = LinkedHashMap<String, String>()
            if (queryStr.isNotBlank()) {
                for (pair in queryStr.split("&")) {
                    if (pair.isBlank()) continue
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        params[pair.substring(0, eq)] = pair.substring(eq + 1)
                    } else {
                        params[pair] = ""
                    }
                }
            }
            if (params["security"].isNullOrBlank()) params["security"] = "tls"
            if (params["type"].isNullOrBlank()) params["type"] = "xhttp"
            if (params["sni"].isNullOrBlank() && origHost.isNotBlank()) params["sni"] = origHost
            if (params["host"].isNullOrBlank() && origHost.isNotBlank()) params["host"] = origHost
            if (params["path"].isNullOrBlank()) params["path"] = "/"

            val rebuiltQuery = params.entries.joinToString("&") { (k, v) -> "$k=$v" }
            "$scheme$userInfo@$cleanIp:$port?$rebuiltQuery$frag"
        } catch (_: Throwable) {
            link
        }
    }
}
