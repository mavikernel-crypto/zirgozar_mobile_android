package ir.zirgozar.aether

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object LeakChecker {

    fun runCheck(context: Context): JSONObject {
        val cfg = AetherConfig.load(context)
        val traffic = TrafficManager.load(context)
        val useProxy = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused
        val pool = Executors.newFixedThreadPool(2)

        val ipTask = Callable { checkExitTrace(useProxy) }
        val dnsTask = Callable { checkTunnelDoh(useProxy, cfg.dnsMode) }

        return try {
            val fIp = pool.submit(ipTask)
            val fDns = pool.submit(dnsTask)
            val ipRes = try { fIp.get(4, TimeUnit.SECONDS) } catch (_: Throwable) {
                JSONObject().put("ok", false).put("label", "خطا").put("detail", "تایم‌اوت IP")
            }
            val dnsRes = try { fDns.get(4, TimeUnit.SECONDS) } catch (_: Throwable) {
                JSONObject().put("ok", false).put("label", "خطا").put("detail", "تایم‌اوت DNS")
            }

            val shieldOk = useProxy && cfg.ipv6Protect && (traffic.blockQuic != "off")
            val shieldRes = JSONObject().apply {
                put("ok", shieldOk)
                put("label", if (shieldOk) "ایمن" else if (!useProxy) "VPN خاموش" else "متوسط")
                put("detail", if (cfg.ipv6Protect) "IPv6 + QUIC Shield" else "IPv6 محافظت نشده")
            }

            JSONObject().apply {
                put("viaTunnel", useProxy)
                put("ip", ipRes)
                put("dns", dnsRes)
                put("shield", shieldRes)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun checkExitTrace(useProxy: Boolean): JSONObject {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            val url = URL("https://1.1.1.1/cdn-cgi/trace")
            val conn = if (useProxy) {
                url.openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            val body = conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" }
            conn.disconnect()
            val ms = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
            val map = body.lines().mapNotNull {
                val idx = it.indexOf('=')
                if (idx > 0) it.substring(0, idx).trim() to it.substring(idx + 1).trim() else null
            }.toMap()
            val ip = map["ip"] ?: ""
            val loc = (map["loc"] ?: "").uppercase()
            val ok = useProxy && loc.isNotEmpty() && loc != "IR"
            JSONObject().apply {
                put("ok", ok)
                put("label", if (loc.isNotEmpty()) "$loc • ${ms}ms" else "نامشخص")
                put("detail", if (ok) "IP ایمن ($ip)" else if (!useProxy) "اتصال مستقیم ($loc)" else "نشت IP ایران ($loc)")
            }
        } catch (_: Throwable) {
            JSONObject().put("ok", false).put("label", "خطا").put("detail", "پاسخی از 1.1.1.1 دریافت نشد")
        }
    }

    private fun checkTunnelDoh(useProxy: Boolean, dnsMode: String): JSONObject {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            val url = URL("https://1.1.1.1/dns-query?name=cloudflare.com&type=A")
            val conn = if (useProxy) {
                url.openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.setRequestProperty("Accept", "application/dns-json")
            val code = conn.responseCode
            val body = if (code in 200..299) conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" } else ""
            conn.disconnect()
            val ms = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
            val hasAnswer = body.contains("\"Answer\"") && code in 200..299
            val encrypted = dnsMode == "doh" || dnsMode == "dot"
            val ok = useProxy && hasAnswer && encrypted
            JSONObject().apply {
                put("ok", ok)
                put("label", if (ok) "${dnsMode.uppercase()} • ${ms}ms" else if (!encrypted) "DNS ساده" else "خطا")
                put("detail", if (ok) "بدون نشت DNS" else if (!useProxy) "تونل خاموش" else "پیشنهاد: DoH را روشن کنید")
            }
        } catch (_: Throwable) {
            JSONObject().put("ok", false).put("label", "خطا").put("detail", "اختلال در DoH")
        }
    }
}
