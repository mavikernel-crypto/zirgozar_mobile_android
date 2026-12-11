package ir.zirgozar.aether

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

object SingBoxConfigBuilder {

    fun isSingBoxInput(raw: String): Boolean {
        val t = raw.trim()
        val low = t.lowercase()
        return low.startsWith("hy2://") ||
                low.startsWith("hysteria2://") ||
                low.startsWith("tuic://") ||
                low.startsWith("anytls://") ||
                low.startsWith("shadowtls://") ||
                low.startsWith("wireguard://") ||
                low.startsWith("wg://") ||
                (low.contains("[interface]") && low.contains("[peer]")) || (t.startsWith("{") && low.contains("\"outbounds\""))
    }

    fun buildConfig(rawInput: String, socksPort: Int): String? {
        val text = rawInput.trim()
        val low = text.lowercase()
        if (text.startsWith("{") && low.contains("\"outbounds\"")) {
            return try {
                val root = JSONObject(text)
                root.put("inbounds", JSONArray().put(JSONObject().apply {
                    put("type", "socks")
                    put("tag", "socks-in")
                    put("listen", "127.0.0.1")
                    put("listen_port", socksPort)
                }))
                root.toString(2)
            } catch (_: Throwable) { null }
        }
        val outbound = when {
            low.startsWith("hy2://") || low.startsWith("hysteria2://") -> parseHysteria2(text)
            low.startsWith("tuic://") -> parseTuic(text)
            low.startsWith("anytls://") -> parseAnyTls(text)
            low.startsWith("shadowtls://") -> parseShadowTls(text)
            low.startsWith("wireguard://") || low.startsWith("wg://") -> parseWireGuardUri(text)
            low.contains("[interface]") && low.contains("[peer]") -> parseWireGuardConf(text)
            else -> null
        } ?: return null

        val root = JSONObject().apply {
            put("log", JSONObject().put("level", "warn"))
            put("inbounds", JSONArray().put(JSONObject().apply {
                put("type", "socks")
                put("tag", "socks-in")
                put("listen", "127.0.0.1")
                put("listen_port", socksPort)
            }))
            put("outbounds", JSONArray().apply {
                put(outbound)
                put(JSONObject().put("type", "direct").put("tag", "direct"))
            })
        }
        return root.toString(2)
    }

    private fun parseHysteria2(link: String): JSONObject? {
        val normalized = link.replaceFirst("hy2://", "hysteria2://", ignoreCase = true)
        val uri = Uri.parse(normalized)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val password = uri.userInfo?.let { Uri.decode(it) } ?: ""
        val sni = uri.getQueryParameter("sni") ?: host
        val insecure = (uri.getQueryParameter("insecure") ?: "0") in listOf("1", "true")
        val obfs = uri.getQueryParameter("obfs") ?: ""
        val obfsPass = uri.getQueryParameter("obfs-password") ?: ""

        return JSONObject().apply {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            if (obfs.equals("salamander", ignoreCase = true) && obfsPass.isNotEmpty()) {
                put("obfs", JSONObject().apply {
                    put("type", "salamander")
                    put("password", obfsPass)
                })
            }
            put("tls", JSONObject().apply {
                put("enabled", true)
                put("server_name", sni)
                put("insecure", insecure)
            })
        }
    }

