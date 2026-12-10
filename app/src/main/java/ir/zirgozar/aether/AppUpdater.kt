package ir.zirgozar.aether

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    fun getCurrentVersionName(context: Context): String {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName ?: "10.1.0"
        } catch (_: Throwable) {
            "10.1.0"
        }
    }

    fun checkLatestRelease(context: Context): JSONObject {
        val repo = AetherConfig.load(context).githubRepo.trim().ifEmpty { "aminjamalibme-pixel/zirgozar-mobile" }
        val current = getCurrentVersionName(context)
        return try {
            val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Zirgozar-Mobile/$current")
            }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val j = JSONObject(body)
            val tag = j.optString("tag_name", "")
            val assets = j.optJSONArray("assets")
            var apkUrl = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url", "")
                        break
                    }
                }
            }
            val cleanLatest = tag.removePrefix("v")
            val hasUpdate = cleanLatest.isNotBlank() && cleanLatest != current && apkUrl.isNotBlank()
            JSONObject().apply {
                put("ok", true)
                put("currentVersion", current)
                put("latestTag", tag)
                put("apkUrl", apkUrl)
                put("hasUpdate", hasUpdate)
                put("message", if (hasUpdate) "نسخه جدید $tag (شامل جدیدترین هسته‌ها) آماده دانلود است!" else "برنامه و هسته‌ها در آخرین نسخه ($current) هستند.")
            }
        } catch (t: Throwable) {
            JSONObject().apply {
                put("ok", false)
                put("currentVersion", current)
                put("hasUpdate", false)
                put("message", "خطا در بررسی نسخه جدید از گیت‌هاب: ${t.message}")
            }
        }
    }

    fun downloadAndInstallApk(context: Context, apkUrl: String): Pair<Boolean, String> {
        if (apkUrl.isBlank() || !apkUrl.startsWith("https://")) {
            return Pair(false, "لینک امن دانلود فایل APK یافت نشد.")
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Pair(true, "لینک دانلود نسخه جدید در مرورگر باز شد؛ پس از اتمام دانلود روی فایل بزنید تا آپدیت شود.")
        } catch (t: Throwable) {
            Pair(false, "خطا در باز کردن لینک دانلود: ${t.message}")
        }
    }
}
