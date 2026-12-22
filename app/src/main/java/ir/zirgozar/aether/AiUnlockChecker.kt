package ir.zirgozar.aether

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object AiUnlockChecker {

    private data class Target(val id: String, val name: String, val url: String, val checkTrace: Boolean = false)

    private val TARGETS = listOf(
        Target("chatgpt", "ChatGPT", "https://chatgpt.com/cdn-cgi/trace", checkTrace = true),
        Target("gemini", "Gemini", "https://gemini.google.com/"),
        Target("claude", "Claude", "https://claude.ai/cdn-cgi/trace", checkTrace = true),
        Target("youtube", "YouTube", "https://www.youtube.com/generate_204")
    )

    fun runCheck(): JSONObject {
        val useProxy = VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused
        val pool = Executors.newFixedThreadPool(4)
        val tasks = TARGETS.map { target ->
            Callable { probeTarget(target, useProxy) }
        }
        val results = JSONArray()
        try {
            val futures = pool.invokeAll(tasks, 5, TimeUnit.SECONDS)
            for (i in futures.indices) {
                val f = futures[i]
                val item = try {
                    if (f.isDone && !f.isCancelled) f.get()
                    else JSONObject().put("id", TARGETS[i].id).put("name", TARGETS[i].name).put("ok", false).put("ms", -1).put("detail", "تایم‌اوت")
                } catch (_: Throwable) {
                    JSONObject().put("id", TARGETS[i].id).put("name", TARGETS[i].name).put("ok", false).put("ms", -1).put("detail", "خطا")
                }
                results.put(item)
            }
        } finally {
            pool.shutdownNow()
        }
        return JSONObject().apply {
            put("viaTunnel", useProxy)
            put("results", results)
        }
    }

    private fun probeTarget(target: Target, useProxy: Boolean): JSONObject {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            val url = URL(target.url)
            val conn = if (useProxy) {
                val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))
                url.openConnection(proxy) as HttpURLConnection
            } else {
                url.openConnection() as HttpURLConnection
            }
            conn.connectTimeout = 3200
            conn.readTimeout = 3200
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            val code = conn.responseCode
            var body = ""
            if (target.checkTrace && code in 200..299) {
                body = conn.inputStream.bufferedReader().use { r -> val b = CharArray(65536); val n = r.read(b); if (n > 0) String(b, 0, n) else "" }
            }
            val locHeader = conn.getHeaderField("Location") ?: ""
            conn.disconnect()
            val ms = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)

            val ok: Boolean
            val detail: String
            when {
                target.checkTrace -> {
                    val country = body.lines().firstOrNull { it.startsWith("loc=") }?.substringAfter("=")?.trim()?.uppercase() ?: ""
                    val blockedCountries = setOf("IR", "CN", "RU", "KP", "SY", "BY", "HK")
                    ok = code in 200..299 && country.isNotEmpty() && country !in blockedCountries
                    detail = if (ok) "$country • ${ms}ms" else if (country in blockedCountries) "محدود ($country)" else "HTTP $code"
                }
                target.id == "gemini" -> {
                    val unsupported = locHeader.contains("unsupported", ignoreCase = true) || locHeader.contains("unavailable", ignoreCase = true)
                    ok = (code in 200..399) && !unsupported
                    detail = if (ok) "باز • ${ms}ms" else "محدودیت منطقه"
                }
                else -> {
                    ok = code == 204 || code in 200..299
                    detail = if (ok) "باز • ${ms}ms" else "HTTP $code"
                }
            }
            JSONObject().apply {
                put("id", target.id)
                put("name", target.name)
                put("ok", ok)
                put("ms", ms)
                put("detail", detail)
            }
        } catch (_: Throwable) {
            JSONObject().apply {
                put("id", target.id)
                put("name", target.name)
                put("ok", false)
                put("ms", -1)
                put("detail", "مسدود / بدون پاسخ")
            }
        }
    }
}
