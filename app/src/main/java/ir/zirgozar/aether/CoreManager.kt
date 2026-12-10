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
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

object CoreManager {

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
        if (updated.exists() && updated.length() > 100_000L && canExecuteBinary(updated, coreId)) return updated
        val bundled = File(context.applicationInfo.nativeLibraryDir, spec.libName)
        if (bundled.exists() && bundled.length() > 100_000L) return bundled
        return null
    }

    private fun canExecuteBinary(bin: File, coreId: String): Boolean {
        return try {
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

    fun updateCoreFromGithub(context: Context, coreId: String): Pair<Boolean, String> {
        val spec = CORES.find { it.id == coreId } ?: return Pair(false, "هسته نامعتبر است")
        val arm64 = isArm64()
        val coresDir = getCoresDir(context)
        val destFile = File(coresDir, spec.libName)
        val tmpFile = File(coresDir, "${spec.id}.download")

        return try {
            val latestTag = fetchLatestReleaseTag(spec.repo)
            val cleanVer = latestTag.removePrefix("v")
            val downloadUrl = when (coreId) {
                "aether" -> if (arm64)
                    "https://github.com/CluvexStudio/Aether/releases/download/$latestTag/aether-android-arm64.tar.gz"
                else
                    "https://github.com/CluvexStudio/Aether/releases/download/$latestTag/aether-android-armv7.tar.gz"
                "xray" -> if (arm64)
                    "https://github.com/XTLS/Xray-core/releases/download/$latestTag/Xray-android-arm64-v8a.zip"
                else
                    "https://github.com/XTLS/Xray-core/releases/download/$latestTag/Xray-android-arm32-v7a.zip"
                "xray_patterniha" -> if (arm64)
                    "https://github.com/patterniha/Xray-core/releases/download/$latestTag/Xray-android-arm64-v8a.zip"
                else
                    "https://github.com/patterniha/Xray-core/releases/download/$latestTag/Xray-android-arm32-v7a.zip"
                "singbox" -> if (arm64)
                    "https://github.com/SagerNet/sing-box/releases/download/$latestTag/sing-box-$cleanVer-android-arm64.tar.gz"
                else
                    "https://github.com/SagerNet/sing-box/releases/download/$latestTag/sing-box-$cleanVer-android-armv7.tar.gz"
                "mihomo" -> if (arm64)
                    "https://github.com/MetaCubeX/mihomo/releases/download/$latestTag/mihomo-android-arm64-v8-$latestTag.gz"
                else
                    "https://github.com/MetaCubeX/mihomo/releases/download/$latestTag/mihomo-android-armv7-$latestTag.gz"
                else -> throw IllegalArgumentException("Unsupported core")
            }

            downloadRaw(downloadUrl, tmpFile)

            when (coreId) {
                "xray", "xray_patterniha" -> extractFromZip(tmpFile, "xray", destFile)
                "mihomo" -> extractFromGzip(tmpFile, destFile)
                "aether" -> extractFromTarGz(tmpFile, "aether", destFile)
                "singbox" -> extractFromTarGz(tmpFile, "sing-box", destFile)
            }

            tmpFile.delete()
            destFile.setReadable(true, false)
            destFile.setExecutable(true, false)

            if (!canExecuteBinary(destFile, coreId)) {
                destFile.delete()
                return Pair(
                    true,
                    "آخرین نسخه در گیت‌هاب: $latestTag است. (محدودیت امنیتی اندروید ۱۴ اجازه اجرای مستقیم فایل از حافظه داخلی را نمی‌دهد؛ نسخه همراه برنامه فعال است و با Run workflow در گیت‌هاب به $latestTag آپدیت می‌شود.)"
                )
            }

            context.getSharedPreferences("zirgozar_core_versions_v7", Context.MODE_PRIVATE)
                .edit().putString("ver_$coreId", latestTag).apply()
            Pair(true, "${spec.name} با موفقیت به نسخه $latestTag به‌روزرسانی شد.")
        } catch (t: Throwable) {
            tmpFile.delete()
            Pair(false, "خطا در بررسی/آپدیت ${spec.name}: ${t.message}")
        }
    }

    private fun fetchLatestReleaseTag(repo: String): String {
        val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Zirgozar-Mobile/7.0")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val tag = JSONObject(body).optString("tag_name")
        if (tag.isBlank()) throw IllegalStateException("نسخه جدید یافت نشد")
        return tag
    }

    private fun downloadRaw(urlStr: String, out: File) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Zirgozar-Mobile/7.0")
        }
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
        conn.inputStream.use { input -> FileOutputStream(out).use { output -> input.copyTo(output) } }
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
                val name = String(header, 0, 100).trim(' ', ' ')
                val sizeStr = String(header, 124, 12).trim(' ', ' ')
                val size = sizeStr.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()
                if ((typeFlag == '0' || typeFlag == ' ') && (name == targetName || name.endsWith("/$targetName"))) {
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
