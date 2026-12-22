package ir.zirgozar.aether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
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

    private const val UPDATE_NOTIF_CH = "zirgozar_update_ch"
    private const val UPDATE_NOTIF_ID = 1003

    @Volatile var isDownloading: Boolean = false
    @Volatile var downloadPercent: Int = 0
    @Volatile var downloadedBytes: Long = 0L
    @Volatile var totalBytes: Long = 0L
    @Volatile var readyApkPath: String = ""
    @Volatile var activeUrl: String = ""

    fun getCurrentVersionName(context: Context): String {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName ?: "14.5.0"
        } catch (_: Throwable) {
            "14.5.0"
        }
    }

    fun getProgressJson(): JSONObject = JSONObject().apply {
        put("downloading", isDownloading)
        put("percent", downloadPercent)
        put("downloaded", downloadedBytes)
        put("total", totalBytes)
        put("ready", readyApkPath.isNotEmpty())
    }

    private fun openConnectionSmart(urlStr: String, timeoutMs: Int, rangeStart: Long = 0L): HttpURLConnection {
        val url = URL(urlStr)
        val conn = if (VpnStateStore.status == "CONNECTED" && !VpnStateStore.isPaused) {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.XRAY_SOCKS_PORT))
            url.openConnection(proxy) as HttpURLConnection
        } else {
            url.openConnection() as HttpURLConnection
        }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs * 3
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Soomali/14.5")
        if (rangeStart > 0L) {
            conn.setRequestProperty("Range", "bytes=$rangeStart-")
        }
        return conn
    }

    private fun updateDownloadNotification(context: Context, pct: Int, text: String, ongoing: Boolean) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(UPDATE_NOTIF_CH, "به‌روزرسانی درون‌برنامه‌ای زیرگذر", NotificationManager.IMPORTANCE_LOW)
                nm.createNotificationChannel(ch)
            }
            val openIntent = PendingIntent.getActivity(
                context, 103, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, UPDATE_NOTIF_CH)
            else @Suppress("DEPRECATION") Notification.Builder(context)
            builder
                .setContentTitle("به‌روزرسانی زیرگذر موبایل")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(openIntent)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
            if (ongoing) {
                if (pct in 0..100) builder.setProgress(100, pct, false)
                else builder.setProgress(100, 0, true)
            } else {
                builder.setProgress(0, 0, false).setAutoCancel(true)
            }
            nm.notify(UPDATE_NOTIF_ID, builder.build())
        } catch (_: Throwable) {}
    }

    private fun clearDownloadNotification(context: Context) {
        try {
            context.getSystemService(NotificationManager::class.java)?.cancel(UPDATE_NOTIF_ID)
        } catch (_: Throwable) {}
    }

    fun pickBestApkUrl(assets: org.json.JSONArray?, supportedAbis: Array<String>): String {
        if (assets == null) return ""
        val apks = mutableListOf<Pair<String, String>>()
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val url = a.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                apks.add(name.lowercase() to url)
            }
        }
        if (apks.isEmpty()) return ""
        val isArm64 = supportedAbis.any { it.contains("arm64", ignoreCase = true) }
        val isArm32 = supportedAbis.any { it.contains("armeabi-v7a", ignoreCase = true) }
        if (isArm64) {
            apks.firstOrNull { it.first.contains("arm64") }?.let { return it.second }
        } else if (isArm32) {
            apks.firstOrNull { it.first.contains("armeabi-v7a") || it.first.contains("armv7") }?.let { return it.second }
        }
        apks.firstOrNull { it.first.contains("universal") }?.let { return it.second }
        return apks.first().second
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
            val apkUrl = pickBestApkUrl(assets, Build.SUPPORTED_ABIS ?: arrayOf("arm64-v8a"))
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

    fun launchInstallerIfReady(@Suppress("UNUSED_PARAMETER") context: Context): Boolean {
        readyApkPath = ""
        return false
    }

    fun downloadAndInstallApk(
        context: Context,
        apkUrl: String,
        onProgress: (percent: Int, downloaded: Long, total: Long) -> Unit
    ): Pair<Boolean, String> {
        val cleanUrl = apkUrl.trim()
        if (cleanUrl.isBlank() || !cleanUrl.startsWith("https://")) {
            return Pair(false, "لینک امن دانلود فایل APK یافت نشد.")
        }
        return try {
            isDownloading = false
            downloadPercent = 100
            readyApkPath = ""
            onProgress(100, 1L, 1L)
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(viewIntent)
            } catch (_: Throwable) {
                val chooser = Intent.createChooser(viewIntent, "دانلود نسخه جدید Soomali").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            }
            Pair(true, "لینک دانلود مستقیم نسخه جدید در مرورگر باز شد ✅")
        } catch (t: Throwable) {
            Pair(false, "مرورگر برای دانلود باز نشد (${t.message ?: "خطای نامشخص"}). لینک را دستی باز کنید.")
        }
    }
}
