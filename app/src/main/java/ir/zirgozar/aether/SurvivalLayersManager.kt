package ir.zirgozar.aether

import java.net.URI

object SurvivalLayersManager {

    val OFFLINE_CLEAN_IPS = listOf(
        "162.159.198.231:443",
        "162.159.198.175:443",
        "162.159.192.11:443",
        "188.114.96.1:443",
        "188.114.97.2:443"
    )

    val DEFAULT_TOR_PT_BRIDGES = listOf(
        "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=stun:stun.l.google.com:19302,stun:stun.antisip.com:3478,stun:stun.bluesip.net:3478 utls-imitate=hellorandomizedalpn",
        "snowflake 192.0.2.4:80 8838024498816A039FCBBAB14E6F40A0843051FA fingerprint=8838024498816A039FCBBAB14E6F40A0843051FA url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=stun:stun.l.google.com:19302,stun:stun.antisip.com:3478 utls-imitate=hellorandomizedalpn"
    )

    fun extractHostOnly(endpoint: String): String {
        val clean = endpoint.trim()
        if (clean.startsWith("[")) {
            val end = clean.indexOf("]")
            if (end > 1) return clean.substring(1, end)
        }
        return clean.substringBefore(":").ifBlank { "162.159.198.231" }
    }

    /**
     * Injects a clean Cloudflare IP into a personal VLESS/Trojan Cloudflare Worker/Pages XHTTP link
     * while preserving the Worker domain as SNI and Host header.
     */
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
