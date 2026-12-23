package ir.zirgozar.aether

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

object CoreManager {

    private const val MAX_API_BYTES = 131_072 // 128 KB
    private const val MAX_BINARY_BYTES = 85L * 1024L * 1024L // 85 MB

    data class CoreSpec(
        val id: String,
        val name: String,
        val repo: String,
        val libName: String,
        val role: String
    )

    val CORES = listOf(
        CoreSpec("aether", "Aether Core", "CluvexStudio/Aether", "libaether.so", "هسته تونل آزاد WARP / MASQUE / WireGuard / Gool"),
        CoreSpec("xray", "Xray-core", "XTLS/Xray-core", "libxray.so", "موتور مرکزی مسیریابی، تفکیک ایران و VLESS/VMess/Trojan"),
        CoreSpec("xray_patterniha", "Xray Patterniha", "patterniha/Xray-core", "libxray_patterniha.so", "هسته اختصاصی پترنیها (FinalMask / اکانت‌های رایگان)"),
        CoreSpec("singbox", "sing-box", "SagerNet/sing-box", "libsingbox.so", "هسته پیشرفته Hysteria2 / TUIC / WireGuard (.conf)"),
        CoreSpec("mihomo", "Mihomo (Clash Meta)", "MetaCubeX/mihomo", "libmihomo.so", "هسته کلش متا و فایل‌های YAML")
    )

    fun isArm64(): Boolean = Build.SUPPORTED_ABIS.any { it.contains("arm64") }

    fun getCoresDir(context: Context): File = File(context.filesDir, "cores").apply { mkdirs() }

    fun resolveBinary(context: Context, coreId: String): File? {
        val spec = CORES.find { it.id == coreId } ?: return null
        val updated = File(getCoresDir(context), spec.libName)
        if (updated.exists() && updated.length() > 100_000L && isValidElfFile(updated) && canExecuteBinary(updated, coreId)) {
            return updated
        }
        val bundled = File(context.applicationInfo.nativeLibraryDir, spec.libName)
        if (bundled.exists() && bundled.length() > 100_000L) return bundled
        return null
    }

