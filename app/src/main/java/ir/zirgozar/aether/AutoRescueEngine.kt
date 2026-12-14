package ir.zirgozar.aether

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Turbo Headless Auto-Rescue Engine (v14.0):
 * - Runs lightweight isolated probes on temp ports (10841, 10845, 10849) WITHOUT
 *   repeatedly tearing down or flickering the Android VPN/TUN service!
 * - Pre-Flight TCP/443 check (<1s) eliminates dead Cloudflare IPs before launching cores.
 * - ISP Winner Cache tests the last winning method for the current operator FIRST.
 * - Smart Early-Exit skips slow Psiphon-Only / Tor stages once 2+ fast paths (<=600ms) are confirmed.
 */
object AutoRescueEngine {

    private val RESCUE_PORTS = intArrayOf(10841, 10845, 10849)
    private const val EARLY_EXIT_FAST_COUNT = 2
    private const val EARLY_EXIT_MAX_PING_MS = 600

    private val running = AtomicBoolean(false)
    private val activeProcesses = CopyOnWriteArrayList<Process>()

    enum class ProbeKind { XRAY_LINK, SINGBOX_LINK, AETHER_CONFIG }

    data class RescueCandidate(
        val id: String,
        val title: String,
        val detail: String,
        val maxWaitSec: Int,
        val isHeavy: Boolean,
        val probeKind: ProbeKind,
        val rawLink: String = "",
        val aetherCfg: AetherConfig? = null,
        val isPatterniha: Boolean = false,
        val apply: () -> Unit
    )

    private val candidateMap = ConcurrentHashMap<String, RescueCandidate>()

    fun isRunning(): Boolean = running.get()

    fun getCandidate(id: String): RescueCandidate? = candidateMap[id]

    fun stop() {
        running.set(false)
        killAllActiveProcesses()
    }

