package ir.zirgozar.aether

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

object AppUpdater {

    fun getCurrentVersionName(context: Context): String {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName ?: "11.8.0"
        } catch (_: Throwable) {
            "11.8.0"
        }
    }

    private fun openConnectionSmart(urlStr: String, timeoutMs: Int): HttpURLConnection {
        val url = URL(urlStr)
        val conn = if (VpnStateStore.status == "CONNECTED") {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.XRAY_SOCKS_PORT))
            url.openConnection(proxy) as HttpURLConnection
        } else {
            url.openConnection() as HttpURLConnection
        }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs * 3
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Zirgozar-Mobile/11.8")
        return conn
    }

    fun checkLatestRelease(context: Context): JSONObject {
        val repo = AetherConfig.load(context).githubRepo.trim().ifEmpty { AetherConfig.DEFAULT_GITHUB_REPO }
        val current = getCurrentVersionName(context)
        return try {
            val conn = openConnectionSmart("https://api.github.com/repos/$repo/releases/latest", 15000).apply {
                setRequestProperty("Accept", "application/vnd.github+json")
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
                put("message", if (hasUpdate) "نسخه جدید $tag (شامل جدیدترین هسته‌ها) آماده دانلود و نصب درون‌برنامه‌ای است!" else "برنامه و هسته‌ها در آخرین نسخه ($current) هستند.")
            }
        } catch (t: Throwable) {
            JSONObject().apply {
                put("ok", false)
                put("currentVersion", current)
                put("hasUpdate", false)
                put("message", "خطا در بررسی نسخه جدید از $repo: ${t.message}")
            }
        }
    }

    fun downloadAndInstallApk(
        context: Context,
        apkUrl: String,
        onProgress: (percent: Int, downloaded: Long, total: Long) -> Unit
    ): Pair<Boolean, String> {
        if (apkUrl.isBlank() || !apkUrl.startsWith("https://")) {
            return Pair(false, "لینک امن دانلود فایل APK یافت نشد.")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
            } catch (_: Throwable) {}
            return Pair(false, "لطفاً ابتدا تیک «اجازه نصب از این منبع» (Allow from this source) را برای زیرگذر روشن کرده و دوباره دکمه نصب را بزنید.")
        }

        return try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "zirgozar-update.apk")
            val tmpFile = File(dir, "zirgozar-update.tmp")

            val conn = openConnectionSmart(apkUrl, 25000)
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var downloaded = 0L
            var lastReportedPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(32768)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (pct != lastReportedPct && (pct < 0 || pct % 2 == 0 || pct == 100)) {
                            lastReportedPct = pct
                            onProgress(pct, downloaded, total)
                        }
                    }
                }
            }
            conn.disconnect()

            if (tmpFile.length() < 500_000L) {
                tmpFile.delete()
                throw IllegalStateException("فایل دانلود شده ناقص است.")
            }
            if (apkFile.exists()) apkFile.delete()
            tmpFile.renameTo(apkFile)

            onProgress(100, apkFile.length(), apkFile.length())

            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            Pair(true, "دانلود داخل برنامه کامل شد! پنجره نصب اندروید باز شد؛ روی Update / Install بزنید.")
        } catch (t: Throwable) {
            Pair(false, "خطا در دانلود یا نصب درون‌برنامه‌ای: ${t.message}")
        }
    }
}
