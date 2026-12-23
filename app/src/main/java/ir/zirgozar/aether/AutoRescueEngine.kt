package ir.zirgozar.aether

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object AutoRescueEngine {

    val RESCUE_PORTS = intArrayOf(10851, 10855, 10859, 10863, 10867)
    private const val EARLY_EXIT_FAST_COUNT = 2
    private const val EARLY_EXIT_MAX_PING_MS = 1200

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
        killAllActiveProcessesAsync()
    }

    private fun killProcessForSlotRelease(p: Process?) {
        if (p == null) return
        activeProcesses.remove(p)
        try {
            p.destroyForcibly()
            p.waitFor(200, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {}
    }

    private fun killAllActiveProcessesAsync() {
        val snapshot = activeProcesses.toList()
        activeProcesses.clear()
        if (snapshot.isEmpty()) return
        Thread {
            for (p in snapshot) {
                try { p.destroyForcibly() } catch (_: Throwable) {}
            }
        }.apply { isDaemon = true; start() }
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
        aetherEnv: Map<String, String>,
        shouldCancel: AtomicBoolean
    ): Int {
        val port = RESCUE_PORTS[slotIdx]
        var proc: Process? = null
        var tmpFile: File? = null
        return try {
            val activeP: Process = when (cand.probeKind) {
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
                    val cfgFile = File(appCtx.cacheDir, "rescue-xray-$port.json").apply { writeText(cfgJson.toString()) }
                    tmpFile = cfgFile
                    EndpointScanner.startBinaryWithFallback(
                        appCtx, coreId,
                        listOf(bin.absolutePath, "run", "-c", cfgFile.absolutePath),
                        appCtx.cacheDir,
                        extraEnv = mapOf("GOMAXPROCS" to "1", "GOMEMLIMIT" to "20MiB", "GOGC" to "25")
                    )
                }
                ProbeKind.SINGBOX_LINK -> {
                    val sbBin = CoreManager.resolveBinary(appCtx, "singbox") ?: return -1
                    val sbJson = SingBoxConfigBuilder.buildConfig(cand.rawLink, port) ?: return -1
                    val cfgFile = File(appCtx.cacheDir, "rescue-sb-$port.json").apply { writeText(sbJson) }
                    tmpFile = cfgFile
                    EndpointScanner.startBinaryWithFallback(
                        appCtx, "singbox",
                        listOf(sbBin.absolutePath, "run", "-c", cfgFile.absolutePath),
                        appCtx.cacheDir,
                        extraEnv = mapOf("GOMAXPROCS" to "1", "GOMEMLIMIT" to "24MiB", "GOGC" to "25")
                    )
                }
                ProbeKind.AETHER_CONFIG -> {
                    val bin = aetherBin ?: return -1
                    val ac = cand.aetherCfg ?: return -1
                    val slotDir = prepareSlotStateDir(appCtx, mainStateDir, slotIdx)
                    val cmd = ac.buildAetherCommand(
                        aetherBin = bin,
                        stateDir = slotDir,
                        socksPort = port,
                        forceScanOnly = false,
                        psiphonBin = psiphonBin,
                        lyrebirdBin = lyrebirdBin
                    )
                    EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, slotDir, extraEnv = aetherEnv)
                }
            }
            proc = activeP
            activeProcesses.add(activeP)

            Thread {
                try { activeP.inputStream.bufferedReader().use { r -> while (r.readLine() != null) {} } } catch (_: Throwable) {}
            }.apply { isDaemon = true; start() }

            val deadlineMs = SystemClock.elapsedRealtime() + cand.maxWaitSec * 1000L
            var delayMs = 150L
            while (running.get() && !shouldCancel.get() && activeP.isAlive && SystemClock.elapsedRealtime() < deadlineMs) {
                if (isLocalPortOpen(port)) {
                    val ms = EndpointScanner.probeSocksLatencyMs(port, 3000)
                    if (ms > 0) return ms
                }
                try { Thread.sleep(delayMs) } catch (_: InterruptedException) { break }
                delayMs = if (delayMs < 250L) 250L else 400L
            }
            -1
        } catch (_: Throwable) {
            -1
        } finally {
            killProcessForSlotRelease(proc)
            try { tmpFile?.delete() } catch (_: Throwable) {}
        }
    }

    fun startRescue(
        context: Context,
        stopOnFirstWin: Boolean = false,
        onProgress: (JSONObject) -> Unit,
        onDone: (JSONObject) -> Unit
    ) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext

        Thread {
            try {
                candidateMap.clear()

                var waitedMs = 0
                while (running.get() && (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") && waitedMs < 3500) {
                    try { Thread.sleep(200L) } catch (_: InterruptedException) { break }
                    waitedMs += 200
                }
                if (!running.get()) return@Thread

                val cfg = AetherConfig.load(appCtx)
                val isp = IspTuner.detectAndRecommend(appCtx)
                val (fastSlots, heavySlots) = WarpAccountManager.computeDeviceConcurrency(appCtx)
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
                        .put("message", "⚡ پیش‌فیلتر سریع TCP + TLS/SNI (${isp.displayName} • $fastSlots اسلات)...")
                )

                val rawTcpPool = (EndpointScanner.getWarmPool(appCtx) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
                    .map { it.trim() }
                    .filter { it.contains(":") && !SurvivalLayersManager.isWireGuardRange(it) }
                    .distinct()
                val cleanIps = EndpointScanner.filterReachableEndpointsWithTlsFallback(
                    endpoints = rawTcpPool,
                    sni = "cloudflareaccess.com",
                    tcpTimeoutMs = 700,
                    tlsTimeoutMs = 1200
                ).take(4)
                val wgPrimary = EndpointScanner.getWgWarmPool(appCtx).firstOrNull() ?: "162.159.192.11:894"
                if (!running.get()) return@Thread

                val fastPlan = mutableListOf<RescueCandidate>()
                val heavyPlan = mutableListOf<RescueCandidate>()

                activeNodes.sortedWith(
                    compareByDescending<ProxyNode> { it.pinned }
                        .thenBy { it.pingMs <= 0 }
                        .thenBy { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }
                ).take(3).forEachIndexed { idx, node ->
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

                if (cfg.layer1AetherTcpCleanIp) {
                    cleanIps.take(3).forEachIndexed { idx, ep ->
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
                                title = "لایه ۱: Aether TCP/443 #${idx + 1}",
                                detail = ep,
                                maxWaitSec = 9,
                                isHeavy = false,
                                probeKind = ProbeKind.AETHER_CONFIG,
                                aetherCfg = aCfg,
                                apply = { AetherConfig.save(appCtx, aCfg) }
                            )
                        )
                    }

                    val bestEdge = cleanIps.firstOrNull() ?: "162.159.198.231:443"
                    val wgMasqueCfg = cfg.copy(
                        activeEngine = "aether",
                        protocol = "wg-over-masque",
                        transport = "h2",
                        peer = bestEdge,
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fragment = false,
                        ech = false,
                        fingerprint = "chrome",
                        psiphon = "off",
                        tor = "off",
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "WARP WG-over-MASQUE ($bestEdge)"
                    )
                    fastPlan.add(
                        RescueCandidate(
                            id = "warp_wg_over_masque",
                            title = "WARP دولایه: WG روی MASQUE",
                            detail = "$bestEdge • TCP/443",
                            maxWaitSec = 10,
                            isHeavy = false,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = wgMasqueCfg,
                            apply = { AetherConfig.save(appCtx, wgMasqueCfg) }
                        )
                    )
                }

                val wgAggCfg = cfg.copy(
                    activeEngine = "aether",
                    protocol = "wg",
                    transport = "h3",
                    peer = wgPrimary,
                    noize = "aggressive",
                    fragment = false,
                    ech = false,
                    fingerprint = "chrome",
                    psiphon = "off",
                    tor = "off",
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Aggressive ($wgPrimary)"
                )
                fastPlan.add(
                    RescueCandidate(
                        id = "warp_wg_aggressive",
                        title = "WARP WireGuard (Aggressive)",
                        detail = "$wgPrimary • UDP",
                        maxWaitSec = 9,
                        isHeavy = false,
                        probeKind = ProbeKind.AETHER_CONFIG,
                        aetherCfg = wgAggCfg,
                        apply = { AetherConfig.save(appCtx, wgAggCfg) }
                    )
                )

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
                        selectedNodeLabel = "Aether + Psiphon Chain"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "psiphon_chain",
                            title = "مسیر زنجیره‌ای Aether + Psiphon",
                            detail = "$bestPsiEdge → Psiphon (Auto)",
                            maxWaitSec = 23,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = psiChainCfg,
                            apply = { AetherConfig.save(appCtx, psiChainCfg) }
                        )
                    )
                    val psiOnlyCfg = cfg.copy(
                        activeEngine = "aether",
                        psiphon = "only",
                        psiphonMode = "auto",
                        region = "",
                        tor = "off",
                        ech = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Psiphon Standalone (Auto)"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "psiphon_only",
                            title = "مسیر مستقل Psiphon",
                            detail = "Psiphon Only (Auto)",
                            maxWaitSec = 26,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = psiOnlyCfg,
                            apply = { AetherConfig.save(appCtx, psiOnlyCfg) }
                        )
                    )
                }
                if (cfg.layer4TorPtSurvival) {
                    val torCfg = cfg.copy(
                        activeEngine = "aether",
                        psiphon = "off",
                        tor = "only",
                        ech = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Tor Survival"
                    )
                    heavyPlan.add(
                        RescueCandidate(
                            id = "layer4_tor",
                            title = "لایه ۴: شبکه Tor",
                            detail = "خط آخر بقا",
                            maxWaitSec = 36,
                            isHeavy = true,
                            probeKind = ProbeKind.AETHER_CONFIG,
                            aetherCfg = torCfg,
                            apply = { AetherConfig.save(appCtx, torCfg) }
                        )
                    )
                }

                val cachedWinner = IspWinnerCache.getWinnerId(appCtx, "rescue", isp.ispKey)
                val orderedFast = IspWinnerCache.prioritizeByWinner(fastPlan, cachedWinner) { it.id }
                val orderedHeavy = IspWinnerCache.prioritizeByWinner(heavyPlan, cachedWinner) { it.id }
                (orderedFast + orderedHeavy).forEach { candidateMap[it.id] = it }

                val total = orderedFast.size + orderedHeavy.size
                val workingList = CopyOnWriteArrayList<JSONObject>()
                val completedCount = AtomicInteger(0)
                val targetReached = AtomicBoolean(false)

                fun buildWorkingArray(): JSONArray {
                    val arr = JSONArray()
                    workingList.sortedBy { it.optInt("pingMs", 99999) }.forEach { arr.put(it) }
                    return arr
                }

                fun runDynamic(wave: List<RescueCandidate>, concurrency: Int) {
                    if (wave.isEmpty() || !running.get() || targetReached.get()) return
                    val poolSize = concurrency.coerceIn(1, RESCUE_PORTS.size).coerceAtMost(wave.size)
                    val freeSlots = LinkedBlockingQueue<Int>()
                    for (s in 0 until poolSize) freeSlots.offer(s)
                    val exec = Executors.newFixedThreadPool(poolSize)
                    val cs = ExecutorCompletionService<Unit>(exec)
                    val waveCancel = AtomicBoolean(false)
                    val submitted = mutableListOf<Future<Unit>>()
                    try {
                        for (cand in wave) {
                            submitted.add(
                                cs.submit(java.util.concurrent.Callable<Unit> {
                                    if (!running.get() || waveCancel.get()) return@Callable
                                    val slot = try { freeSlots.take() } catch (_: InterruptedException) { return@Callable }
                                    try {
                                        val ms = probeHeadless(appCtx, cand, slot, mainStateDir, aetherBin, psiphonBin, lyrebirdBin, aetherEnv, waveCancel)
                                        val doneNow = completedCount.incrementAndGet()
                                        if (!running.get()) return@Callable
                                        if (ms > 0) {
                                            workingList.add(
                                                JSONObject()
                                                    .put("id", cand.id)
                                                    .put("title", cand.title)
                                                    .put("detail", cand.detail)
                                                    .put("pingMs", ms)
                                            )
                                            VpnStateStore.appendLog("[Auto-Rescue] ✅ ${cand.title} — ${ms}ms")
                                            val fastWins = workingList.count { it.optInt("pingMs", 99999) in 1..EARLY_EXIT_MAX_PING_MS }
                                            if (stopOnFirstWin || (!cand.isHeavy && fastWins >= EARLY_EXIT_FAST_COUNT)) {
                                                targetReached.set(true)
                                                waveCancel.set(true)
                                                killAllActiveProcessesAsync()
                                            }
                                        }
                                        onProgress(
                                            JSONObject()
                                                .put("step", doneNow)
                                                .put("total", total)
                                                .put("working", buildWorkingArray())
                                                .put("message", "⚡ تست پویا ($doneNow از $total) — فعال: ${workingList.size}")
                                        )
                                    } finally {
                                        freeSlots.offer(slot)
                                    }
                                })
                            )
                        }
                        for (i in submitted.indices) {
                            if (!running.get() || targetReached.get() || waveCancel.get()) {
                                waveCancel.set(true)
                                submitted.forEach { it.cancel(true) }
                                killAllActiveProcessesAsync()
                                break
                            }
                            try { cs.take() } catch (_: Throwable) { break }
                        }
                    } finally {
                        waveCancel.set(true)
                        submitted.forEach { it.cancel(true) }
                        exec.shutdownNow()
                    }
                }

                runDynamic(orderedFast, fastSlots)

                if (running.get() && !targetReached.get() && orderedHeavy.isNotEmpty()) {
                    onProgress(
                        JSONObject()
                            .put("step", completedCount.get())
                            .put("total", total)
                            .put("working", buildWorkingArray())
                            .put("message", "⏳ بررسی همزمان مسیرهای بقاء (Psiphon و Tor با $heavySlots اسلات)...")
                    )
                    runDynamic(orderedHeavy, heavySlots)
                }

                if (running.get()) {
                    val finalArr = buildWorkingArray()
                    if (finalArr.length() > 0) {
                        val bestId = finalArr.getJSONObject(0).optString("id", "")
                        if (bestId.isNotBlank()) IspWinnerCache.recordWinner(appCtx, "rescue", isp.ispKey, bestId)
                        val modeTag = if (stopOnFirstWin) " ⚡ SOS فوق‌سریع" else if (targetReached.get()) " ⚡ توربو+" else ""
                        onDone(
                            JSONObject()
                                .put("ok", true)
                                .put("working", finalArr)
                                .put("message", "✅ تست$modeTag پایان یافت! ${finalArr.length()} مسیر فعال پیدا شد:")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("working", finalArr)
                                .put("message", "هیچ مسیری پاسخ نداد. اینترنت پایه یا اکانت رایگان WARP را بررسی کنید.")
                        )
                    }
                }
            } catch (t: Throwable) {
                onDone(JSONObject().put("ok", false).put("message", "خطا در جستجوی خودکار: ${t.message ?: "نامشخص"}"))
            } finally {
                killAllActiveProcessesAsync()
                running.set(false)
            }
        }.apply { name = "AutoRescueEngineTurboPlus"; isDaemon = true; start() }
    }
}
