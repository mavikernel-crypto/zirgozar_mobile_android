package ir.zirgozar.aether

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

object QualityEvaluator {

    fun evaluate(socksPort: Int): String {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        val ytMs = probeUrl(proxy, "https://www.youtube.com/generate_204")
        val aiMs = probeUrl(proxy, "https://api.openai.com/v1/models")
        val bestMs = listOf(ytMs, aiMs).filter { it > 0 }.minOrNull() ?: -1L
        val ytOk = ytMs > 0
        val aiOk = aiMs > 0

        val label = when {
            bestMs in 1..450 && ytOk && aiOk -> "عالی • باز برای AI و یوتیوب"
            bestMs in 1..850 && (ytOk || aiOk) -> "خوب • پایدار"
            bestMs > 850 -> "متوسط • کمی کند"
            else -> "ضعیف • نیاز به تغییر سرور"
        }
        val tier = when {
            bestMs in 1..450 && ytOk && aiOk -> "excellent"
            bestMs in 1..850 && (ytOk || aiOk) -> "good"
            bestMs > 850 -> "fair"
            else -> "poor"
        }

        return JSONObject()
            .put("tier", tier)
            .put("label", label)
            .put("pingMs", bestMs)
            .put("ytOk", ytOk)
            .put("aiOk", aiOk)
            .toString()
    }

    private fun probeUrl(proxy: Proxy, targetUrl: String): Long {
        return try {
            val t0 = System.currentTimeMillis()
            val conn = (URL(targetUrl).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Soomali/13.0")
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..499) (System.currentTimeMillis() - t0).coerceAtLeast(1L) else -1L
        } catch (_: Throwable) {
            -1L
        }
    }
}
