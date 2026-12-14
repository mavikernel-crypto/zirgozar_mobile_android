package ir.zirgozar.aether

import org.json.JSONObject

object QualityEvaluator {

    fun evaluate(socksPort: Int): String {
        val ytMs = EndpointScanner.probeSocksHttp(socksPort, "www.youtube.com", 443, "/generate_204", useTls = true, timeoutMs = 5500)
        val aiMs = EndpointScanner.probeSocksHttp(socksPort, "api.openai.com", 443, "/v1/models", useTls = true, timeoutMs = 5500)
        val bestMs = listOf(ytMs, aiMs).filter { it > 0 }.minOrNull() ?: -1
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
            .put("ok", bestMs > 0)
            .put("pingMs", bestMs)
            .put("youtubeOk", ytOk)
            .put("aiOk", aiOk)
            .put("label", label)
            .put("tier", tier)
            .toString()
    }
}
