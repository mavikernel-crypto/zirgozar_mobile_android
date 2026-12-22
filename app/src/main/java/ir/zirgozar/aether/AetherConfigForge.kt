package ir.zirgozar.aether

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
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
import java.util.regex.Pattern

object AetherConfigForge {

    private val SLOT_PORTS = intArrayOf(10831, 10835, 10839, 10843, 10847)
    private const val EARLY_EXIT_FAST_COUNT = 2
    private const val EARLY_EXIT_MAX_PING_MS = 1200

    private val running = AtomicBoolean(false)
    private val activeProcesses = CopyOnWriteArrayList<Process>()

    data class ForgedRecipe(
        val id: String,
        val title: String,
        val subtitle: String,
        val waitSec: Int,
        val config: AetherConfig,
        val autoScan: Boolean = false,
        val isHeavy: Boolean = false
    )

    data class ForgedResult(
        val id: String,
        val title: String,
        val subtitle: String,
        val pingMs: Int,
        val endpoint: String,
        val shareLink: String,
        val config: AetherConfig
    )

    private val forgedMap = ConcurrentHashMap<String, ForgedResult>()
    private val P_MASQUE = Pattern.compile("selected MASQUE gateway (\\S+)")
    private val P_EDGE = Pattern.compile("using cloudflare edge (\\S+)")

    fun isRunning(): Boolean = running.get()

    fun stopForge() {
        running.set(false)
        killAllActiveProcessesAsync()
    }