    private fun killProcess(p: Process?) {
        if (p == null) return
        activeProcesses.remove(p)
        try {
            p.destroy()
            if (!p.waitFor(500, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
            }
        } catch (_: Throwable) {}
    }

    private fun killAllActiveProcesses() {
        val snapshot = activeProcesses.toList()
        activeProcesses.clear()
        for (p in snapshot) {
            try {
                p.destroy()
                if (!p.waitFor(400, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                }
            } catch (_: Throwable) {}
        }
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 300)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun prepareSlotStateDir(appCtx: Context, mainStateDir: File, slotIdx: Int): File {
        val slotDir = File(appCtx.cacheDir, "rescue_slot_$slotIdx").apply { mkdirs() }
        for (fname in listOf("identity.toml", "aether-masque.toml", "aether-wg.toml")) {
            val src = File(mainStateDir, fname)
            val dst = File(slotDir, fname)
            if (src.exists() && (!dst.exists() || src.lastModified() > dst.lastModified())) {
                try { src.copyTo(dst, overwrite = true) } catch (_: Throwable) {}
            }
        }
        return slotDir
    }

    private fun probeHeadless(
        appCtx: Context,
        cand: RescueCandidate,
        slotIdx: Int,
        mainStateDir: File,
        aetherBin: File?,
        psiphonBin: File?,
        lyrebirdBin: File?,
        aetherEnv: Map<String, String>
    ): Int {
        val port = RESCUE_PORTS[slotIdx % RESCUE_PORTS.size]
        var proc: Process? = null
        var tmpFile: File? = null
        return try {
            when (cand.probeKind) {
                ProbeKind.XRAY_LINK -> {
                    val outbound = TrafficManager.parseXrayOutbound(cand.rawLink) ?: return -1
                    val coreId = if (cand.isPatterniha) "xray_patterniha" else "xray"
                    val bin = CoreManager.resolveBinary(appCtx, coreId)
                        ?: CoreManager.resolveBinary(appCtx, "xray")
                        ?: return -1
                    val cfgJson = JSONObject().apply {
                        put("log", JSONObject().put("loglevel", "none"))
                        put("inbounds", JSONArray().put(JSONObject().apply {
                            put("listen", "127.0.0.1")
                            put("port", port)
                            put("protocol", "socks")
                            put("settings", JSONObject().put("auth", "noauth").put("udp", false))
                        }))
                        put("outbounds", JSONArray().put(outbound))
                    }
                    tmpFile = File(appCtx.cacheDir, "rescue-xray-$port.json").apply { writeText(cfgJson.toString()) }
                    proc = EndpointScanner.startBinaryWithFallback(
                        appCtx, coreId,
                        listOf(bin.absolutePath, "run", "-c", tmpFile!!.absolutePath),
                        appCtx.cacheDir,
                        extraEnv = mapOf("GOMAXPROCS" to "1", "GOMEMLIMIT" to "20MiB", "GOGC" to "25")
                    )
                }
                ProbeKind.SINGBOX_LINK -> {
                    val sbBin = CoreManager.resolveBinary(appCtx, "singbox") ?: return -1
                    val sbJson = SingBoxConfigBuilder.buildConfig(cand.rawLink, port) ?: return -1
                    tmpFile = File(appCtx.cacheDir, "rescue-sb-$port.json").apply { writeText(sbJson) }
                    proc = EndpointScanner.startBinaryWithFallback(
                        appCtx, "singbox",
                        listOf(sbBin.absolutePath, "run", "-c", tmpFile!!.absolutePath),
                        appCtx.cacheDir,
                        extraEnv = mapOf("GOMAXPROCS" to "1", "GOMEMLIMIT" to "24MiB", "GOGC" to "25")
                    )
                }
                ProbeKind.AETHER_CONFIG -> {
                    val bin = aetherBin ?: return -1
                    val ac = cand.aetherCfg ?: return -1
                    val slotDir = prepareSlotStateDir(appCtx, mainStateDir, slotIdx % RESCUE_PORTS.size)
                    val cmd = ac.buildAetherCommand(
                        aetherBin = bin,
                        stateDir = slotDir,
                        socksPort = port,
                        forceScanOnly = false,
                        psiphonBin = psiphonBin,
                        lyrebirdBin = lyrebirdBin
                    )
                    proc = EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, slotDir, extraEnv = aetherEnv)
                }
            }

            val activeP = proc ?: return -1
            activeProcesses.add(activeP)

            // Drain stdout silently so child process buffer never blocks
            Thread {
                try {
                    activeP.inputStream.bufferedReader().use { r ->
                        while (r.readLine() != null) { /* drain */ }
                    }
                } catch (_: Throwable) {}
            }.apply { isDaemon = true; start() }

            var latencyMs = -1
            for (sec in 1..cand.maxWaitSec) {
                if (!running.get() || !activeP.isAlive) break
                try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                if (isLocalPortOpen(port)) {
                    val ms = EndpointScanner.probeSocksLatencyMs(port, 4000)
                    if (ms > 0) {
                        latencyMs = ms
                        break
                    }
                }
            }
            latencyMs
        } catch (_: Throwable) {
            -1
        } finally {
            killProcess(proc)
            try { tmpFile?.delete() } catch (_: Throwable) {}
        }
    }

    fun startRescue(
        context: Context,
        onProgress: (JSONObject) -> Unit,
        onDone: (JSONObject) -> Unit
    ) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext

        Thread {
            try {
                candidateMap.clear()

                // Wait briefly if VPN is currently disconnecting so probes hit the real underlying ISP
                var waitedMs = 0
                while (running.get() && (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") && waitedMs < 3500) {
                    try { Thread.sleep(250L) } catch (_: InterruptedException) { break }
                    waitedMs += 250
                }
                if (!running.get()) return@Thread

                val cfg = AetherConfig.load(appCtx)
                val isp = IspTuner.detectAndRecommend(appCtx)
                val activeNodes = SubscriptionManager.loadActiveNodes(appCtx)
                val aetherBin = CoreManager.resolveBinary(appCtx, "aether")
                val psiphonBin = File(appCtx.applicationInfo.nativeLibraryDir, "libpsiphon.so").takeIf { it.exists() }
                val lyrebirdBin = File(appCtx.applicationInfo.nativeLibraryDir, "liblyrebird.so").takeIf { it.exists() }
                val aetherEnv = mutableMapOf<String, String>()
                if (psiphonBin != null) aetherEnv["AETHER_PSIPHON_BIN"] = psiphonBin.absolutePath
                if (lyrebirdBin != null) aetherEnv["AETHER_TOR_PT"] = lyrebirdBin.absolutePath
                val mainStateDir = File(appCtx.filesDir, "aether_state").apply { mkdirs() }

                onProgress(
                    JSONObject()
                        .put("step", 0)
                        .put("total", 1)
                        .put("working", JSONArray())
                        .put("message", "⚡ غربالگری فوری TCP/443 و آماده‌سازی تست بدون قطع‌ووصلی VPN (${isp.displayName})...")
                )

                // Optimization #2: Pre-Flight TCP/443 Check on Clean Cloudflare IPs (<1s)
                val rawPool = (EndpointScanner.getWarmPool(appCtx) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
                    .map { it.trim() }
                    .filter { it.contains(":") && !it.startsWith("162.159.192.") }
                    .distinct()
                val cleanIps = EndpointScanner.filterReachableEndpointsParallel(rawPool, 800).take(5)
                if (!running.get()) return@Thread

                val fastPlan = mutableListOf<RescueCandidate>()
                val heavyPlan = mutableListOf<RescueCandidate>()

                // 1) Top 3 subscription nodes (Headless Xray / sing-box / Aether probe)
                val rankedNodes = activeNodes.sortedWith(
                    compareByDescending<ProxyNode> { it.pinned }
                        .thenBy { it.pingMs <= 0 }
                        .thenBy { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }
                ).take(3)

                rankedNodes.forEachIndexed { idx, node ->
                    val tag = if (node.pinned) "پین‌شده" else "سرور برتر ${idx + 1}"
                    val link = node.link.trim()
                    val isAetherLink = link.startsWith("aether://", ignoreCase = true)
                    val isSb = SingBoxConfigBuilder.isSingBoxInput(link) || node.proto == "SINGBOX-JSON"
                    val isPat = link.contains("fm=", true) || link.contains("security=none", true)
                    val parsedAether = if (isAetherLink) AetherConfig.parseAetherUri(link, cfg) else null

                    if (node.proto != "CLASH-YAML" && (!isAetherLink || parsedAether != null)) {
                        fastPlan.add(
                            RescueCandidate(
                                id = "sub_$idx",
                                title = "اشتراک ($tag)",
                                detail = node.name,
                                maxWaitSec = 8,
                                isHeavy = false,
                                probeKind = when {
                                    isAetherLink -> ProbeKind.AETHER_CONFIG
                                    isSb -> ProbeKind.SINGBOX_LINK
                                    else -> ProbeKind.XRAY_LINK
                                },
                                rawLink = link,
                                aetherCfg = parsedAether,
                                isPatterniha = isPat,
                                apply = { SubscriptionManager.activateNode(appCtx, node.id) }
                            )
                        )
                    }
                }

                // 2) Layer 2: Personal Worker XHTTP
                if (cfg.layer2WorkerXhttp && cfg.workerXhttpLink.isNotBlank()) {
                    val firstClean = cleanIps.firstOrNull() ?: "162.159.198.231:443"
                    val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(cfg.workerXhttpLink, firstClean)
                    fastPlan.add(
                        RescueCandidate(
                            id = "layer2_worker",
                            title = "لایه ۲: Worker XHTTP",
                            detail = "IP تمیز ${SurvivalLayersManager.extractHostOnly(firstClean)}",
                            maxWaitSec = 9,
                            isHeavy = false,
                            probeKind = ProbeKind.XRAY_LINK,
                            rawLink = injected,
                            apply = {
                                val cur = AetherConfig.load(appCtx)
                                AetherConfig.save(
                                    appCtx,
                                    cur.copy(
                                        activeEngine = "xray",
                                        customNodeLink = injected,
                                        selectedNodeLabel = "Worker XHTTP (${SurvivalLayersManager.extractHostOnly(firstClean)})"
                                    )
                                )
                            }
                        )
                    )
                }

                // 3) Layer 1: Top 4 Reachable Clean Cloudflare IPs on Aether TCP/443 (MASQUE H2)
                if (cfg.layer1AetherTcpCleanIp) {
                    cleanIps.take(4).forEachIndexed { idx, ep ->
                        val aCfg = cfg.copy(
                            activeEngine = "aether",
                            protocol = "masque",
                            transport = "h2",
                            peer = ep,
                            sni = "cloudflareaccess.com",
                            fragment = false,
                            ech = false,
                            fingerprint = "chrome",
                            psiphon = "off",
                            tor = "off",
                            layer1AetherTcpCleanIp = true,
                            selectedNodeLabel = "Aether TCP/443 ($ep)"
                        )
                        fastPlan.add(
                            RescueCandidate(
                                id = "layer1_ip_$idx",
                                title = "لایه ۱: Aether TCP/443 (IP ${idx + 1}/${cleanIps.take(4).size})",
                                detail = ep,
                                maxWaitSec = 9,
                                isHeavy = false,
                                probeKind = ProbeKind.AETHER_CONFIG,
                                aetherCfg = aCfg,
                                apply = { AetherConfig.save(appCtx, aCfg) }
                            )
                        )
                    }
                }

                // 4a) Heavy Wave: Chained Aether H2 + Psiphon
                val bestPsiEdge = cleanIps.firstOrNull() ?: "162.159.198.231:443"
                if (psiphonBin != null) {
                    val psiChainCfg = cfg.copy(
                        activeEngine = "aether",
                        protocol = "masque",
                        transport = "h2",
                        peer = bestPsiEdge,
                        sni = "cloudflareaccess.com",
                        fragment = false,
                        ech = false,
                        fingerprint = "chrome",
                        psiphon = "chain",
                        psiphonMode = "auto",
                        region = "",
                        tor = "off",
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "Aether + Psiphon Chain (Auto-Rescue)"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "psiphon_chain",
                            title = "مسیر زنجیره‌ای Aether + Psiphon",
                            detail = "$bestPsiEdge → Psiphon (Auto)",
                            maxWaitSec = 25,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = psiChainCfg,
                            apply = { AetherConfig.save(appCtx, psiChainCfg) }
                        )
                    )

                    // 4b) Heavy Wave: Standalone Psiphon
                    val psiOnlyCfg = cfg.copy(
                        activeEngine = "aether",
                        psiphon = "only",
                        psiphonMode = "auto",
                        region = "",
                        tor = "off",
                        ech = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Psiphon Standalone (Auto-Rescue)"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "psiphon_only",
                            title = "مسیر مستقل Psiphon",
                            detail = "Psiphon Only (Auto / بدون کلودفلر)",
                            maxWaitSec = 28,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = psiOnlyCfg,
                            apply = { AetherConfig.save(appCtx, psiOnlyCfg) }
                        )
                    )
                }

                // 5) Heavy Wave: Layer 4 Tor Survival
                if (cfg.layer4TorPtSurvival) {
                    val torCfg = cfg.copy(
                        activeEngine = "aether",
                        psiphon = "off",
                        tor = "only",
                        ech = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Tor Survival (Auto-Rescue)"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "layer4_tor",
                            title = "لایه ۴: شبکه Tor",
                            detail = "خط آخر بقا (مسیر مستقیم/پل)",
                            maxWaitSec = 38,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = torCfg,
                            apply = { AetherConfig.save(appCtx, torCfg) }
                        )
                    )
                }

                // Optimization #5: ISP Winner Cache prioritization!
                val cachedWinner = IspWinnerCache.getWinnerId(appCtx, "rescue", isp.ispKey)
                val orderedFast = IspWinnerCache.prioritizeByWinner(fastPlan, cachedWinner) { it.id }
                val orderedHeavy = IspWinnerCache.prioritizeByWinner(heavyPlan, cachedWinner) { it.id }
                val allCandidates = orderedFast + orderedHeavy
                allCandidates.forEach { candidateMap[it.id] = it }

                val total = allCandidates.size
                val workingList = CopyOnWriteArrayList<JSONObject>()
                val completedCount = AtomicInteger(0)

                fun buildWorkingArray(): JSONArray {
                    val arr = JSONArray()
                    workingList.sortedBy { it.optInt("pingMs", 99999) }.forEach { arr.put(it) }
                    return arr
                }

                fun runBatchParallel(batch: List<RescueCandidate>, concurrency: Int) {
                    if (batch.isEmpty() || !running.get()) return
                    val chunks = batch.chunked(concurrency.coerceIn(1, RESCUE_PORTS.size))
                    for (chunk in chunks) {
                        if (!running.get()) break
                        val exec = Executors.newFixedThreadPool(chunk.size)
                        try {
                            val futures = chunk.mapIndexed { slotIdx, cand ->
                                exec.submit {
                                    if (!running.get()) return@submit
                                    val ms = probeHeadless(appCtx, cand, slotIdx, mainStateDir, aetherBin, psiphonBin, lyrebirdBin, aetherEnv)
                                    val doneNow = completedCount.incrementAndGet()
                                    if (!running.get()) return@submit
                                    if (ms > 0) {
                                        val item = JSONObject()
                                            .put("id", cand.id)
                                            .put("title", cand.title)
                                            .put("detail", cand.detail)
                                            .put("pingMs", ms)
                                        workingList.add(item)
                                        VpnStateStore.appendLog("[Auto-Rescue] ✅ تایید شد (Headless): ${cand.title} (${cand.detail}) — ${ms}ms")
                                    } else {
                                        VpnStateStore.appendLog("[Auto-Rescue] ❌ ${cand.title} پاسخ نداد.")
                                    }
                                    onProgress(
                                        JSONObject()
                                            .put("step", doneNow)
                                            .put("total", total)
                                            .put("working", buildWorkingArray())
                                            .put("message", "⚡ تست موازی بدون ری‌استارت VPN ($doneNow از $total) — فعال: ${workingList.size}")
                                    )
                                }
                            }
                            for (f in futures) {
                                try { f.get() } catch (_: Throwable) {}
                            }
                        } finally {
                            exec.shutdownNow()
                        }
                    }
                }

                VpnStateStore.appendLog("[Auto-Rescue] ⚡ شروع شکارچی توربو (Headless Parallel) روی ${isp.displayName}...")
                runBatchParallel(orderedFast, 3)

                // Optimization #3: Smart Early-Exit — skip slow Psiphon/Tor if 2+ fast paths (<=600ms) already found!
                val fastWins = workingList.count { it.optInt("pingMs", 99999) in 1..EARLY_EXIT_MAX_PING_MS }
                var earlyExited = false
                if (running.get() && fastWins >= EARLY_EXIT_FAST_COUNT) {
                    earlyExited = true
                    VpnStateStore.appendLog("[Auto-Rescue] ⚡ توقف هوشمند (Early-Exit): $fastWins مسیر سریع پیدا شد؛ مراحل سنگین (Psiphon/Tor) رد شدند!")
                } else if (running.get() && orderedHeavy.isNotEmpty()) {
                    onProgress(
                        JSONObject()
                            .put("step", completedCount.get())
                            .put("total", total)
                            .put("working", buildWorkingArray())
                            .put("message", "⏳ بررسی مسیرهای بقاء (Aether+Psiphon و Tor)...")
                    )
                    runBatchParallel(orderedHeavy, 2)
                }

                if (running.get()) {
                    val finalArr = buildWorkingArray()
                    if (finalArr.length() > 0) {
                        val bestId = finalArr.getJSONObject(0).optString("id", "")
                        if (bestId.isNotBlank()) {
                            IspWinnerCache.recordWinner(appCtx, "rescue", isp.ispKey, bestId)
                        }
                        val turboTag = if (earlyExited) " ⚡ توربو" else ""
                        onDone(
                            JSONObject()
                                .put("ok", true)
                                .put("working", finalArr)
                                .put("message", "✅ تست$turboTag پایان یافت! ${finalArr.length()} روش فعال پیدا شد — روی هرکدام کلیک کنید تا وصل شود:")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("working", finalArr)
                                .put("message", "هیچ‌کدام از $total روش در این لحظه پاسخ ندادند. اینترنت پایه گوشی را بررسی کرده و دوباره امتحان کنید.")
                        )
                    }
                }
            } catch (t: Throwable) {
                onDone(
                    JSONObject().put("ok", false).put("message", "خطا در جستجوی خودکار: ${t.message ?: "نامشخص"}")
                )
            } finally {
                killAllActiveProcesses()
                running.set(false)
            }
        }.apply { name = "AutoRescueEngineTurbo"; isDaemon = true; start() }
    }
}