    /**
     * Pure JVM-testable helper: validates ELF magic header (0x7F 'E' 'L' 'F').
     */
    fun isValidElfHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x7F.toByte() &&
            bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
    }

    private fun isValidElfFile(file: File): Boolean {
        if (!file.exists() || file.length() < 1024L) return false
        return try {
            val hdr = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(hdr) < 4) return false
            }
            isValidElfHeader(hdr)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Pure JVM-testable helper: extracts a 64-char SHA256 hex digest from .dgst / checksums text.
     */
    fun extractSha256FromText(text: String, assetFileName: String): String? {
        val lowerName = assetFileName.lowercase()
        val hexRegex = Regex("\\b([a-fA-F0-9]{64})\\b")
        // 1. Prefer a line that mentions the exact asset filename
        for (line in text.lines()) {
            if (line.lowercase().contains(lowerName)) {
                val m = hexRegex.find(line)
                if (m != null) return m.groupValues[1].lowercase()
            }
        }
        // 2. Xray .dgst format: "SHA2-256= <64-hex>"
        for (line in text.lines()) {
            if (line.contains("SHA2-256", ignoreCase = true) || line.contains("SHA256", ignoreCase = true)) {
                val m = hexRegex.find(line)
                if (m != null) return m.groupValues[1].lowercase()
            }
        }
        return null
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16384)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun canExecuteBinary(bin: File, coreId: String): Boolean {
        return try {
            bin.setReadable(true, false)
            bin.setExecutable(true, false)
            val arg = if (coreId == "xray" || coreId == "xray_patterniha" || coreId == "singbox") "version" else "-v"
            val p = ProcessBuilder(bin.absolutePath, arg).redirectErrorStream(true).start()
            p.inputStream.close()
            p.waitFor()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getInstalledVersion(context: Context, coreId: String): String {
        val sp = context.getSharedPreferences("zirgozar_core_versions_v7", Context.MODE_PRIVATE)
        val savedVer = sp.getString("ver_$coreId", null)
        if (!savedVer.isNullOrBlank()) return savedVer

        val bin = resolveBinary(context, coreId) ?: return "نصب نشده"
        return try {
            val arg = if (coreId == "xray" || coreId == "xray_patterniha" || coreId == "singbox") "version" else "-v"
            val proc = ProcessBuilder(bin.absolutePath, arg).redirectErrorStream(true).start()
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readLine() ?: "" }
            proc.waitFor()
            val token = out.split(" ").firstOrNull { it.startsWith("v") || it.firstOrNull()?.isDigit() == true }
            if (!token.isNullOrBlank()) token else "آماده"
        } catch (_: Throwable) {
            "آماده"
        }
    }

    fun getCoresStatusJson(context: Context): String {
        val arr = JSONArray()
        val arch = if (isArm64()) "ARM64" else "ARMv7"
        for (c in CORES) {
            val bin = resolveBinary(context, c.id)
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("repo", c.repo)
                put("role", c.role)
                put("arch", arch)
                put("installed", bin != null)
                put("version", getInstalledVersion(context, c.id))
            })
        }
        return arr.toString()
    }

    private fun openGithubConnection(urlStr: String, readTimeoutMs: Int, acceptJson: Boolean): HttpURLConnection {
        val url = URL(urlStr)
        val useProxy = VpnStateStore.status == "CONNECTED" && ZirgozarVpnService.liveSocksPort > 0
        val conn = if (useProxy) {
            try {
                val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.liveSocksPort))
                url.openConnection(proxy) as HttpURLConnection
            } catch (_: Throwable) {
                url.openConnection() as HttpURLConnection
            }
        } else {
            url.openConnection() as HttpURLConnection
        }
        conn.connectTimeout = 12000
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        if (acceptJson) conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "Soomali/14.6")
        return conn
    }

    private fun readBoundedText(conn: HttpURLConnection, maxChars: Int = MAX_API_BYTES): String {
        return conn.inputStream.bufferedReader().use { r ->
            val sb = StringBuilder()
            val buf = CharArray(4096)
            var total = 0
            while (total < maxChars) {
                val n = r.read(buf, 0, minOf(buf.size, maxChars - total))
                if (n <= 0) break
                sb.append(buf, 0, n)
                total += n
            }
            sb.toString()
        }
    }

    data class ReleaseAsset(
        val tag: String,
        val assetName: String,
        val downloadUrl: String,
        val checksumUrl: String?
    )

    fun updateCoreFromGithub(context: Context, coreId: String): Pair<Boolean, String> {
        val spec = CORES.find { it.id == coreId }
            ?: return Pair(false, "هسته درخواستی یافت نشد.")
        val arm64 = isArm64()
        val coresDir = getCoresDir(context)
        val destFile = File(coresDir, spec.libName)
        val tmpArchive = File(coresDir, "${spec.id}.download.tmp")
        val tmpBin = File(coresDir, "${spec.id}.bin.tmp")

        return try {
            val asset = fetchLatestAsset(spec.repo, coreId, arm64)
            val currentVer = getInstalledVersion(context, coreId)
            if (currentVer.equals(asset.tag, ignoreCase = true) ||
                currentVer.removePrefix("v").equals(asset.tag.removePrefix("v"), ignoreCase = true)
            ) {
                return Pair(true, "✅ ${spec.name} هم‌اکنون روی آخرین نسخه (${asset.tag}) است.")
            }

            downloadRaw(asset.downloadUrl, tmpArchive)

            // Verify SHA256 if the upstream release provides a .dgst / checksums file
            if (!asset.checksumUrl.isNullOrBlank()) {
                val expectedSha = try {
                    val cConn = openGithubConnection(asset.checksumUrl, 12000, acceptJson = false)
                    val txt = if (cConn.responseCode in 200..299) readBoundedText(cConn, 65536) else ""
                    cConn.disconnect()
                    extractSha256FromText(txt, asset.assetName)
                } catch (_: Throwable) {
                    null
                }
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = sha256Hex(tmpArchive)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        tmpArchive.delete()
                        return Pair(false, "❌ خطای امنیتی SHA256 برای ${spec.name} (${asset.tag})؛ فایل دانلودشده رد شد.")
                    }
                }
            }

            when (coreId) {
                "xray", "xray_patterniha" -> extractFromZip(tmpArchive, "xray", tmpBin)
                "mihomo" -> extractFromGzip(tmpArchive, tmpBin)
                "aether" -> extractFromTarGz(tmpArchive, "aether", tmpBin)
                "singbox" -> extractFromTarGz(tmpArchive, "sing-box", tmpBin)
            }
            tmpArchive.delete()

            if (!isValidElfFile(tmpBin)) {
                tmpBin.delete()
                return Pair(false, "❌ فایل استخراج‌شده برای ${spec.name} یک باینری معتبر اندروید (ELF) نیست.")
            }

            if (!canExecuteBinary(tmpBin, coreId)) {
                tmpBin.delete()
                val appCheck = try { AppUpdater.checkLatestRelease(context) } catch (_: Throwable) { JSONObject() }
                val hasNewApk = appCheck.optBoolean("hasUpdate", false)
                val apkVer = appCheck.optString("latestVersion", "")
                val hint = if (hasNewApk && apkVer.isNotBlank()) {
                    "نسخه جدید برنامه ($apkVer) با هسته‌های جدید در گیت‌هاب آماده است؛ از دکمه «بروزرسانی برنامه» نصب کنید."
                } else {
                    "به دلیل قفل امنیتی W^X در اندروید ۱۰+، اجرای باینری از حافظه داخلی مجاز نیست؛ Auto Core-Watcher گیت‌هاب به‌صورت خودکار APK جدید با نسخه ${asset.tag} را می‌سازد."
                }
                return Pair(true, "🔎 آخرین نسخه ${spec.name} در گیت‌هاب: ${asset.tag} (فعلی: $currentVer). $hint")
            }

            // Atomic swap only after ELF + execution check pass
            if (destFile.exists()) destFile.delete()
            if (!tmpBin.renameTo(destFile)) {
                tmpBin.copyTo(destFile, overwrite = true)
                tmpBin.delete()
            }
            destFile.setReadable(true, false)
            destFile.setExecutable(true, false)

            context.getSharedPreferences("zirgozar_core_versions_v7", Context.MODE_PRIVATE)
                .edit().putString("ver_$coreId", asset.tag).apply()
            VpnStateStore.appendLog("[CoreManager] ✅ ${spec.name} به نسخه ${asset.tag} به‌روزرسانی شد.")
            Pair(true, "✅ ${spec.name} با تایید یکپارچگی به نسخه ${asset.tag} به‌روزرسانی شد.")
        } catch (t: Throwable) {
            tmpArchive.delete()
            tmpBin.delete()
            Pair(false, "خطا در بررسی/آپدیت ${spec.name}: ${t.message ?: "نامشخص"}")
        }
    }

    private fun fetchLatestAsset(repo: String, coreId: String, arm64: Boolean): ReleaseAsset {
        val conn = openGithubConnection("https://api.github.com/repos/$repo/releases/latest", 15000, acceptJson = true)
        if (conn.responseCode !in 200..299) {
            val code = conn.responseCode
            conn.disconnect()
            throw IllegalStateException("خطای گیت‌هاب HTTP $code")
        }
        val body = readBoundedText(conn, MAX_API_BYTES)
        conn.disconnect()

        val j = JSONObject(body)
        val tag = j.optString("tag_name")
        if (tag.isBlank()) throw IllegalStateException("نسخه جدید یافت نشد")
        val assets = j.optJSONArray("assets") ?: JSONArray()

        val archKey = when (coreId) {
            "xray", "xray_patterniha" -> if (arm64) "android-arm64" else "android-arm32"
            else -> if (arm64) "android-arm64" else "android-armv7"
        }
        val ext = when (coreId) {
            "xray", "xray_patterniha" -> ".zip"
            "mihomo" -> ".gz"
            else -> ".tar.gz"
        }

        var chosenName = ""
        var chosenUrl = ""
        var checksumUrl: String? = null

        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val low = name.lowercase()
            val url = a.optString("browser_download_url", "")
            if (url.isBlank()) continue
            if (chosenUrl.isBlank() && low.contains(archKey) && low.endsWith(ext) && !low.endsWith(".dgst")) {
                chosenName = name
                chosenUrl = url
            }
            if (low.contains("checksum") || low.contains("sha256")) {
                if (checksumUrl == null) checksumUrl = url
            }
        }
        if (chosenUrl.isBlank()) {
            throw IllegalStateException("فایل مناسب اندروید در آخرین انتشار $repo یافت نشد")
        }
        // Prefer exact <asset>.dgst if present (Xray-core)
        val exactDgst = "${chosenName.lowercase()}.dgst"
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name", "").lowercase() == exactDgst) {
                val u = a.optString("browser_download_url", "")
                if (u.isNotBlank()) checksumUrl = u
            }
        }
        return ReleaseAsset(tag, chosenName, chosenUrl, checksumUrl)
    }

    private fun downloadRaw(urlStr: String, out: File) {
        val conn = openGithubConnection(urlStr, 60000, acceptJson = false)
        if (conn.responseCode !in 200..299) {
            val code = conn.responseCode
            conn.disconnect()
            throw IllegalStateException("HTTP $code")
        }
        conn.inputStream.use { input ->
            FileOutputStream(out).use { output ->
                val buf = ByteArray(16384)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_BINARY_BYTES) {
                        throw IllegalStateException("حجم فایل از سقف مجاز ۸۵ مگابایت بیشتر است")
                    }
                    output.write(buf, 0, n)
                }
            }
        }
        conn.disconnect()
    }

    private fun extractFromZip(zipFile: File, targetEntry: String, out: File) {
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(targetEntry)) {
                    FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                    return
                }
                entry = zis.nextEntry
            }
        }
        throw IllegalStateException("فایل اجرایی در آرشیو ZIP یافت نشد")
    }

    private fun extractFromGzip(gzFile: File, out: File) {
        GZIPInputStream(FileInputStream(gzFile)).use { gis -> FileOutputStream(out).use { fos -> gis.copyTo(fos) } }
    }

    private fun extractFromTarGz(tarGzFile: File, targetName: String, out: File) {
        GZIPInputStream(FileInputStream(tarGzFile)).use { gis ->
            val header = ByteArray(512)
            while (true) {
                var read = 0
                while (read < 512) {
                    val r = gis.read(header, read, 512 - read)
                    if (r <= 0) return
                    read += r
                }
                if (header.all { it == 0.toByte() }) break
                val name = String(header, 0, 100).trim('\u0000', ' ')
                val sizeStr = String(header, 124, 12).trim('\u0000', ' ')
                val size = sizeStr.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()
                if ((typeFlag == '0' || typeFlag == '\u0000') && (name == targetName || name.endsWith("/$targetName"))) {
                    FileOutputStream(out).use { fos ->
                        var remaining = size
                        val buf = ByteArray(8192)
                        while (remaining > 0) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val r = gis.read(buf, 0, toRead)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            remaining -= r
                        }
                    }
                    return
                } else {
                    val padded = ((size + 511L) / 512L) * 512L
                    var toSkip = padded
                    while (toSkip > 0) {
                        val s = gis.skip(toSkip)
                        if (s <= 0) break
                        toSkip -= s
                    }
                }
            }
        }
        throw IllegalStateException("فایل اجرایی در آرشیو tar.gz یافت نشد")
    }
}
