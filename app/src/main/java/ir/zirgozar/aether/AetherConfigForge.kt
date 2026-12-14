package ir.zirgozar.aether

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

object AetherConfigForge {

    // Non-colliding ports spaced by 4 (Aether uses auxPort = socksPort + 2)
    private val SLOT_PORTS = intArrayOf(10831, 10835, 10839)
    private const val EARLY_EXIT_FAST_COUNT = 2
    private const val EARLY_EXIT_MAX_PING_MS = 600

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
        killAllActiveProcesses()
    }

    fun getForgedResult(id: String): ForgedResult? = forgedMap[id]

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

    /**
     * Prepares an isolated slot directory seeded with existing identity/masque files
     * so parallel libaether.so workers never race on TOML writes.
     */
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

    /**
     * Generates a clean, proven matrix of Aether + Psiphon configs tailored for the current ISP,
     * pre-filtered via fast TCP/443 Pre-Flight Check and prioritized by ISP Winner Cache.
     */
    fun buildRecipes(
        context: Context,
        base: AetherConfig,
        isp: IspTuner.IspProfile,
        hasPsiphon: Boolean,
        reachableCleanIps: List<String>
    ): List<ForgedRecipe> {
        val cleanIps = reachableCleanIps
            .map { it.trim() }
            .filter { it.contains(":") && !it.startsWith("162.159.192.") }
            .distinct()
            .take(4)

        val primaryIp = cleanIps.firstOrNull() ?: "162.159.198.231:443"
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

        // 1. Proven MASQUE H2 (TCP/443, No-Fragment, standard cloudflareaccess.com SNI) on top 3 Reachable IPs
        cleanIps.take(3).forEachIndexed { idx, ep ->
            val cfg = cleanBase.copy(
                protocol = "masque",
                transport = "h2",
                peer = ep,
                sni = "cloudflareaccess.com",
                fragment = false,
                layer1AetherTcpCleanIp = true,
                selectedNodeLabel = "Aether H2 ($ep)"
            )
            fastRecipes.add(
                ForgedRecipe(
                    id = "forge_h2_clean_$idx",
                    title = "Aether MASQUE H2 #${idx + 1}",
                    subtitle = "$ep • TCP/443 • استاندارد",
                    waitSec = 10,
                    config = cfg,
                    isHeavy = false
                )
            )
        }

        // 2. MASQUE H2 + Fragment (for strict SNI-filtering mobile ISPs)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h2_frag",
                title = "Aether MASQUE H2 (ضد DPI)",
                subtitle = "$primaryIp • Fragment فعال",
                waitSec = 10,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = true,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether H2 Fragment ($primaryIp)"
                ),
                isHeavy = false
            )
        )

        // 3. MASQUE H3 (QUIC/UDP 443)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h3_0",
                title = "Aether MASQUE H3 (QUIC سریع)",
                subtitle = "$primaryIp • UDP/443 • ${isp.displayName}",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h3",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "Aether H3 QUIC ($primaryIp)"
                ),
                isHeavy = false
            )
        )

        // Heavy Wave: Aether+Psiphon Chain, Psiphon Standalone, and Live Auto-Scan
        if (hasPsiphon) {
            heavyRecipes.add(
                ForgedRecipe(
                    id = "forge_aether_psiphon_chain",
                    title = "Aether + سایفون (زنجیره‌ای هوشمند)",
                    subtitle = "$primaryIp → Psiphon (Auto) • IP تمیز غیرابر",
                    waitSec = 24,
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
                    waitSec = 26,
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
                title = "Aether H2 (شکار IP تازه روی ${isp.displayName})",
                subtitle = "اسکن زنده اندپوینت اختصاصی همین اینترنت",
                waitSec = 16,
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

        // Optimization #5: Prioritize last ISP Winner first!
        val cachedWinner = IspWinnerCache.getWinnerId(context, "forge", isp.ispKey)
        val orderedFast = IspWinnerCache.prioritizeByWinner(fastRecipes, cachedWinner) { it.id }
        val orderedHeavy = IspWinnerCache.prioritizeByWinner(heavyRecipes, cachedWinner) { it.id }
        return orderedFast + orderedHeavy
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

                // Wait up to 4s for any active VPN/TUN interface to tear down cleanly
                var waitedMs = 0
                while (running.get() && (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") && waitedMs < 4000) {
                    try { Thread.sleep(250L) } catch (_: InterruptedException) { break }
                    waitedMs += 250
                }
                if (waitedMs > 0 && running.get()) {
                    try { Thread.sleep(450L) } catch (_: InterruptedException) {}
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

                // Optimization #2: Parallel Pre-Flight TCP/443 Check (<1s)
                onProgress(
                    JSONObject()
                        .put("step", 0)
                        .put("total", 1)
                        .put("isp", isp.displayName)
                        .put("results", JSONArray())
                        .put("message", "⚡ غربالگری فوری TCP/443 روی IPهای تمیز (${isp.displayName})...")
                )
                val rawPool = (EndpointScanner.getWarmPool(appCtx) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
                    .map { it.trim() }
                    .filter { it.contains(":") && !it.startsWith("162.159.192.") }
                    .distinct()
                val reachableIps = EndpointScanner.filterReachableEndpointsParallel(rawPool, 800)
                if (!running.get()) return@Thread

                val allRecipes = buildRecipes(appCtx, baseCfg, isp, hasPsiphon = (psiphonBin != null), reachableCleanIps = reachableIps)
                val fastWave = allRecipes.filter { !it.isHeavy }
                val heavyWave = allRecipes.filter { it.isHeavy }
                val totalPlanned = allRecipes.size

                val foundList = CopyOnWriteArrayList<ForgedResult>()
                val completedCount = AtomicInteger(0)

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

                fun probeSingleRecipe(recipe: ForgedRecipe, slotIdx: Int) {
                    if (!running.get()) return
                    val port = SLOT_PORTS[slotIdx % SLOT_PORTS.size]
                    val slotDir = prepareSlotStateDir(appCtx, stateDir, slotIdx % SLOT_PORTS.size)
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
                                    if (l.contains("ERROR", ignoreCase = true) || l.contains("WARN", ignoreCase = true) || l.contains("status: 400")) {
                                        lastErrLine = l.takeLast(140)
                                    }
                                }
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }

                    var latencyMs = -1
                    try {
                        for (sec in 1..recipe.waitSec) {
                            if (!running.get() || !proc.isAlive) break
                            try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                            if (isLocalPortOpen(port)) {
                                val ms = EndpointScanner.probeSocksLatencyMs(port, 4000)
                                if (ms > 0) {
                                    latencyMs = ms
                                    break
                                }
                            }
                        }
                    } finally {
                        killProcess(proc)
                        try { logDrain.join(200) } catch (_: Throwable) {}
                    }

                    val doneNow = completedCount.incrementAndGet()
                    if (!running.get()) return

                    if (latencyMs > 0) {
                        val finalPeer = discoveredEdge.ifBlank { recipe.config.peer }
                        if (finalPeer.contains(":")) {
                            EndpointScanner.recordWarmEndpoint(appCtx, finalPeer)
                        }
                        val finalCfg = recipe.config.copy(
                            peer = finalPeer,
                            selectedNodeLabel = if (finalPeer.isNotBlank()) "${recipe.title} ($finalPeer)" else recipe.title
                        )
                        val shareLink = finalCfg.toShareLink()
                        val sub = if (recipe.autoScan && finalPeer.isNotBlank()) {
                            "IP تازه کشف‌شده: $finalPeer"
                        } else {
                            recipe.subtitle
                        }
                        val res = ForgedResult(
                            id = recipe.id,
                            title = recipe.title,
                            subtitle = sub,
                            pingMs = latencyMs,
                            endpoint = finalPeer,
                            shareLink = shareLink,
                            config = finalCfg
                        )
                        forgedMap[res.id] = res
                        foundList.add(res)
                        VpnStateStore.appendLog("[Aether-Forge] ✅ کانفیگ سالم: ${res.title} (${finalPeer.ifBlank { "Auto" }}) — ${latencyMs}ms")
                    } else {
                        val reason = if (lastErrLine.isNotBlank()) " ($lastErrLine)" else ""
                        VpnStateStore.appendLog("[Aether-Forge] ❌ ${recipe.title} پاسخ نداد$reason")
                    }

                    onProgress(
                        JSONObject()
                            .put("step", doneNow)
                            .put("total", totalPlanned)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "⚡ تست موازی توربو ($doneNow از $totalPlanned) — پیدا شده: ${foundList.size} مورد...")
                    )
                }

                fun runWaveParallel(wave: List<ForgedRecipe>, concurrency: Int) {
                    if (wave.isEmpty() || !running.get()) return
                    val batchSize = concurrency.coerceIn(1, SLOT_PORTS.size)
                    val chunks = wave.chunked(batchSize)
                    for (chunk in chunks) {
                        if (!running.get()) break
                        val exec = Executors.newFixedThreadPool(chunk.size)
                        try {
                            val futures = chunk.mapIndexed { slotIdx, rec ->
                                exec.submit { probeSingleRecipe(rec, slotIdx) }
                            }
                            for (f in futures) {
                                try { f.get() } catch (_: Throwable) {}
                            }
                        } finally {
                            exec.shutdownNow()
                        }
                    }
                }

                VpnStateStore.appendLog("[Aether-Forge] ⚡ شروع حالت توربو (تست موازی 3تایی) روی ${isp.displayName}...")
                onProgress(
                    JSONObject()
                        .put("step", 1)
                        .put("total", totalPlanned)
                        .put("isp", isp.displayName)
                        .put("results", JSONArray())
                        .put("message", "⚡ اجرای موازی ۳تایی کانفیگ‌های سریع اتر روی ${isp.displayName}...")
                )

                // Optimization #1: Parallel Fast Wave (3 concurrent Aether workers)
                runWaveParallel(fastWave, 3)

                // Optimization #3: Smart Early-Exit — skip heavy wave if 2+ fast configs (<=600ms) already found!
                val fastWinners = foundList.count { it.pingMs in 1..EARLY_EXIT_MAX_PING_MS }
                var earlyExited = false
                if (running.get() && fastWinners >= EARLY_EXIT_FAST_COUNT) {
                    earlyExited = true
                    VpnStateStore.appendLog("[Aether-Forge] ⚡ توقف هوشمند (Early-Exit): $fastWinners کانفیگ سریع پیدا شد؛ مراحل سنگین رد شدند!")
                } else if (running.get() && heavyWave.isNotEmpty()) {
                    onProgress(
                        JSONObject()
                            .put("step", completedCount.get())
                            .put("total", totalPlanned)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "⏳ بررسی موازی مسیرهای تکمیلی (سایفون و اسکن زنده)...")
                    )
                    runWaveParallel(heavyWave, 2)
                }

                if (running.get()) {
                    val arr = buildResultsArray()
                    val best = foundList.minByOrNull { it.pingMs }
                    if (best != null) {
                        // Optimization #5: Cache fastest winner for this ISP
                        IspWinnerCache.recordWinner(appCtx, "forge", isp.ispKey, best.id)
                    }
                    if (arr.length() > 0) {
                        val turboTag = if (earlyExited) " ⚡ توربو" else ""
                        onDone(
                            JSONObject()
                                .put("ok", true)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "✅ ${arr.length()} کانفیگ سالم$turboTag برای ${isp.displayName} ساخته شد (مرتب‌شده از سریع‌ترین):")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "در این لحظه هیچ کانفیگ اتر/سایفون روی ${isp.displayName} پاسخ نداد. کنسول زنده را بررسی کنید یا از لایه ۴ (Tor) استفاده کنید.")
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
                killAllActiveProcesses()
                running.set(false)
            }
        }.apply { name = "AetherConfigForgeTurbo"; isDaemon = true; start() }
    }
}
