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
            pi.versionName ?: "12.4.0"
        } catch (_: Throwable) {
            "12.4.0"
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
        conn.setRequestProperty("User-Agent", "Zirgozar-Mobile/12.4")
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

    fun launchInstallerIfReady(context: Context): Boolean {
        val path = readyApkPath
        if (path.isBlank()) return false
        val apkFile = File(path)
        if (!apkFile.exists() || apkFile.length() < 500_000L) {
            readyApkPath = ""
            return false
        }
        return try {
            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            readyApkPath = ""
            clearDownloadNotification(context)
            true
        } catch (_: Throwable) {
            false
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
        if (isDownloading) {
            onProgress(downloadPercent, downloadedBytes, totalBytes)
            return Pair(true, "دانلود در پس‌زمینه در حال انجام است ($downloadPercent%)...")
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

        val appCtx = context.applicationContext
        val dir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(dir, "zirgozar-update.apk")
        val tmpFile = File(dir, "zirgozar-update.tmp")
        val urlMarker = File(dir, "zirgozar-update.url")

        val prevUrl = if (urlMarker.exists()) try { urlMarker.readText().trim() } catch (_: Throwable) { "" } else ""
        if (prevUrl != apkUrl) {
            if (tmpFile.exists()) tmpFile.delete()
            try { urlMarker.writeText(apkUrl) } catch (_: Throwable) {}
        }

        isDownloading = true
        readyApkPath = ""
        activeUrl = apkUrl
        var wakeLock: PowerManager.WakeLock? = null

        return try {
            try {
                val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zirgozar:apk_update")?.apply {
                    setReferenceCounted(false)
                    acquire(10 * 60 * 1000L)
                }
            } catch (_: Throwable) {}

            var lastErr: Throwable? = null
            var completed = false

            for (attempt in 1..4) {
                var conn: HttpURLConnection? = null
                try {
                    val existing = if (tmpFile.exists()) tmpFile.length() else 0L
                    conn = openConnectionSmart(apkUrl, 25000, rangeStart = existing)
                    val code = conn.responseCode
                    if (code !in 200..299 && code != 206) {
                        throw IllegalStateException("HTTP $code")
                    }

                    val append = (code == 206 && existing > 0L)
                    val contentLen = conn.contentLengthLong
                    val total = when {
                        append && contentLen > 0L -> existing + contentLen
                        !append && contentLen > 0L -> contentLen
                        else -> totalBytes
                    }
                    var downloaded = if (append) existing else 0L
                    totalBytes = total
                    downloadedBytes = downloaded
                    var lastReportedPct = -1

                    conn.inputStream.use { input ->
                        FileOutputStream(tmpFile, append).use { output ->
                            val buf = ByteArray(32768)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                downloadedBytes = downloaded
                                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                                if (pct != lastReportedPct && (pct < 0 || pct % 2 == 0 || pct == 100)) {
                                    lastReportedPct = pct
                                    downloadPercent = pct.coerceAtLeast(0)
                                    onProgress(pct, downloaded, total)
                                    updateDownloadNotification(appCtx, pct, "در حال دانلود آپدیت... ${pct.coerceAtLeast(0)}%", ongoing = true)
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    conn = null

                    if (total > 0L && tmpFile.length() < total) {
                        throw IllegalStateException("اتصال نیمه‌کاره قطع شد (${tmpFile.length()}/$total)؛ ادامه خودکار...")
                    }
                    completed = true
                    break
                } catch (t: Throwable) {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                    lastErr = t
                    if (attempt < 4) {
                        try { Thread.sleep(2000L * attempt) } catch (_: Throwable) {}
                    }
                }
            }

            if (!completed) {
                throw lastErr ?: IllegalStateException("خطای نامشخص در دانلود فایل آپدیت")
            }

            if (tmpFile.length() < 500_000L) {
                tmpFile.delete()
                throw IllegalStateException("فایل دانلود شده ناقص است.")
            }
            if (apkFile.exists()) apkFile.delete()
            tmpFile.renameTo(apkFile)
            try { urlMarker.delete() } catch (_: Throwable) {}

            downloadPercent = 100
            downloadedBytes = apkFile.length()
            totalBytes = apkFile.length()
            readyApkPath = apkFile.absolutePath
            onProgress(100, apkFile.length(), apkFile.length())
            updateDownloadNotification(appCtx, 100, "دانلود کامل شد! برای نصب لمس کنید.", ongoing = false)

            val launched = launchInstallerIfReady(appCtx)
            if (launched) {
                Pair(true, "دانلود داخل برنامه کامل شد! پنجره نصب اندروید باز شد؛ روی Update / Install بزنید.")
            } else {
                Pair(true, "دانلود ۱۰۰٪ کامل شد! به محض بازگشت به برنامه پنجره نصب باز می‌شود.")
            }
        } catch (t: Throwable) {
            clearDownloadNotification(appCtx)
            Pair(false, "خطا در دانلود یا نصب درون‌برنامه‌ای: ${t.message}")
        } finally {
            isDownloading = false
            try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
        }
    }
}
