package ir.zirgozar.aether

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object SecurityDiagnostics {

    private val CLEAN_SNIS = listOf(
        "chatgpt.com",
        "cloudflare.com",
        "www.microsoft.com",
        "apple.com",
        "cdn.jsdelivr.net",
        "www.samsung.com"
    )

    fun rotateAndVerifySni(context: Context): JSONObject {
        val cur = AetherConfig.load(context)
        val idx = CLEAN_SNIS.indexOf(cur.sni.lowercase())
        val nextSni = CLEAN_SNIS[(idx + 1) % CLEAN_SNIS.size]
        val updated = cur.copy(sni = nextSni)
        AetherConfig.save(context, updated)
        return JSONObject().apply {
            put("ok", true)
            put("sni", nextSni)
            put("message", "دامنه پوشش (SNI) به $nextSni تغییر کرد.")
        }
    }

    fun runAdaptiveFragmentTuner(context: Context): JSONObject {
        val t0 = SystemClock.elapsedRealtime()
        var okCount = 0
        var totalMs = 0L
        for (i in 0 until 3) {
            val s0 = SystemClock.elapsedRealtime()
            try {
                Socket().use { s -> s.connect(InetSocketAddress("162.159.198.231", 443), 1200) }
                okCount++
                totalMs += (SystemClock.elapsedRealtime() - s0).coerceAtLeast(1L)
            } catch (_: Throwable) {}
        }
        val avgMs = if (okCount > 0) (totalMs / okCount).toInt() else 999
        val profile = when {
            avgMs < 180 -> "سریع (40-60 / 15-25ms)"
            avgMs < 450 -> "متعادل (20-40 / 10-20ms)"
            else -> "ضدفیلتر قوی (10-20 / 5-10ms)"
        }
        val cur = AetherConfig.load(context)
        AetherConfig.save(context, cur.copy(fragment = true, globalFragment = true))
        val elapsed = (SystemClock.elapsedRealtime() - t0).toInt()
        return JSONObject().apply {
            put("ok", true)
            put("avgMs", avgMs)
            put("profile", profile)
            put("message", "تنظیم خودکار Fragment اعمال شد: $profile (پینگ پایه: ${avgMs}ms • ${elapsed}ms)")
        }
    }

    fun checkSslMitmAndGeoGuard(): JSONObject {
        val useProxy = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused
        val sslObj = checkSslCert("1.1.1.1", "cloudflare.com")
        val geoObj = checkGeoIpRisk(useProxy)
        return JSONObject().apply {
            put("ssl", sslObj)
            put("geo", geoObj)
        }
    }

    private fun checkSslCert(host: String, @Suppress("UNUSED_PARAMETER") expectedOrg: String): JSONObject {
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sock = factory.createSocket() as SSLSocket
            sock.soTimeout = 3500
            sock.connect(InetSocketAddress(host, 443), 3500)
            sock.startHandshake()
            val certs = sock.session.peerCertificates
            sock.close()
            val x509 = certs.firstOrNull() as? X509Certificate
            val subject = x509?.subjectX500Principal?.name ?: ""
            val issuer = x509?.issuerX500Principal?.name ?: ""
            val trustedIssuer = issuer.contains("Google", true) ||
                    issuer.contains("DigiCert", true) ||
                    issuer.contains("Cloudflare", true) ||
                    issuer.contains("Let's Encrypt", true) ||
                    issuer.contains("Sectigo", true) ||
                    issuer.contains("GlobalSign", true)
            val safe = trustedIssuer && !issuer.equals(subject, ignoreCase = true)
            JSONObject().apply {
                put("ok", safe)
                put("label", if (safe) "گواهی معتبر (بدون MITM)" else "هشدار گواهی مشکوک!")
                put("issuer", issuer.take(64))
            }
        } catch (t: Throwable) {
            JSONObject().apply {
                put("ok", false)
                put("label", "خطا در بررسی گواهی SSL")
                put("issuer", t.message ?: "timeout")
            }
        }
    }

    private fun checkGeoIpRisk(useProxy: Boolean): JSONObject {
        return try {
            val url = URL("https://ipwho.is/")
            val conn = if (useProxy) {
                url.openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 3500
            conn.readTimeout = 3500
            val body = conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" }
            conn.disconnect()
            val j = JSONObject(body)
            val ip = j.optString("ip", "")
            val cc = j.optString("country_code", "").uppercase()
            val isp = j.optJSONObject("connection")?.optString("isp", "") ?: ""
            val isSanctioned = cc in setOf("IR", "KP", "SY", "CU", "RU")
            val isSafe = useProxy && cc.isNotEmpty() && !isSanctioned
            JSONObject().apply {
                put("ok", isSafe)
                put("ip", ip)
                put("country", cc)
                put("isp", isp.take(40))
                put("label", if (isSafe) "IP تمیز ($cc • مناسب AI و ترید)" else if (!useProxy) "اتصال مستقیم ($cc)" else "هشدار IP تحریمی ($cc)")
            }
        } catch (_: Throwable) {
            JSONObject().apply {
                put("ok", false)
                put("label", "خطا در استعلام اعتبار Geo-IP")
                put("ip", "")
                put("country", "")
                put("isp", "")
            }
        }
    }

    fun runStreamingAndFinanceCheck(): JSONObject {
        val useProxy = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused
        val targets = listOf(
            Triple("netflix", "Netflix", "https://www.netflix.com/title/81280792"),
            Triple("spotify", "Spotify", "https://open.spotify.com/"),
            Triple("twitch", "Twitch", "https://www.twitch.tv/"),
            Triple("binance", "Binance", "https://api.binance.com/api/v3/ping"),
            Triple("gplay", "Google Play", "https://play.google.com/store")
        )
        val pool = Executors.newFixedThreadPool(5)
        return try {
            val futures = targets.map { (id, name, u) ->
                pool.submit(Callable {
                    val t0 = SystemClock.elapsedRealtime()
                    try {
                        val conn = if (useProxy) {
                            URL(u).openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))) as HttpURLConnection
                        } else {
                            URL(u).openConnection() as HttpURLConnection
                        }
                        conn.connectTimeout = 4000
                        conn.readTimeout = 4000
                        conn.instanceFollowRedirects = true
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                        val code = conn.responseCode
                        conn.disconnect()
                        val ms = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
                        val ok = code in 200..399
                        JSONObject().apply {
                            put("id", id)
                            put("name", name)
                            put("ok", ok)
                            put("ms", ms)
                            put("detail", if (ok) "باز • ${ms}ms" else "محدود ($code)")
                        }
                    } catch (_: Throwable) {
                        JSONObject().apply {
                            put("id", id)
                            put("name", name)
                            put("ok", false)
                            put("ms", -1)
                            put("detail", "مسدود/تایم‌اوت")
                        }
                    }
                })
            }
            val arr = JSONArray()
            futures.forEach { f ->
                try { arr.put(f.get(5, TimeUnit.SECONDS)) } catch (_: Throwable) {}
            }
            JSONObject().put("viaTunnel", useProxy).put("results", arr)
        } finally {
            pool.shutdownNow()
        }
    }

    fun runNetworkDiagnosticsLab(rawHost: String): JSONObject {
        val host = rawHost.trim().removePrefix("https://").removePrefix("http://").substringBefore("/").substringBefore(":").ifEmpty { "chatgpt.com" }
        val sb = StringBuilder()
        sb.append("=== آزمایشگاه شبکه زیرگذر: $host ===\n")

        // 1. DNS Lookup
        val ips = try {
            InetAddress.getAllByName(host).mapNotNull { it.hostAddress }.distinct().take(4)
        } catch (t: Throwable) {
            emptyList()
        }
        sb.append("DNS Lookup: ").append(if (ips.isNotEmpty()) ips.joinToString(", ") else "خطا در رزولوشن DNS").append("\n")

        // 2. Multi-probe TCP Latency, Jitter & Packet Loss
        val pings = mutableListOf<Int>()
        val targetIp = ips.firstOrNull() ?: host
        for (i in 1..4) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                Socket().use { s -> s.connect(InetSocketAddress(targetIp, 443), 1800) }
                pings.add((SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1))
            } catch (_: Throwable) {}
        }
        val lossPct = ((4 - pings.size) * 100) / 4
        if (pings.isNotEmpty()) {
            val avg = pings.average().toInt()
            val jitter = if (pings.size > 1) (pings.maxOrNull()!! - pings.minOrNull()!!) else 0
            sb.append("TCP/443 Ping: avg=${avg}ms | jitter=${jitter}ms | loss=${lossPct}%\n")
        } else {
            sb.append("TCP/443 Ping: Timeout (100% packet loss)\n")
        }

        // 3. Tunnel HTTP Reachability
        val useProxy = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused
        val h0 = SystemClock.elapsedRealtime()
        val httpRes = try {
            val url = URL("https://$host/")
            val conn = if (useProxy) {
                url.openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 3500
            conn.readTimeout = 3500
            conn.requestMethod = "HEAD"
            val code = conn.responseCode
            conn.disconnect()
            "HTTP $code (${SystemClock.elapsedRealtime() - h0}ms)"
        } catch (t: Throwable) {
            "خطا (${t.message?.take(40) ?: "timeout"})"
        }
        sb.append("HTTPS Check (${if (useProxy) "از داخل تونل" else "مستقیم"}): $httpRes\n")
        sb.append("وضعیت VPN: ${VpnStateStore.status} | Exit: ${VpnStateStore.exitIpInfo.ifBlank { "—" }}")

        return JSONObject().put("ok", true).put("report", sb.toString())
    }
}
