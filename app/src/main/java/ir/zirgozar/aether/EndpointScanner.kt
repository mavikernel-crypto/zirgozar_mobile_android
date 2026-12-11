package ir.zirgozar.aether

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern

object EndpointScanner {
    @Volatile var state: String = "idle"
    @Volatile var message: String = ""
    @Volatile var foundOuter: String = ""
    @Volatile var foundInner: String = ""

    private var scanProcess: Process? = null
    private var scanThread: Thread? = null
    @Volatile private var cancelled = false
    private val scanLogs = CopyOnWriteArrayList<String>()

    private const val SCAN_PORT = 10828

    private val P_MASQUE = Pattern.compile("selected MASQUE gateway (\\S+)")
    private val P_WG = Pattern.compile("selected WireGuard endpoint (\\S+)")
    private val P_GOOL = Pattern.compile("gool ready: masque (\\S+) carries wireguard (\\S+)")
    private val P_MIM = Pattern.compile("masque-in-masque ready: (\\S+) \\(outer\\) and (\\S+) \\(inner\\)")
    private val P_WIW = Pattern.compile("using cloudflare edge (\\S+) \\(outer\\) and (\\S+) \\(inner\\)")
    private val P_ADDR = Pattern.compile("^(\\[[0-9a-fA-F:]+\\]|[0-9.]+):[0-9]+$")

    private fun isValidEndpoint(ep: String?): Boolean = !ep.isNullOrBlank() && P_ADDR.matcher(ep).matches()