    fun getForgedResult(id: String): ForgedResult? = forgedMap[id]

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
        val slotDir = File(appCtx.cacheDir, "aether_forge_slot_$slotIdx").apply { mkdirs() }
        for (fname in listOf("identity.toml", "aether-masque.toml", "aether-wg.toml")) {
            val src = File(mainStateDir, fname)
            val dst = File(slotDir, fname)
            if (src.exists() && (!dst.exists() || src.lastModified() > dst.lastModified())) {
                try { src.copyTo(dst, overwrite = true) } catch (_: Throwable) {}
            }
        }
        return slotDir
    }

    fun buildRecipes(
        context: Context,
        base: AetherConfig,
        isp: IspTuner.IspProfile,
        hasPsiphon: Boolean,
        reachableCleanIps: List<String>,
        wgUdpEndpoints: List<String>
    ): List<ForgedRecipe> {
        val cleanIps = reachableCleanIps
            .map { it.trim() }
            .filter { it.contains(":") && !SurvivalLayersManager.isWireGuardRange(it) }
            .distinct()
            .take(3)
        val primaryIp = cleanIps.firstOrNull() ?: "162.159.198.231:443"

        val wgPool = wgUdpEndpoints.map { it.trim() }.filter { it.contains(":") }.distinct()
        val wgPrimary = wgPool.getOrNull(0) ?: "162.159.192.11:894"
        val wgAlt = wgPool.getOrNull(1) ?: "162.159.192.11:2408"

        val cleanBase = base.copy(
            activeEngine = "aether",
            ech = false,
            fingerprint = "chrome",
            noize = "firewall",
            psiphon = "off",
            psiphonMode = "auto",
            region = "",
            tor = "off",
            innerPeer = ""
        )

        val fastRecipes = mutableListOf<ForgedRecipe>()
        val heavyRecipes = mutableListOf<ForgedRecipe>()

        cleanIps.take(2).forEachIndexed { idx, ep ->
            fastRecipes.add(
                ForgedRecipe(
                    id = "forge_h2_clean_$idx",
                    title = "Aether MASQUE H2 #${idx + 1}",
                    subtitle = "$ep • TCP/443 • استاندارد",
                    waitSec = 9,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = ep,
                        sni = "cloudflareaccess.com",
                        fragment = false,
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "Aether H2 ($ep)"
                    )
                )
            )
        }

        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_over_masque_h2",
                title = "WG روی MASQUE (H2)",
                subtitle = "$primaryIp • تونل دولایه کلودفلر TCP/443",
                waitSec = 11,
                config = cleanBase.copy(
                    protocol = "wg-over-masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fragment = false,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "WARP WG-over-MASQUE H2 ($primaryIp)"
                )
            )
        )

        fastRecipes.add(
            ForgedRecipe(
                id = "forge_mim_h2",
                title = "MASQUE دوبل (MIM H2)",
                subtitle = "$primaryIp • دولایه ضد محدودیت",
                waitSec = 11,
                config = cleanBase.copy(
                    protocol = "mim",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fragment = false,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "WARP MIM H2 ($primaryIp)"
                )
            )
        )

        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h2_frag",
                title = "Aether MASQUE H2 (ضد DPI)",
                subtitle = "$primaryIp • Fragment فعال",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = true,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether H2 Fragment ($primaryIp)"
                )
            )
        )

        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h3_0",
                title = "Aether MASQUE H3 (QUIC)",
                subtitle = "$primaryIp • UDP/443 • ${isp.displayName}",
                waitSec = 8,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h3",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "Aether H3 QUIC ($primaryIp)"
                )
            )
        )

        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_udp_0",
                title = "WireGuard + Noize Aggressive #1",
                subtitle = "$wgPrimary • پورت مخفی UDP کلودفلر",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg",
                    transport = "h3",
                    peer = wgPrimary,
                    noize = "aggressive",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Aggressive ($wgPrimary)"
                )
            )
        )
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_udp_1",
                title = "WireGuard + Noize Aggressive #2",
                subtitle = "$wgAlt • پورت جایگزین UDP کلودفلر",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg",
                    transport = "h3",
                    peer = wgAlt,
                    noize = "aggressive",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Aggressive ($wgAlt)"
                )
            )
        )

        if (hasPsiphon) {
            heavyRecipes.add(
                ForgedRecipe(
                    id = "forge_aether_psiphon_chain",
                    title = "Aether + سایفون (زنجیره‌ای)",
                    subtitle = "$primaryIp → Psiphon (Auto) • IP غیرابر",
                    waitSec = 22,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = primaryIp,
                        sni = "cloudflareaccess.com",
                        fragment = false,
                        psiphon = "chain",
                        psiphonMode = "auto",
                        region = "",
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "Aether + Psiphon Chain ($primaryIp)"
                    ),
                    isHeavy = true
                )
            )
            heavyRecipes.add(
                ForgedRecipe(
                    id = "forge_psiphon_only",
                    title = "سایفون مستقل (Auto)",
                    subtitle = "Psiphon Only • بدون نیاز به کلودفلر",
                    waitSec = 24,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = "",
                        psiphon = "only",
                        psiphonMode = "auto",
                        region = "",
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Psiphon Standalone (Auto)"
                    ),
                    isHeavy = true
                )
            )
        }
        heavyRecipes.add(
            ForgedRecipe(
                id = "forge_h2_autoscan",
                title = "Aether H2 (شکار IP تازه)",
                subtitle = "اسکن زنده اندپوینت روی ${isp.displayName}",
                waitSec = 14,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    scan = "fast",
                    peer = "",
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether H2 Auto-Edge"
                ),
                autoScan = true,
                isHeavy = true
            )
        )

        val cachedWinner = IspWinnerCache.getWinnerId(context, "forge", isp.ispKey)
        return IspWinnerCache.prioritizeByWinner(fastRecipes, cachedWinner) { it.id } +
                IspWinnerCache.prioritizeByWinner(heavyRecipes, cachedWinner) { it.id }
    }

    fun startForge(
        context: Context,
        onProgress: (JSONObject) -> Unit,
        onDone: (JSONObject) -> Unit
    ) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext

        Thread {
            try {
                forgedMap.clear()

                var waitedMs = 0
                while (running.get() && (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") && waitedMs < 3500) {
                    try { Thread.sleep(200L) } catch (_: InterruptedException) { break }
                    waitedMs += 200
                }
                if (waitedMs > 0 && running.get()) {
                    try { Thread.sleep(350L) } catch (_: InterruptedException) {}
                }
                if (!running.get()) return@Thread

                val aetherBin = CoreManager.resolveBinary(appCtx, "aether")
                    ?: throw IllegalStateException("هسته Aether در این بیلد یافت نشد.")
                val psiphonBin = File(appCtx.applicationInfo.nativeLibraryDir, "libpsiphon.so").takeIf { it.exists() }
                val lyrebirdBin = File(appCtx.applicationInfo.nativeLibraryDir, "liblyrebird.so").takeIf { it.exists() }
                val aetherEnv = mutableMapOf<String, String>()
                if (psiphonBin != null) aetherEnv["AETHER_PSIPHON_BIN"] = psiphonBin.absolutePath
                if (lyrebirdBin != null) aetherEnv["AETHER_TOR_PT"] = lyrebirdBin.absolutePath

                val stateDir = File(appCtx.filesDir, "aether_state").apply { mkdirs() }
                val baseCfg = AetherConfig.load(appCtx)
                val isp = IspTuner.detectAndRecommend(appCtx)
                val (fastSlots, heavySlots) = WarpAccountManager.computeDeviceConcurrency(appCtx)

                onProgress(
                    JSONObject()
                        .put("step", 0)
                        .put("total", 1)
                        .put("isp", isp.displayName)
                        .put("results", JSONArray())
                        .put("message", "⚡ پیش‌فیلتر سریع TCP + TLS/SNI روی ${isp.displayName} (همزمانی: $fastSlots اسلات)...")
                )

                val rawTcpPool = (EndpointScanner.getWarmPool(appCtx) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
                    .map { it.trim() }
                    .filter { it.contains(":") && !SurvivalLayersManager.isWireGuardRange(it) }
                    .distinct()
                val reachableTcp = EndpointScanner.filterReachableEndpointsWithTlsFallback(
                    endpoints = rawTcpPool,
                    sni = "cloudflareaccess.com",
                    tcpTimeoutMs = 700,
                    tlsTimeoutMs = 1200
                )
                val wgPool = EndpointScanner.getWgWarmPool(appCtx)
                if (!running.get()) return@Thread

                val allRecipes = buildRecipes(appCtx, baseCfg, isp, psiphonBin != null, reachableTcp, wgPool)
                val fastWave = allRecipes.filter { !it.isHeavy }
                val heavyWave = allRecipes.filter { it.isHeavy }
                val totalPlanned = allRecipes.size

                val foundList = CopyOnWriteArrayList<ForgedResult>()
                val completedCount = AtomicInteger(0)
                val earlyExit = AtomicBoolean(false)

                fun buildResultsArray(): JSONArray {
                    val arr = JSONArray()
                    foundList.sortedBy { it.pingMs }.forEach { r ->
                        arr.put(
                            JSONObject()
                                .put("id", r.id)
                                .put("title", r.title)
                                .put("subtitle", r.subtitle)
                                .put("pingMs", r.pingMs)
                                .put("endpoint", r.endpoint)
                                .put("shareLink", r.shareLink)
                        )
                    }
                    return arr
                }

                fun probeSingleRecipe(recipe: ForgedRecipe, slotIdx: Int, shouldCancel: AtomicBoolean) {
                    if (!running.get() || shouldCancel.get()) return
                    val port = SLOT_PORTS[slotIdx]
                    val slotDir = prepareSlotStateDir(appCtx, stateDir, slotIdx)
                    var discoveredEdge = recipe.config.peer
                    var lastErrLine = ""

                    val cmd = recipe.config.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = slotDir,
                        socksPort = port,
                        forceScanOnly = recipe.autoScan,
                        psiphonBin = psiphonBin,
                        lyrebirdBin = lyrebirdBin
                    )

                    val proc = try {
                        EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, slotDir, extraEnv = aetherEnv)
                    } catch (t: Throwable) {
                        VpnStateStore.appendLog("[Aether-Forge] خطا در اجرای ${recipe.title}: ${t.message}")
                        completedCount.incrementAndGet()
                        return
                    }
                    activeProcesses.add(proc)

                    val logDrain = Thread {
                        try {
                            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                                var line: String?
                                while (reader.readLine().also { line = it } != null) {
                                    val l = line ?: continue
                                    val m1 = P_MASQUE.matcher(l)
                                    if (m1.find()) discoveredEdge = m1.group(1) ?: discoveredEdge
                                    val m2 = P_EDGE.matcher(l)
                                    if (m2.find()) discoveredEdge = m2.group(1) ?: discoveredEdge
                                    if (l.contains("ERROR", true) || l.contains("WARN", true) || l.contains("status: 400")) {
                                        lastErrLine = l.takeLast(140)
                                    }
                                }
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }

                    var latencyMs = -1
                    val deadlineMs = SystemClock.elapsedRealtime() + recipe.waitSec * 1000L
                    var delayMs = 150L
                    try {
                        while (running.get() && !shouldCancel.get() && proc.isAlive && SystemClock.elapsedRealtime() < deadlineMs) {
                            if (isLocalPortOpen(port)) {
                                val ms = EndpointScanner.probeSocksLatencyMs(port, 2000)
                                if (ms > 0) {
                                    latencyMs = ms
                                    break
                                }
                            }
                            try { Thread.sleep(delayMs) } catch (_: InterruptedException) { break }
                            delayMs = if (delayMs < 250L) 250L else 400L
                        }
                    } finally {
                        killProcessForSlotRelease(proc)
                        try { logDrain.join(120) } catch (_: Throwable) {}
                    }

                    val doneNow = completedCount.incrementAndGet()
                    if (!running.get()) return

                    if (latencyMs > 0) {
                        val finalPeer = discoveredEdge.ifBlank { recipe.config.peer }
                        if (finalPeer.contains(":")) {
                            if (recipe.config.protocol == "wg") {
                                EndpointScanner.recordWgWarmEndpoint(appCtx, finalPeer)
                            } else {
                                EndpointScanner.recordWarmEndpoint(appCtx, finalPeer)
                            }
                        }
                        val finalCfg = recipe.config.copy(
                            peer = finalPeer,
                            selectedNodeLabel = if (finalPeer.isNotBlank()) "${recipe.title} ($finalPeer)" else recipe.title
                        )
                        val res = ForgedResult(
                            id = recipe.id,
                            title = recipe.title,
                            subtitle = if (recipe.autoScan && finalPeer.isNotBlank()) "IP تازه: $finalPeer" else recipe.subtitle,
                            pingMs = latencyMs,
                            endpoint = finalPeer,
                            shareLink = finalCfg.toShareLink(),
                            config = finalCfg
                        )
                        forgedMap[res.id] = res
                        foundList.add(res)
                        VpnStateStore.appendLog("[Aether-Forge] ✅ ${res.title} (${finalPeer.ifBlank { "Auto" }}) — ${latencyMs}ms")

                        val fastWins = foundList.count { it.pingMs in 1..EARLY_EXIT_MAX_PING_MS }
                        if (!recipe.isHeavy && fastWins >= EARLY_EXIT_FAST_COUNT) {
                            shouldCancel.set(true)
                            earlyExit.set(true)
                            killAllActiveProcessesAsync()
                        }
                    } else if (!shouldCancel.get()) {
                        val reason = if (lastErrLine.isNotBlank()) " ($lastErrLine)" else ""
                        VpnStateStore.appendLog("[Aether-Forge] ❌ ${recipe.title} پاسخ نداد$reason")
                    }

                    onProgress(
                        JSONObject()
                            .put("step", doneNow)
                            .put("total", totalPlanned)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "⚡ صف پویا ($doneNow از $totalPlanned) — فعال: ${foundList.size} مورد...")
                    )
                }

                fun runWaveDynamic(wave: List<ForgedRecipe>, concurrency: Int, stopOnThreshold: Boolean) {
                    if (wave.isEmpty() || !running.get()) return
                    val poolSize = concurrency.coerceIn(1, SLOT_PORTS.size).coerceAtMost(wave.size)
                    val freeSlots = LinkedBlockingQueue<Int>()
                    for (s in 0 until poolSize) freeSlots.offer(s)
                    val exec = Executors.newFixedThreadPool(poolSize)
                    val cs = ExecutorCompletionService<Unit>(exec)
                    val waveCancel = AtomicBoolean(false)
                    val submitted = mutableListOf<Future<Unit>>()
                    try {
                        for (rec in wave) {
                            submitted.add(
                                cs.submit(java.util.concurrent.Callable<Unit> {
                                    if (!running.get() || waveCancel.get()) return@Callable
                                    val slot = try { freeSlots.take() } catch (_: InterruptedException) { return@Callable }
                                    try {
                                        probeSingleRecipe(rec, slot, waveCancel)
                                    } finally {
                                        freeSlots.offer(slot)
                                    }
                                })
                            )
                        }
                        for (i in submitted.indices) {
                            if (!running.get() || (stopOnThreshold && waveCancel.get())) {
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

                VpnStateStore.appendLog("[Aether-Forge] ⚡ شروع حالت Turbo+ ($fastSlots اسلات پویا) روی ${isp.displayName}...")
                runWaveDynamic(fastWave, fastSlots, stopOnThreshold = true)

                val fastWins = foundList.count { it.pingMs in 1..EARLY_EXIT_MAX_PING_MS }
                val skippedHeavy = fastWins >= EARLY_EXIT_FAST_COUNT
                if (running.get() && skippedHeavy) {
                    earlyExit.set(true)
                    VpnStateStore.appendLog("[Aether-Forge] ⚡ توقف زودهنگام: $fastWins کانفیگ سریع (≤${EARLY_EXIT_MAX_PING_MS}ms) تایید شد.")
                } else if (running.get() && heavyWave.isNotEmpty()) {
                    onProgress(
                        JSONObject()
                            .put("step", completedCount.get())
                            .put("total", totalPlanned)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "⏳ بررسی موازی مسیرهای تکمیلی (سایفون و اسکن زنده با $heavySlots اسلات)...")
                    )
                    runWaveDynamic(heavyWave, heavySlots, stopOnThreshold = false)
                }

                if (running.get()) {
                    val arr = buildResultsArray()
                    foundList.minByOrNull { it.pingMs }?.let { best ->
                        IspWinnerCache.recordWinner(appCtx, "forge", isp.ispKey, best.id)
                    }
                    if (arr.length() > 0) {
                        val tag = if (skippedHeavy || earlyExit.get()) " ⚡ توربو+" else ""
                        onDone(
                            JSONObject()
                                .put("ok", true)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "✅ ${arr.length()} کانفیگ سالم$tag برای ${isp.displayName} ساخته شد:")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "در این لحظه هیچ کانفیگی پاسخ نداد. کنسول زنده یا دکمه ساخت/تمدید اکانت WARP را بررسی کنید.")
                        )
                    }
                }
            } catch (t: Throwable) {
                onDone(
                    JSONObject()
                        .put("ok", false)
                        .put("message", "خطا در کانفیگ‌ساز اتر: ${t.message ?: "نامشخص"}")
                )
            } finally {
                killAllActiveProcessesAsync()
                running.set(false)
            }
        }.apply { name = "AetherConfigForgeTurboPlus"; isDaemon = true; start() }
    }
}
