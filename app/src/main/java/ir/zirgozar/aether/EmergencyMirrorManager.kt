package ir.zirgozar.aether

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object EmergencyMirrorManager {

    private val ALT_CDN_MIRRORS = listOf(
        "Fastly CDN" to "https://fastly.jsdelivr.net/gh/barry-far/V2ray-Configs@main/Sub1.txt",
        "Gcore CDN" to "https://gcore.jsdelivr.net/gh/barry-far/V2ray-Configs@main/Sub1.txt",
        "JSDelivr CDN" to "https://cdn.jsdelivr.net/gh/yebekhe/TVC@main/subscriptions/xray/normal/mix"
    )

    private val PRIMARY_MIRRORS = listOf(
        "GitHub Raw" to "https://raw.githubusercontent.com/barry-far/V2ray-Configs/main/Sub1.txt",
        "GitHub TVC" to "https://raw.githubusercontent.com/yebekhe/TVC/main/subscriptions/xray/normal/mix"
    )

    fun refreshEmergencyPool(context: Context, useAltCdn: Boolean = true): String {
        val mirrors = if (useAltCdn) ALT_CDN_MIRRORS + PRIMARY_MIRRORS else PRIMARY_MIRRORS
        var lastErr = "هیچ آینه‌ای در دسترس نبود"
        for ((provider, mirror) in mirrors) {
            try {
                val conn = (URL(mirror).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 10000
                    setRequestProperty("User-Agent", "Soomali/14.3")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    if (body.length > 40) {
                        val added = SubscriptionManager.importRawLinks(context, body)
                        return JSONObject()
                            .put("ok", true)
                            .put("provider", provider)
                            .put("mirror", mirror)
                            .put("added", added)
                            .put("message", "تعداد $added سرور اضطراری از $provider دریافت شد.")
                            .toString()
                    }
                } else {
                    conn.disconnect()
                    lastErr = "$provider: HTTP $code"
                }
            } catch (t: Throwable) {
                lastErr = "$provider: ${t.message ?: "خطای شبکه"}"
            }
        }
        return JSONObject()
            .put("ok", false)
            .put("added", 0)
            .put("message", "آینه‌های اضطراری در دسترس نیستند ($lastErr)؛ از لایه ۱ (Aether TCP) یا لایه ۴ (Tor) استفاده کنید.")
            .toString()
    }
}
