package ir.zirgozar.aether

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

object WarpAccountManager {

    private const val HELPER_PROXY_PORT = 10873
    private const val MIN_VALID_TOML_BYTES = 32L
    private val running = AtomicBoolean(false)
    @Volatile private var activeProc: Process? = null
    @Volatile private var helperProc: Process? = null

    private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    }

    private val P_KV = Pattern.compile("""(?m)^\s*([A-Za-z0-9_]+)\s*=\s*["']?([^"'\r\n#]+?)["']?\s*$""")
    private val P_RESERVED_ARR = Pattern.compile("""(?m)^\s*(?:reserved|client_id)\s*=\s*\[([0-9,\s]+)]""")

    fun isRunning(): Boolean = running.get()

    fun stop() {
        running.set(false)
        killProc(activeProc)
        activeProc = null
        killProc(helperProc)
        helperProc = null
    }

    private fun killProc(p: Process?) {
        if (p == null) return
        try {
            p.destroy()
            if (!p.waitFor(300, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
            }
        } catch (_: Throwable) {}
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 250)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun computeConcurrencyTier(totalRamMb: Long, cpuCores: Int): Pair<Int, Int> {
        return when {
            totalRamMb >= 6000L && cpuCores >= 6 -> 5 to 4
            totalRamMb >= 3800L && cpuCores >= 4 -> 4 to 3
            else -> 2 to 2
        }
    }

    fun computeDeviceConcurrency(context: Context): Pair<Int, Int> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val ramMb = mi.totalMem / (1024L * 1024L)
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            computeConcurrencyTier(ramMb, cores)
        } catch (_: Throwable) {
            3 to 3
        }
    }

    fun parseTomlPublicStatus(content: String): JSONObject {
        val out = JSONObject()
        val m = P_KV.matcher(content)
        val allowKeys = setOf("device", "device_id", "ipv4", "ipv6", "address", "endpoint", "mtu")
        while (m.find()) {
            val k = (m.group(1) ?: "").lowercase(Locale.US)
            val v = (m.group(2) ?: "").trim()
            if (k in allowKeys && v.isNotBlank() && !out.has(k)) {
                out.put(k, v)
            }
        }
        return out
    }

    fun buildStandardWgConfFromToml(toml: String, fallbackEndpoint: String = "162.159.192.11:894"): String? {
        val kv = HashMap<String, String>()
        val m = P_KV.matcher(toml)
        while (m.find()) {
            val k = (m.group(1) ?: "").lowercase(Locale.US)
            val v = (m.group(2) ?: "").trim()
            if (k.isNotEmpty() && v.isNotEmpty() && !kv.containsKey(k)) {
                kv[k] = v
            }
        }
        val privKey = kv["private_key"] ?: kv["privatekey"] ?: return null
        val peerPub = kv["peer_public_key"] ?: kv["public_key"] ?: kv["peer_pub"] ?: return null
        if (privKey.length < 20 || peerPub.length < 20) return null

        val v4 = kv["ipv4"] ?: kv["address"] ?: "172.16.0.2"
        val v6 = kv["ipv6"] ?: ""
        val addrLine = buildString {
            append(if (v4.contains("/")) v4 else "$v4/32")
            if (v6.isNotBlank()) {
                append(", ")
                append(if (v6.contains("/")) v6 else "$v6/128")
            }
        }
        val ep = kv["endpoint"]?.ifBlank { fallbackEndpoint } ?: fallbackEndpoint
        val mtu = kv["mtu"]?.toIntOrNull()?.takeIf { it in 1200..1500 } ?: 1280
        val resMatch = P_RESERVED_ARR.matcher(toml)
        val reservedNote = if (resMatch.find()) {
            val nums = (resMatch.group(1) ?: "").replace("\\s+".toRegex(), "")
            if (nums.isNotBlank()) "\n# Reserved = $nums" else ""
        } else ""

        return """
            [Interface]
            PrivateKey = $privKey
            Address = $addrLine
            DNS = 1.1.1.1, 1.0.0.1
            MTU = $mtu$reservedNote

            [Peer]
            PublicKey = $peerPub
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = $ep
            PersistentKeepalive = 25
        """.trimIndent()
    }

    private fun describeAccountFile(file: File): JSONObject {
        val bak = File(file.parentFile, "${file.name}.bak")
        val exists = file.exists() && file.length() >= MIN_VALID_TOML_BYTES
        val fmt = dateFmt.get() ?: SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val obj = JSONObject()
            .put("exists", exists)
            .put("sizeBytes", if (file.exists()) file.length() else 0L)
            .put("hasBackup", bak.exists() && bak.length() >= MIN_VALID_TOML_BYTES)
            .put("updatedAt", if (exists) fmt.format(Date(file.lastModified())) else "")
        if (exists) {
            try {
                val raw = file.readText(Charsets.UTF_8).take(16_384)
                val pub = parseTomlPublicStatus(raw)
                obj.put("meta", pub)
            } catch (_: Throwable) {}
        }
        return obj
    }

    fun getStatusJson(context: Context): String {
        val stateDir = File(context.filesDir, "aether_state").apply { mkdirs() }
        return JSONObject()
            .put("ok", true)
            .put("running", running.get())
            .put("wg", describeAccountFile(File(stateDir, "aether-wg.toml")))
            .put("masque", describeAccountFile(File(stateDir, "aether-masque.toml")))
            .put("identity", describeAccountFile(File(stateDir, "identity.toml")))
            .toString()
    }

    fun exportWireGuardConf(context: Context): Pair<Boolean, String> {
        val wgFile = File(File(context.filesDir, "aether_state"), "aether-wg.toml")
        if (!wgFile.exists() || wgFile.length() < MIN_VALID_TOML_BYTES) {
            return false to "فایل اکانت وایرگارد (aether-wg.toml) هنوز ساخته نشده است. ابتدا دکمه «ساخت / بررسی اکانت» را بزنید."
        }
        return try {
            val raw = wgFile.readText(Charsets.UTF_8).take(32_768)
            val ep = EndpointScanner.getWgWarmPool(context).firstOrNull() ?: "162.159.192.11:894"
            val conf = buildStandardWgConfFromToml(raw, ep)
            if (conf != null) {
                true to conf
            } else {
                false to "ساختار داخلی aether-wg.toml فاقد کلید متنی استاندارد است؛ این اکانت مستقیماً توسط هسته Aether (حالت WireGuard) قابل استفاده و تمدید است."
            }
        } catch (t: Throwable) {
            false to "خطا در خواندن فایل وایرگارد: ${t.message ?: "نامشخص"}"
        }
    }

    fun provisionOrRenew(
        context: Context,
        mode: String,
        onProgress: (JSONObject) -> Unit,
        onDone: (JSONObject) -> Unit
    ) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext

        Thread {
            var tempBootstrapPort = 0
            val stageDir = File(appCtx.cacheDir, "warp_provision_stage").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            try {
                val aetherBin = CoreManager.resolveBinary(appCtx, "aether")
                    ?: throw IllegalStateException("هسته Aether یافت نشد.")
                val psiphonBin = File(appCtx.applicationInfo.nativeLibraryDir, "libpsiphon.so").takeIf { it.exists() }
                val lyrebirdBin = File(appCtx.applicationInfo.nativeLibraryDir, "liblyrebird.so").takeIf { it.exists() }
                val stateDir = File(appCtx.filesDir, "aether_state").apply { mkdirs() }
                val realId = File(stateDir, "identity.toml")
                val realWg = File(stateDir, "aether-wg.toml")
                val realMasque = File(stateDir, "aether-masque.toml")

                val needWg = mode == "renew_wg" || mode == "renew_all" || !realWg.exists() || realWg.length() < MIN_VALID_TOML_BYTES
                val needMasque = mode == "renew_all" || (mode == "ensure" && (!realMasque.exists() || realMasque.length() < MIN_VALID_TOML_BYTES))

                if (!needWg && !needMasque) {
                    onDone(
                        JSONObject()
                            .put("ok", true)
                            .put("status", JSONObject(getStatusJson(appCtx)))
                            .put("message", "هر دو اکانت رایگان WireGuard و MASQUE از قبل موجود و آماده هستند.")
                    )
                    return@Thread
                }

                if (mode == "ensure") {
                    for (f in listOf(realId, realWg, realMasque)) {
                        if (f.exists() && f.length() >= MIN_VALID_TOML_BYTES) {
                            f.copyTo(File(stageDir, f.name), overwrite = true)
                        }
                    }
                } else if (mode == "renew_wg") {
                    if (realId.exists() && realId.length() >= MIN_VALID_TOML_BYTES) {
                        realId.copyTo(File(stageDir, realId.name), overwrite = true)
                    }
                    if (realMasque.exists() && realMasque.length() >= MIN_VALID_TOML_BYTES) {
                        realMasque.copyTo(File(stageDir, realMasque.name), overwrite = true)
                    }
                }

                val baseCfg = AetherConfig.load(appCtx).copy(
                    activeEngine = "aether",
                    ech = false,
                    fingerprint = "chrome",
                    noize = "firewall",
                    fragment = true,
                    psiphon = "off",
                    tor = "off",
                    peer = "127.0.0.1:9",
                    innerPeer = ""
                )

                fun runProvisionOnce(proto: String, upstreamPort: Int, reprovision: Boolean, timeoutMs: Long): Boolean {
                    if (!running.get()) return false
                    val targetFile = if (proto == "wg") File(stageDir, "aether-wg.toml") else File(stageDir, "aether-masque.toml")
                    val pCfg = baseCfg.copy(
                        protocol = proto,
                        transport = "h2",
                        noize = if (proto == "wg") "balanced" else "firewall",
                        layer1AetherTcpCleanIp = (proto != "wg")
                    )
                    val env = mutableMapOf<String, String>()
                    if (reprovision) env["AETHER_REPROVISION"] = "1"
                    val cmd = pCfg.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = stageDir,
                        socksPort = 10871,
                        forceScanOnly = false,
                        upstreamSocksPort = upstreamPort
                    )
                    val p = try {
                        EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, stageDir, extraEnv = env)
                    } catch (_: Throwable) {
                        return false
                    }
                    activeProc = p
                    var lastProvErr = ""
                    Thread {
                        try {
                            p.inputStream.bufferedReader().use { r ->
                                var line: String?
                                while (r.readLine().also { line = it } != null) {
                                    val l = line ?: continue
                                    if (l.contains("ERROR", true) || l.contains("WARN", true) || l.contains("api:", true)) {
                                        lastProvErr = l.takeLast(140)
                                    }
                                }
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }

                    val deadline = SystemClock.elapsedRealtime() + timeoutMs
                    var delayMs = 200L
                    var ok = false
                    while (running.get() && p.isAlive && SystemClock.elapsedRealtime() < deadline) {
                        if (targetFile.exists() && targetFile.length() >= MIN_VALID_TOML_BYTES) {
                            ok = true
                            break
                        }
                        try { Thread.sleep(delayMs) } catch (_: InterruptedException) { break }
                        delayMs = (delayMs + 100L).coerceAtMost(450L)
                    }
                    killProc(p)
                    activeProc = null
                    val finalOk = ok || (targetFile.exists() && targetFile.length() >= MIN_VALID_TOML_BYTES)
                    if (!finalOk && lastProvErr.isNotBlank()) {
                        VpnStateStore.appendLog("[WARP-Account] ($proto) $lastProvErr")
                    }
                    return finalOk
                }

                fun startBootstrapHelper(useTor: Boolean): Int {
                    if (!running.get()) return 0
                    val bDir = File(appCtx.cacheDir, "warp_bootstrap_helper").apply { mkdirs() }
                    val env = mutableMapOf<String, String>()
                    if (psiphonBin != null) env["AETHER_PSIPHON_BIN"] = psiphonBin.absolutePath
                    if (lyrebirdBin != null) env["AETHER_TOR_PT"] = lyrebirdBin.absolutePath
                    val bCfg = baseCfg.copy(
                        peer = "",
                        psiphon = if (useTor) "off" else "only",
                        psiphonMode = "auto",
                        region = "",
                        tor = if (useTor) "only" else "off",
                        layer1AetherTcpCleanIp = false
                    )
                    val cmd = bCfg.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = bDir,
                        socksPort = HELPER_PROXY_PORT,
                        forceScanOnly = false,
                        psiphonBin = psiphonBin,
                        lyrebirdBin = lyrebirdBin
                    )
                    val hp = try {
                        EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, bDir, extraEnv = env)
                    } catch (_: Throwable) {
                        return 0
                    }
                    helperProc = hp
                    Thread {
                        try { hp.inputStream.bufferedReader().use { r -> while (r.readLine() != null) {} } } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }

                    val waitMs = if (useTor) 38_000L else 22_000L
                    val deadline = SystemClock.elapsedRealtime() + waitMs
                    var delayMs = 250L
                    while (running.get() && hp.isAlive && SystemClock.elapsedRealtime() < deadline) {
                        if (isLocalPortOpen(HELPER_PROXY_PORT) && EndpointScanner.probeSocksLatencyMs(HELPER_PROXY_PORT, 2000) > 0) {
                            return HELPER_PROXY_PORT
                        }
                        try { Thread.sleep(delayMs) } catch (_: InterruptedException) { break }
                        delayMs = (delayMs + 150L).coerceAtMost(600L)
                    }
                    killProc(hp)
                    helperProc = null
                    return 0
                }

                fun ensureTarget(proto: String, label: String, reprov: Boolean): Boolean {
                    onProgress(JSONObject().put("message", "⏳ تلاش ۱: ثبت اکانت $label به‌صورت مستقیم با Fragment..."))
                    if (runProvisionOnce(proto, 0, reprov, 16_000L)) return true
                    if (!running.get()) return false

                    if (VpnStateStore.status == "CONNECTED" && isLocalPortOpen(ZirgozarVpnService.liveSocksPort)) {
                        onProgress(JSONObject().put("message", "⏳ تلاش ۲: ثبت اکانت $label از داخل تونل فعال VPN..."))
                        if (runProvisionOnce(proto, ZirgozarVpnService.liveSocksPort, reprov, 18_000L)) return true
                        if (!running.get()) return false
                    }

                    if (tempBootstrapPort == 0 && psiphonBin != null) {
                        onProgress(JSONObject().put("message", "⏳ تلاش ۳: بالا آوردن پل موقت Psiphon برای ثبت اکانت $label..."))
                        tempBootstrapPort = startBootstrapHelper(useTor = false)
                    }
                    if (tempBootstrapPort > 0 && runProvisionOnce(proto, tempBootstrapPort, reprov, 18_000L)) return true
                    if (!running.get()) return false

                    if (tempBootstrapPort == 0) {
                        onProgress(JSONObject().put("message", "⏳ تلاش ۴: بالا آوردن پل موقت Tor برای ثبت اکانت $label..."))
                        tempBootstrapPort = startBootstrapHelper(useTor = true)
                    }
                    if (tempBootstrapPort > 0 && runProvisionOnce(proto, tempBootstrapPort, reprov, 20_000L)) return true
                    return false
                }

                var wgOk = !needWg
                var mqOk = !needMasque
                val reprovFlag = (mode == "renew_wg" || mode == "renew_all")

                if (needWg) wgOk = ensureTarget("wg", "رایگان WireGuard", reprovFlag)
                if (running.get() && needMasque) mqOk = ensureTarget("masque", "رایگان MASQUE", mode == "renew_all")

                if (!running.get()) return@Thread

                fun commitWithBackup(staged: File, target: File) {
                    if (staged.exists() && staged.length() >= MIN_VALID_TOML_BYTES) {
                        if (target.exists() && target.length() >= MIN_VALID_TOML_BYTES) {
                            try { target.copyTo(File(target.parentFile, "${target.name}.bak"), overwrite = true) } catch (_: Throwable) {}
                        }
                        val tmp = File(target.parentFile, "${target.name}.tmp")
                        staged.copyTo(tmp, overwrite = true)
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                }

                if (wgOk && needWg) commitWithBackup(File(stageDir, "aether-wg.toml"), realWg)
                if (mqOk && needMasque) commitWithBackup(File(stageDir, "aether-masque.toml"), realMasque)
                if ((wgOk && needWg) || (mqOk && needMasque)) {
                    val sId = File(stageDir, "identity.toml")
                    if (sId.exists() && sId.length() >= MIN_VALID_TOML_BYTES && (!realId.exists() || mode == "renew_all")) {
                        commitWithBackup(sId, realId)
                    }
                }

                val overallOk = wgOk && mqOk
                val msg = when {
                    overallOk && mode == "renew_wg" -> "✅ اکانت رایگان جدید WireGuard ساخته و جایگزین شد (نسخه قبلی در .bak حفظ شد)."
                    overallOk -> "✅ اکانت‌های رایگان WARP آماده و ذخیره شدند."
                    wgOk || mqOk -> "⚠️ بخشی از عملیات موفق بود (WG: ${if (wgOk) "تایید" else "ناموفق"} • MASQUE: ${if (mqOk) "تایید" else "ناموفق"})."
                    else -> "❌ ثبت اکانت از مسیر مستقیم و پل اضطراری ناموفق بود؛ اکانت قبلی بدون تغییر باقی ماند."
                }
                VpnStateStore.appendLog("[WARP-Account] $msg")
                onDone(
                    JSONObject()
                        .put("ok", overallOk || wgOk || mqOk)
                        .put("status", JSONObject(getStatusJson(appCtx)))
                        .put("message", msg)
                )
            } catch (t: Throwable) {
                onDone(
                    JSONObject()
                        .put("ok", false)
                        .put("status", JSONObject(getStatusJson(appCtx)))
                        .put("message", "خطا در مدیریت اکانت WARP: ${t.message ?: "نامشخص"}")
                )
            } finally {
                killProc(activeProc); activeProc = null
                killProc(helperProc); helperProc = null
                try { stageDir.deleteRecursively() } catch (_: Throwable) {}
                running.set(false)
            }
        }.apply { name = "WarpAccountManager"; isDaemon = true; start() }
    }
}
