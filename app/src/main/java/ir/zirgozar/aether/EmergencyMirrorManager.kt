package ir.zirgozar.aether

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object EmergencyMirrorManager {

    private val MIRROR_URLS = listOf(
        "https://raw.githubusercontent.com/barry-far/V2ray-Configs/main/Sub1.txt",
        "https://cdn.jsdelivr.net/gh/barry-far/V2ray-Configs@main/Sub1.txt",
        "https://raw.githubusercontent.com/yebekhe/TVC/main/subscriptions/xray/normal/mix"
    )

    fun refreshEmergencyPool(context: Context): String {
        var lastErr = "هیچ آینه‌ای در دسترس نبود"
        for (mirror in MIRROR_URLS) {
            try {
                val conn = (URL(mirror).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 10000
                    setRequestProperty("User-Agent", "Soomali/13.0")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    if (body.length > 40) {
                        val added = SubscriptionManager.importRawLinks(context, body)
                        return JSONObject()
                            .put("ok", true)
                            .put("mirror", mirror)
                            .put("added", added)
                            .put("message", "تعداد $added سرور اضطراری از آینه فعال دریافت شد.")
                            .toString()
                    }
                } else {
                    conn.disconnect()
                    lastErr = "HTTP $code"
                }
            } catch (t: Throwable) {
                lastErr = t.message ?: "خطای شبکه"
            }
        }
        return JSONObject()
            .put("ok", false)
            .put("added", 0)
            .put("message", "آینه‌های اضطراری در دسترس نیستند ($lastErr)؛ از حالت Aether یا Psiphon استفاده کنید.")
            .toString()
    }
}