    private fun parseTuic(link: String): JSONObject? {
        val uri = Uri.parse(link)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val userInfo = uri.userInfo ?: ""
        val uuid = Uri.decode(userInfo.substringBefore(":"))
        val pass = Uri.decode(userInfo.substringAfter(":", ""))
        val sni = uri.getQueryParameter("sni") ?: host
        val cc = uri.getQueryParameter("congestion_control") ?: "bbr"
        val alpn = uri.getQueryParameter("alpn") ?: "h3"
        val insecure = (uri.getQueryParameter("allow_insecure") ?: uri.getQueryParameter("insecure") ?: "0") in listOf("1", "true")

        return JSONObject().apply {
            put("type", "tuic")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("password", pass)
            put("congestion_control", cc)
            put("tls", JSONObject().apply {
                put("enabled", true)
                put("server_name", sni)
                put("insecure", insecure)
                put("alpn", JSONArray(alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            })
        }
    }

    private fun parseWireGuardUri(link: String): JSONObject? {
        val normalized = link.replaceFirst("wg://", "wireguard://", ignoreCase = true)
        val uri = Uri.parse(normalized)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 51820
        val privateKey = uri.userInfo?.let { Uri.decode(it) } ?: return null
        val publicKey = uri.getQueryParameter("publickey") ?: uri.getQueryParameter("public_key") ?: return null
        val addressRaw = uri.getQueryParameter("address") ?: "172.16.0.2/32"
        val mtu = uri.getQueryParameter("mtu")?.toIntOrNull() ?: 1280
        val reservedRaw = uri.getQueryParameter("reserved") ?: ""

        val localAddrs = addressRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return buildWireGuardOutbound(host, port, privateKey, publicKey, localAddrs, mtu, reservedRaw, "")
    }

    private fun parseWireGuardConf(confText: String): JSONObject? {
        var privateKey = ""
        var publicKey = ""
        var preSharedKey = ""
        var endpoint = ""
        var addressRaw = "172.16.0.2/32"
        var mtu = 1280
        var reservedRaw = ""
        var awgJc = 0

        for (rawLine in confText.lines()) {
            val line = rawLine.substringBefore("#").trim()
            if (line.isEmpty() || line.startsWith("[")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim().lowercase()
            val v = line.substring(eq + 1).trim()
            when (k) {
                "privatekey" -> privateKey = v
                "publickey" -> publicKey = v
                "presharedkey" -> preSharedKey = v
                "endpoint" -> endpoint = v
                "address" -> addressRaw = v
                "mtu" -> mtu = v.toIntOrNull() ?: 1280
                "reserved" -> reservedRaw = v
                "jc" -> awgJc = v.toIntOrNull() ?: 0
            }
        }
        if (privateKey.isBlank() || publicKey.isBlank() || endpoint.isBlank()) return null

        val host: String
        val port: Int
        if (endpoint.startsWith("[")) {
            host = endpoint.substringAfter("[").substringBefore("]")
            port = endpoint.substringAfter("]:", "51820").toIntOrNull() ?: 51820
        } else {
            host = endpoint.substringBeforeLast(":")
            port = endpoint.substringAfterLast(":", "51820").toIntOrNull() ?: 51820
        }
        val localAddrs = addressRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val out = buildWireGuardOutbound(host, port, privateKey, publicKey, localAddrs, mtu, reservedRaw, preSharedKey)
        if (awgJc > 0) VpnStateStore.appendLog("[AmneziaWG] کانفیگ AmneziaWG شناسایی شد (Jc=$awgJc).")
        return out
    }

    private fun buildWireGuardOutbound(
        host: String,
        port: Int,
        privateKey: String,
        publicKey: String,
        localAddrs: List<String>,
        mtu: Int,
        reservedRaw: String,
        presharedKey: String
    ): JSONObject {
        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("local_address", JSONArray(localAddrs))
            put("private_key", privateKey)
            put("peer_public_key", publicKey)
            if (presharedKey.isNotBlank()) put("pre_shared_key", presharedKey)
            put("mtu", mtu)
            if (reservedRaw.isNotBlank()) {
                val nums = reservedRaw.split(",").mapNotNull { it.trim().toIntOrNull() }
                if (nums.size == 3) put("reserved", JSONArray(nums))
            }
        }
    }

    private fun parseAnyTls(raw: String): JSONObject? {
        return try {
            val uri = Uri.parse(raw)
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else 443
            val password = Uri.decode(uri.userInfo ?: "")
            val sni = uri.getQueryParameter("sni") ?: uri.getQueryParameter("peer") ?: host
            val insecure = uri.getQueryParameter("insecure") in listOf("1", "true")
            JSONObject().apply {
                put("type", "anytls")
                put("tag", "proxy")
                put("server", host)
                put("server_port", port)
                put("password", password)
                put("tls", JSONObject().apply {
                    put("enabled", true)
                    put("server_name", sni)
                    put("insecure", insecure)
                })
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseShadowTls(raw: String): JSONObject? {
        return try {
            val uri = Uri.parse(raw)
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else 443
            val password = Uri.decode(uri.userInfo ?: "")
            val sni = uri.getQueryParameter("sni") ?: uri.getQueryParameter("host") ?: "cloudflare.com"
            val version = uri.getQueryParameter("version")?.toIntOrNull() ?: 3
            JSONObject().apply {
                put("type", "shadowtls")
                put("tag", "proxy")
                put("server", host)
                put("server_port", port)
                put("version", version)
                put("password", password)
                put("tls", JSONObject().apply {
                    put("enabled", true)
                    put("server_name", sni)
                })
            }
        } catch (_: Throwable) {
            null
        }
    }
}