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

    /**
     * Performs a raw SOCKS5 handshake using ATYP=0x03 (Remote DNS) so Android never
     * leaks or fails on local ISP DNS. Returns latency in ms (>0) or -1 on failure.
     */
    fun probeSocksHttp(
        socksPort: Int,
        targetHost: String,
        targetPort: Int,
        httpPath: String,
        useTls: Boolean = false,
        timeoutMs: Int = 4500
    ): Int {
        var rawSock: java.net.Socket? = null
        var ioSock: java.net.Socket? = null
        return try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val sock = java.net.Socket()
            rawSock = sock
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress("127.0.0.1", socksPort), timeoutMs)
            val out = sock.getOutputStream()
            val inp = sock.getInputStream()

            // 1. SOCKS5 Greeting: VER=5, NMETHODS=1, METHOD=0 (No Auth)
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val greet = ByteArray(2)
            if (readExact(inp, greet) < 2 || greet[0] != 0x05.toByte() || greet[1] != 0x00.toByte()) {
                return -1
            }

            // 2. SOCKS5 CONNECT with Remote DNS (ATYP=0x03)
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            val req = ByteArray(7 + hostBytes.size)
            req[0] = 0x05 // VER
            req[1] = 0x01 // CMD = CONNECT
            req[2] = 0x00 // RSV
            req[3] = 0x03 // ATYP = DOMAINNAME (Remote DNS inside tunnel!)
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            out.write(req)
            out.flush()

            // 3. Read SOCKS5 Reply header (VER, REP, RSV, ATYP)
            val repHdr = ByteArray(4)
            if (readExact(inp, repHdr) < 4 || repHdr[0] != 0x05.toByte() || repHdr[1] != 0x00.toByte()) {
                return -1
            }
            val atyp = repHdr[3].toInt() and 0xFF
            val skipLen = when (atyp) {
                0x01 -> 4 + 2 // IPv4 + port
                0x04 -> 16 + 2 // IPv6 + port
                0x03 -> {
                    val dLen = inp.read()
                    if (dLen < 0) return -1
                    dLen + 2
                }
                else -> return -1
            }
            if (readExact(inp, ByteArray(skipLen)) < skipLen) return -1

            // 4. Optional TLS wrap over established SOCKS5 tunnel
            val activeSock: java.net.Socket = if (useTls) {
                val sslFactory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
                val sslSock = sslFactory.createSocket(sock, targetHost, targetPort, true) as javax.net.ssl.SSLSocket
                sslSock.soTimeout = timeoutMs
                sslSock.startHandshake()
                sslSock
            } else {
                sock
            }
            ioSock = activeSock

            // 5. Send lightweight HTTP HEAD request
            val httpReq = "HEAD $httpPath HTTP/1.1\r\nHost: $targetHost\r\nUser-Agent: Soomali/14.6\r\nConnection: close\r\n\r\n"
            activeSock.getOutputStream().write(httpReq.toByteArray(Charsets.US_ASCII))
            activeSock.getOutputStream().flush()

            val respBuf = ByteArray(64)
            val n = activeSock.getInputStream().read(respBuf)
            if (n <= 0) return -1
            val statusLine = String(respBuf, 0, n, Charsets.US_ASCII)
            if (statusLine.startsWith("HTTP/1.") || statusLine.startsWith("HTTP/2")) {
                val ms = (android.os.SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
                ms
            } else {
                -1
            }
        } catch (_: Throwable) {
            -1
        } finally {
            try { ioSock?.close() } catch (_: Throwable) {}
            try { rawSock?.close() } catch (_: Throwable) {}
        }
    }

    private fun readExact(inp: java.io.InputStream, buf: ByteArray): Int {
        var offset = 0
        while (offset < buf.size) {
            val r = inp.read(buf, offset, buf.size - offset)
            if (r <= 0) return offset
            offset += r
        }
        return offset
    }

    fun probeSocksLatencyMs(port: Int, timeoutMs: Int = 2000): Int {
        val exec = java.util.concurrent.Executors.newFixedThreadPool(2)
        val cs = java.util.concurrent.ExecutorCompletionService<Int>(exec)
        val f1 = cs.submit {
            probeSocksHttp(port, "cp.cloudflare.com", 80, "/generate_204", useTls = false, timeoutMs = timeoutMs)
        }
        val f2 = cs.submit {
            probeSocksHttp(port, "www.gstatic.com", 80, "/generate_204", useTls = false, timeoutMs = timeoutMs)
        }
        return try {
            val deadlineNs = System.nanoTime() + (timeoutMs + 250L) * 1_000_000L
            for (i in 0 until 2) {
                val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(10L)
                val done = cs.poll(remMs, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                val ms = try { done.get() } catch (_: Throwable) { -1 }
                if (ms > 0) {
                    f1.cancel(true); f2.cancel(true)
                    return ms
                }
            }
            -1
        } catch (_: Throwable) {
            -1
        } finally {
            f1.cancel(true); f2.cancel(true)
            exec.shutdownNow()
        }
    }

    fun verifySocksConnectivity(port: Int): Boolean {
        return probeSocksLatencyMs(port, 2500) > 0
    }

    fun parseHostPort(endpoint: String): Pair<String, Int>? {
        val ep = endpoint.trim()
        if (!ep.contains(":")) return null
        val host: String
        val port: Int
        if (ep.startsWith("[")) {
            val endBracket = ep.indexOf("]")
            if (endBracket <= 1) return null
            host = ep.substring(1, endBracket)
            port = ep.substring(endBracket + 2).toIntOrNull() ?: 443
        } else {
            host = ep.substringBeforeLast(":")
            port = ep.substringAfterLast(":").toIntOrNull() ?: 443
        }
        if (host.isBlank() || port !in 1..65535) return null
        return host to port
    }

    fun preFlightTcpCheck(endpoint: String, timeoutMs: Int = 700): Int {
        val (host, port) = parseHostPort(endpoint) ?: return -1
        return try {
            val t0 = System.nanoTime()
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
            }
            ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            -1
        }
    }

    fun preFlightTlsSniCheck(
        endpoint: String,
        sni: String = "cloudflareaccess.com",
        timeoutMs: Int = 1200
    ): Int {
        val (host, port) = parseHostPort(endpoint) ?: return -1
        var rawSock: Socket? = null
        var sslSock: javax.net.ssl.SSLSocket? = null
        return try {
            val t0 = System.nanoTime()
            val s = Socket()
            rawSock = s
            s.soTimeout = timeoutMs
            s.connect(InetSocketAddress(host, port), timeoutMs)
            val sf = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
            val wrapped = sf.createSocket(s, sni, port, true) as javax.net.ssl.SSLSocket
            sslSock = wrapped
            wrapped.soTimeout = timeoutMs
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                val params = wrapped.sslParameters
                params.serverNames = listOf(javax.net.ssl.SNIHostName(sni))
                wrapped.sslParameters = params
            }
            wrapped.startHandshake()
            ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            -1
        } finally {
            try { sslSock?.close() } catch (_: Throwable) {}
            try { rawSock?.close() } catch (_: Throwable) {}
        }
    }

    fun filterReachableEndpointsParallel(endpoints: List<String>, timeoutMs: Int = 700): List<String> {
        val distinct = endpoints.map { it.trim() }.filter { it.contains(":") }.distinct()
        if (distinct.size <= 1) return distinct
        val exec = java.util.concurrent.Executors.newFixedThreadPool(distinct.size.coerceAtMost(6))
        return try {
            val futures = distinct.map { ep ->
                ep to exec.submit<Int> { preFlightTcpCheck(ep, timeoutMs) }
            }
            val reachable = mutableListOf<Pair<String, Int>>()
            for ((ep, f) in futures) {
                val ms = try { f.get(timeoutMs + 300L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) { -1 }
                if (ms > 0) reachable.add(ep to ms)
            }
            if (reachable.isNotEmpty()) reachable.sortedBy { it.second }.map { it.first } else distinct
        } catch (_: Throwable) {
            distinct
        } finally {
            exec.shutdownNow()
        }
    }

    fun filterReachableEndpointsWithTlsFallback(
        endpoints: List<String>,
        sni: String = "cloudflareaccess.com",
        tcpTimeoutMs: Int = 700,
        tlsTimeoutMs: Int = 1200
    ): List<String> {
        val tcpOk = filterReachableEndpointsParallel(endpoints, tcpTimeoutMs)
        if (tcpOk.isEmpty()) return endpoints
        val exec = java.util.concurrent.Executors.newFixedThreadPool(tcpOk.size.coerceAtMost(5))
        return try {
            val futures = tcpOk.map { ep ->
                ep to exec.submit<Int> { preFlightTlsSniCheck(ep, sni, tlsTimeoutMs) }
            }
            val tlsOk = mutableListOf<Pair<String, Int>>()
            for ((ep, f) in futures) {
                val ms = try { f.get(tlsTimeoutMs + 350L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Throwable) { -1 }
                if (ms > 0) tlsOk.add(ep to ms)
            }
            if (tlsOk.isNotEmpty()) tlsOk.sortedBy { it.second }.map { it.first } else tcpOk
        } catch (_: Throwable) {
            tcpOk
        } finally {
            exec.shutdownNow()
        }
    }

    // ---- Pool 1: TCP/443 MASQUE H2 Clean IPs ----
    private const val WARM_PREFS = "zirgozar_warm_pool_v12"
    private val DEFAULT_WARM_ENDPOINTS = SurvivalLayersManager.OFFLINE_CLEAN_IPS

    fun getWarmPool(context: Context): List<String> {
        val sp = context.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("pool", "") ?: ""
        val list = raw.split(",").map { it.trim() }
            .filter { it.contains(":") && !SurvivalLayersManager.isWireGuardRange(it) }
        return if (list.isEmpty()) DEFAULT_WARM_ENDPOINTS else list.distinct().take(8)
    }

    fun getWarmPoolJson(context: Context): String {
        val arr = org.json.JSONArray()
        getWarmPool(context).forEach { arr.put(it) }
        return arr.toString()
    }

    fun normalizeEndpointInput(raw: String): String? {
        val t = raw.trim()
        if (t.isBlank() || t.startsWith("127.")) return null
        val candidate = if (t.contains(":")) t else "$t:443"
        return if (isValidEndpoint(candidate)) candidate else null
    }

    fun recordWarmEndpoint(context: Context, endpoint: String) {
        val ep = normalizeEndpointInput(endpoint) ?: return
        if (SurvivalLayersManager.isWireGuardRange(ep)) {
            recordWgWarmEndpoint(context, ep)
            return
        }
        val cur = getWarmPool(context).filter { it != ep }
        val updated = (listOf(ep) + cur).take(8)
        context.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
            .edit().putString("pool", updated.joinToString(",")).apply()
    }

    fun removeWarmEndpoint(context: Context, endpoint: String): List<String> {
        val ep = endpoint.trim()
        val updated = getWarmPool(context).filter { it != ep }
        context.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
            .edit().putString("pool", updated.joinToString(",")).apply()
        return getWarmPool(context)
    }

    fun rotateWarmEndpoint(context: Context, currentPeer: String): String {
        val pool = getWarmPool(context)
        val idx = pool.indexOf(currentPeer.trim())
        return pool[(idx + 1) % pool.size]
    }

    // ---- Pool 2: Dedicated WireGuard UDP Endpoints ----
    private const val WG_WARM_PREFS = "zirgozar_wg_warm_pool_v14"
    private val DEFAULT_WG_WARM_ENDPOINTS = SurvivalLayersManager.OFFLINE_WG_UDP_ENDPOINTS

    fun getWgWarmPool(context: Context): List<String> {
        val sp = context.getSharedPreferences(WG_WARM_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString("pool", "") ?: ""
        val list = raw.split(",").map { it.trim() }.filter { it.contains(":") }
        return if (list.isEmpty()) DEFAULT_WG_WARM_ENDPOINTS else list.distinct().take(8)
    }

    fun getWgWarmPoolJson(context: Context): String {
        val arr = org.json.JSONArray()
        getWgWarmPool(context).forEach { arr.put(it) }
        return arr.toString()
    }

    fun normalizeWgEndpointInput(raw: String): String? {
        val t = raw.trim()
        if (t.isBlank() || t.startsWith("127.")) return null
        val candidate = if (t.contains(":")) t else "$t:894"
        return if (isValidEndpoint(candidate)) candidate else null
    }

    fun recordWgWarmEndpoint(context: Context, endpoint: String) {
        val ep = normalizeWgEndpointInput(endpoint) ?: return
        val cur = getWgWarmPool(context).filter { it != ep }
        val updated = (listOf(ep) + cur).take(8)
        context.getSharedPreferences(WG_WARM_PREFS, Context.MODE_PRIVATE)
            .edit().putString("pool", updated.joinToString(",")).apply()
    }

    fun removeWgWarmEndpoint(context: Context, endpoint: String): List<String> {
        val ep = endpoint.trim()
        val updated = getWgWarmPool(context).filter { it != ep }
        context.getSharedPreferences(WG_WARM_PREFS, Context.MODE_PRIVATE)
            .edit().putString("pool", updated.joinToString(",")).apply()
        return getWgWarmPool(context)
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