    fun startScan(context: Context, draftJson: String) {
        if (state == "running") return
        cancelled = false
        state = "running"
        message = "در حال اسکن و پیدا کردن سالم‌ترین اندپوینت کلودفلر..."
        foundOuter = ""
        foundInner = ""
        scanLogs.clear()

        val appCtx = context.applicationContext
        val cfg = try {
            AetherConfig.fromJson(draftJson).also { AetherConfig.save(appCtx, it) }
        } catch (_: Throwable) {
            AetherConfig.load(appCtx)
        }

        scanThread = Thread {
            try {
                val aetherBin = CoreManager.resolveBinary(appCtx, "aether")
                    ?: throw IllegalStateException("هسته Aether یافت نشد.")
                val stateDir = File(appCtx.filesDir, "aether_state").apply { mkdirs() }
                val cmd = cfg.buildAetherCommand(aetherBin, stateDir, SCAN_PORT, forceScanOnly = true)

                scanLogs.add("[Scan] شروع اسکن اندپوینت (${cfg.protocol.uppercase()} / ${cfg.transport.uppercase()})...")
                val proc = startBinaryWithFallback(appCtx, "aether", cmd, stateDir)
                scanProcess = proc

                Thread {
                    try {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                val l = line ?: continue
                                scanLogs.add(l)
                                while (scanLogs.size > 120) scanLogs.removeAt(0)
                                parseEndpointFromLine(cfg.protocol, l)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }.start()

                val deadline = System.currentTimeMillis() + 180_000L
                var verified = false
                while (!cancelled && proc.isAlive && System.currentTimeMillis() < deadline) {
                    if (foundOuter.isNotBlank() && isPortOpen(SCAN_PORT)) {
                        if (verifySocksConnectivity(SCAN_PORT)) {
                            verified = true
                            break
                        }
                    }
                    Thread.sleep(1000)
                }

                if (cancelled) {
                    state = "cancelled"
                    message = "اسکن اندپوینت متوقف شد."
                } else if (verified && foundOuter.isNotBlank()) {
                    val updated = cfg.copy(peer = foundOuter, innerPeer = foundInner)
                    AetherConfig.save(appCtx, updated)
                    state = "found"
                    message = "اندپوینت سالم پیدا و روی تنظیمات اعمال شد!"
                    scanLogs.add("[OK] Endpoint verified: $foundOuter")
                } else {
                    state = "error"
                    message = "اندپوینت سالمی پیدا نشد. بستر انتقال (H2/H3) یا حالت اسکن را تغییر دهید."
                }
            } catch (t: Throwable) {
                if (!cancelled) {
                    state = "error"
                    message = t.message ?: "خطا در اجرای اسکن اندپوینت"
                    scanLogs.add("[Error] ${t.message}")
                }
            } finally {
                try { scanProcess?.let { p -> p.destroy(); if (!p.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroyForcibly() }; scanProcess = null } catch (_: Throwable) {}
            }
        }.apply { start() }
    }

    fun startBinaryWithFallback(context: Context, coreId: String, cmd: List<String>, workDir: File, extraEnv: Map<String, String> = emptyMap()): Process {
        return try {
            ProcessBuilder(cmd).apply {
                directory(workDir)
                redirectErrorStream(true)
                environment().putAll(extraEnv)
            }.start()
        } catch (t: Throwable) {
            val spec = CoreManager.CORES.find { it.id == coreId }
            val bundled = if (spec != null) File(context.applicationInfo.nativeLibraryDir, spec.libName) else null
            if (bundled != null && bundled.exists() && cmd[0] != bundled.absolutePath) {
                val fallbackCmd = cmd.toMutableList().apply { set(0, bundled.absolutePath) }
                ProcessBuilder(fallbackCmd).apply {
                    directory(workDir)
                    redirectErrorStream(true)
                    environment().putAll(extraEnv)
                }.start()
            } else throw t
        }
    }

    fun cancelScan() {
        cancelled = true
        try { scanProcess?.let { p -> p.destroy(); if (!p.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroyForcibly() }; scanProcess = null } catch (_: Throwable) {}
        if (state == "running") {
            state = "cancelled"
            message = "اسکن لغو شد."
        }
    }

    private fun parseEndpointFromLine(proto: String, line: String) {
        when (proto) {
            "masque" -> { val m = P_MASQUE.matcher(line); if (m.find() && isValidEndpoint(m.group(1))) foundOuter = m.group(1) ?: "" }
            "wg" -> { val m = P_WG.matcher(line); if (m.find() && isValidEndpoint(m.group(1))) foundOuter = m.group(1) ?: "" }
            "wg-over-masque" -> {
                val m = P_GOOL.matcher(line)
                if (m.find() && isValidEndpoint(m.group(1))) { foundOuter = m.group(1) ?: ""; foundInner = m.group(2) ?: "" }
            }
            "mim" -> {
                val m = P_MIM.matcher(line)
                if (m.find() && isValidEndpoint(m.group(1)) && isValidEndpoint(m.group(2))) { foundOuter = m.group(1) ?: ""; foundInner = m.group(2) ?: "" }
            }
            "gool" -> {
                val m = P_WIW.matcher(line)
                if (m.find() && isValidEndpoint(m.group(1)) && isValidEndpoint(m.group(2))) { foundOuter = m.group(1) ?: ""; foundInner = m.group(2) ?: "" }
            }
        }
    }

    private fun isPortOpen(port: Int): Boolean {
        return try {
            Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 300); true }
        } catch (_: Throwable) { false }
    }

    fun verifySocksConnectivity(port: Int): Boolean {
        return try {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
            val conn = (URL("https://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 4500
                requestMethod = "GET"
            }
            val code = conn.responseCode
            conn.disconnect()
            code == 204 || code == 200
        } catch (_: Throwable) { false }
    }

    private const val WARM_PREFS = "zirgozar_warm_pool_v12"
    private val DEFAULT_WARM_ENDPOINTS = listOf(
        "162.159.198.231:443",
        "162.159.198.175:443",
        "162.159.198.227:443"
    )

    fun getWarmPool(context: Context): List<String> {
        val sp = context.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("pool", "") ?: ""
        val list = raw.split(",").map { it.trim() }.filter { it.contains(":") }
        return if (list.isEmpty()) DEFAULT_WARM_ENDPOINTS else list.take(3)
    }

    fun recordWarmEndpoint(context: Context, endpoint: String) {
        val ep = endpoint.trim()
        if (!ep.contains(":") || ep.startsWith("127.")) return
        val cur = getWarmPool(context).filter { it != ep }
        val updated = (listOf(ep) + cur).take(3)
        context.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
            .edit().putString("pool", updated.joinToString(",")).apply()
    }

    fun rotateWarmEndpoint(context: Context, currentPeer: String): String {
        val pool = getWarmPool(context)
        val idx = pool.indexOf(currentPeer.trim())
        return pool[(idx + 1) % pool.size]
    }

    fun getStatusJson(): String {
        return JSONObject().apply {
            put("state", state)
            put("running", state == "running")
            put("message", message)
            put("outer", foundOuter)
            put("inner", foundInner)
            put("logs", scanLogs.takeLast(14).joinToString("\n"))
        }.toString()
    }
}
