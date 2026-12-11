package ir.zirgozar.aether

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupManager {

    private const val ENC_MAGIC = "ZirgozarEncryptedBackup"
    private const val PBKDF2_ITERS = 100_000

    fun isEncryptedBackup(raw: String): Boolean {
        val t = raw.trim()
        return t.startsWith("{") && t.contains("\"$ENC_MAGIC\"")
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    fun exportEncryptedJson(context: Context, password: String): String {
        val plain = exportAllJson(context)
        if (password.isBlank()) return plain
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("app", ENC_MAGIC)
            put("kdf", "PBKDF2WithHmacSHA256")
            put("cipher", "AES-256-GCM")
            put("iters", PBKDF2_ITERS)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(ct, Base64.NO_WRAP))
        }.toString(2)
    }

    fun importEncryptedJson(context: Context, rawJson: String, password: String): Pair<Boolean, String> {
        if (password.isBlank()) return Pair(false, "این فایل بکاپ رمزگذاری شده است؛ لطفاً رمز عبور را وارد کنید.")
        return try {
            val env = JSONObject(rawJson)
            if (env.optString("app") != ENC_MAGIC) {
                return importAllJson(context, rawJson)
            }
            val salt = Base64.decode(env.getString("salt"), Base64.DEFAULT)
            val iv = Base64.decode(env.getString("iv"), Base64.DEFAULT)
            val ct = Base64.decode(env.getString("data"), Base64.DEFAULT)
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(ct), Charsets.UTF_8)
            importAllJson(context, plain)
        } catch (_: Throwable) {
            Pair(false, "رمز عبور اشتباه است یا فایل بکاپ رمزنگاری‌شده خراب است.")
        }
    }

    fun exportBundleLink(context: Context): String {
        val cfg = AetherConfig.load(context)
        val traffic = TrafficManager.load(context)
        val payload = JSONObject().apply {
            put("v", 1)
            put("c", JSONObject(cfg.toJson()))
            put("t", traffic.toJson())
        }.toString()
        val b64 = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "zirgozar-bundle://$b64"
    }

    fun importBundleLink(context: Context, uri: String): Pair<Boolean, String> {
        return try {
            val b64 = uri.trim().removePrefix("zirgozar-bundle://").removePrefix("ZIRGOZAR-BUNDLE://")
            val raw = String(Base64.decode(b64, Base64.URL_SAFE), Charsets.UTF_8)
            val j = JSONObject(raw)
            j.optJSONObject("c")?.let {
                AetherConfig.save(context, AetherConfig.fromJson(it.toString()))
            }
            j.optJSONObject("t")?.let { tj ->
                fun strList(key: String): List<String> {
                    val arr = tj.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                }
                val rulesArr = tj.optJSONArray("shuntRules") ?: JSONArray()
                val rules = (0 until rulesArr.length()).mapNotNull { idx -> rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) } }
                TrafficManager.save(
                    context,
                    TrafficSettings(
                        routeIr = tj.optBoolean("routeIr", true),
                        blockAds = tj.optBoolean("blockAds", true),
                        blockTorrent = tj.optBoolean("blockTorrent", true),
                        blockQuic = tj.optString("blockQuic", "auto"),
                        routeGames = tj.optBoolean("routeGames", false),
                        gameDomains = strList("gameDomains"),
                        directDomains = strList("directDomains"),
                        directIps = strList("directIps"),
                        geoSource = tj.optString("geoSource", "chocolate4u_lite"),
                        shuntRules = rules
                    )
                )
            }
            Pair(true, "بسته یکپارچه زیرگذر (کانفیگ + قوانین مسیریابی) با موفقیت وارد شد!")
        } catch (t: Throwable) {
            Pair(false, "خطا در خواندن بسته یکپارچه QR: ${t.message}")
        }
    }

    fun exportAllJson(context: Context): String {
        val root = JSONObject().apply {
            put("app", "ZirgozarMobile")
            put("version", 11)
            put("developer", "maviamin")
            put("exportedAt", System.currentTimeMillis())
            put("config", JSONObject(AetherConfig.load(context).toJson()))
            put("traffic", TrafficManager.load(context).toJson())
            put("subscriptions", JSONArray().apply {
                SubscriptionManager.loadSources(context).forEach { put(it.toJson()) }
            })
            put("nodes", JSONArray().apply {
                SubscriptionManager.loadNodes(context).forEach { put(it.toJson()) }
            })
            put("splitTunnel", JSONObject().apply {
                put("mode", SplitTunnelManager.getMode(context))
                put("packages", JSONArray().apply {
                    SplitTunnelManager.getSelectedPackages(context).forEach { put(it) }
                })
            })
        }
        return root.toString(2)
    }

    fun importAllJson(context: Context, rawJson: String): Pair<Boolean, String> {
        return try {
            val root = JSONObject(rawJson)
            if (root.optString("app") != "ZirgozarMobile") {
                return Pair(false, "فایل انتخاب‌شده یک فایل بکاپ معتبر زیرگذر نیست.")
            }
            root.optJSONObject("config")?.let {
                AetherConfig.save(context, AetherConfig.fromJson(it.toString()))
            }
            root.optJSONObject("traffic")?.let { j ->
                fun strList(key: String): List<String> {
                    val arr = j.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                }
                val rulesArr = j.optJSONArray("shuntRules") ?: JSONArray()
                val rules = (0 until rulesArr.length()).mapNotNull { idx -> rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) } }
                TrafficManager.save(
                    context,
                    TrafficSettings(
                        routeIr = j.optBoolean("routeIr", true),
                        blockAds = j.optBoolean("blockAds", true),
                        blockTorrent = j.optBoolean("blockTorrent", true),
                        blockQuic = j.optString("blockQuic", "auto"),
                        routeGames = j.optBoolean("routeGames", false),
                        gameDomains = strList("gameDomains"),
                        directDomains = strList("directDomains"),
                        directIps = strList("directIps"),
                        geoSource = j.optString("geoSource", "chocolate4u_lite"),
                        shuntRules = rules
                    )
                )
            }
            root.optJSONArray("subscriptions")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> SubSource.fromJson(o) } }
                SubscriptionManager.saveSources(context, list)
            }
            root.optJSONArray("nodes")?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> ProxyNode.fromJson(o) } }
                SubscriptionManager.saveNodes(context, list)
            }
            root.optJSONObject("splitTunnel")?.let { st ->
                SplitTunnelManager.setMode(context, st.optString("mode", "all"))
                val arr = st.optJSONArray("packages") ?: JSONArray()
                val pkgs = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
                SplitTunnelManager.saveSelectedPackages(context, pkgs)
            }
            Pair(true, "تمام تنظیمات، اشتراک‌ها و قوانین با موفقیت بازیابی شدند!")
        } catch (t: Throwable) {
            Pair(false, "خطا در بازیابی فایل بکاپ: ${t.message}")
        }
    }
}
