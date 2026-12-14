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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

object AetherConfigForge {

    private const val FORGE_PORT = 10831
    private val running = AtomicBoolean(false)
    @Volatile private var activeProcess: Process? = null

    data class ForgedRecipe(
        val id: String,
        val title: String,
        val subtitle: String,
        val waitSec: Int,
        val config: AetherConfig,
        val autoScan: Boolean = false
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
        killActiveProcess()
    }

    fun getForgedResult(id: String): ForgedResult? = forgedMap[id]

    private fun killActiveProcess() {
        val p = activeProcess
        activeProcess = null
        if (p != null) {
            try {
                p.destroy()
                if (!p.waitFor(700, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                }
            } catch (_: Throwable) {}
        }
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 350)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Generates a clean, proven matrix of Aether + Psiphon configs tailored for the current ISP.
     * Never inherits broken ECH or custom TLS ciphers from old user settings.
     */
    fun buildRecipes(
        context: Context,
        base: AetherConfig,
        isp: IspTuner.IspProfile,
        hasPsiphon: Boolean
    ): List<ForgedRecipe> {
        val cleanIps = (EndpointScanner.getWarmPool(context) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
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

        val recipes = mutableListOf<ForgedRecipe>()

        // 1. Proven MASQUE H2 (TCP/443, No-Fragment, standard cloudflareaccess.com SNI) on top 3 Clean IPs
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
            recipes.add(
                ForgedRecipe(
                    id = "forge_h2_clean_$idx",
                    title = "Aether MASQUE H2 #${idx + 1}",
                    subtitle = "$ep • TCP/443 • استاندارد",
                    waitSec = 12,
                    config = cfg
                )
            )
        }

        // 2. MASQUE H2 + Fragment (for strict SNI-filtering mobile ISPs like MCI/Irancell)
        recipes.add(
            ForgedRecipe(
                id = "forge_h2_frag",
                title = "Aether MASQUE H2 (ضد DPI)",
                subtitle = "$primaryIp • Fragment فعال",
                waitSec = 12,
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

        // 3. MASQUE H3 (QUIC/UDP 443) — Ultra-fast when UDP is open
        recipes.add(
            ForgedRecipe(
                id = "forge_h3_0",
                title = "Aether MASQUE H3 (QUIC سریع)",
                subtitle = "$primaryIp • UDP/443 • ${isp.displayName}",
                waitSec = 11,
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

        // 4. Aether H2 + Psiphon Chain (Tunnels Psiphon inside MASQUE H2 -> clean non-CF IP for AI/Banking!)
        if (hasPsiphon) {
            recipes.add(
                ForgedRecipe(
                    id = "forge_aether_psiphon_chain",
                    title = "Aether + سایفون (زنجیره‌ای هوشمند)",
                    subtitle = "$primaryIp → Psiphon (Auto) • IP تمیز غیرابر",
                    waitSec = 26,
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
                    )
                )
            )

            // 5. Psiphon Standalone (Auto/CDN mode, any region)
            recipes.add(
                ForgedRecipe(
                    id = "forge_psiphon_only",
                    title = "سایفون مستقل (Auto)",
                    subtitle = "Psiphon Only • بدون نیاز به کلودفلر",
                    waitSec = 28,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = "",
                        psiphon = "only",
                        psiphonMode = "auto",
                        region = "",
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Psiphon Standalone (Auto)"
                    )
                )
            )
        }

        // 6. MASQUE H2 Live Edge Auto-Scan (discovers a brand new IP on the current ISP)
        recipes.add(
            ForgedRecipe(
                id = "forge_h2_autoscan",
                title = "Aether H2 (شکار IP تازه روی ${isp.displayName})",
                subtitle = "اسکن زنده اندپوینت اختصاصی همین اینترنت",
                waitSec = 18,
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
                autoScan = true
            )
        )

        return recipes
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

                // Wait up to 4 seconds for any active VPN/TUN interface to tear down cleanly
                var waitedMs = 0
                while (running.get() && (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") && waitedMs < 4000) {
                    try { Thread.sleep(250L) } catch (_: InterruptedException) { break }
                    waitedMs += 250
                }
                if (waitedMs > 0 && running.get()) {
                    try { Thread.sleep(600L) } catch (_: InterruptedException) {}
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
                val recipes = buildRecipes(appCtx, baseCfg, isp, hasPsiphon = (psiphonBin != null))
                val total = recipes.size
                val foundList = mutableListOf<ForgedResult>()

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

                VpnStateStore.appendLog("[Aether-Forge] شروع ساخت و تست $total کانفیگ اتر و سایفون برای اینترنت ${isp.displayName}...")

                for ((idx, recipe) in recipes.withIndex()) {
                    if (!running.get()) break

                    onProgress(
                        JSONObject()
                            .put("step", idx + 1)
                            .put("total", total)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "⏳ ساخت و تست کانفیگ ${idx + 1} از $total (${recipe.title}) روی ${isp.displayName}...")
                    )

                    killActiveProcess()
                    var discoveredEdge = recipe.config.peer
                    var lastErrLine = ""
                    val cmd = recipe.config.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = stateDir,
                        socksPort = FORGE_PORT,
                        forceScanOnly = recipe.autoScan,
                        psiphonBin = psiphonBin,
                        lyrebirdBin = lyrebirdBin
                    )

                    val proc = try {
                        EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, stateDir, extraEnv = aetherEnv)
                    } catch (t: Throwable) {
                        VpnStateStore.appendLog("[Aether-Forge] خطا در اجرای ${recipe.title}: ${t.message}")
                        continue
                    }
                    activeProcess = proc

                    // Drain stdout asynchronously, capture dynamic edge IP & real error lines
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
                    for (sec in 1..recipe.waitSec) {
                        if (!running.get() || !proc.isAlive) break
                        try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                        if (isLocalPortOpen(FORGE_PORT)) {
                            val ms = EndpointScanner.probeSocksLatencyMs(FORGE_PORT, 4500)
                            if (ms > 0) {
                                latencyMs = ms
                                break
                            }
                        }
                    }

                    killActiveProcess()
                    try { logDrain.join(250) } catch (_: Throwable) {}

                    if (!running.get()) break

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
                        VpnStateStore.appendLog("[Aether-Forge] ✅ کانفیگ سالم ساخته شد: ${res.title} (${finalPeer.ifBlank { "Auto" }}) — ${latencyMs}ms")

                        onProgress(
                            JSONObject()
                                .put("step", idx + 1)
                                .put("total", total)
                                .put("isp", isp.displayName)
                                .put("results", buildResultsArray())
                                .put("message", "✅ کانفیگ سالم پیدا شد (${foundList.size} مورد) — ادامه جستجو برای بهترین‌ها...")
                        )
                    } else {
                        val reason = if (lastErrLine.isNotBlank()) " ($lastErrLine)" else ""
                        VpnStateStore.appendLog("[Aether-Forge] ❌ ${recipe.title} روی ${isp.displayName} پاسخ نداد$reason")
                    }
                }

                if (running.get()) {
                    val arr = buildResultsArray()
                    if (arr.length() > 0) {
                        onDone(
                            JSONObject()
                                .put("ok", true)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "✅ ${arr.length()} کانفیگ سالم اتر/سایفون برای ${isp.displayName} ساخته شد (مرتب‌شده از سریع‌ترین):")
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
                killActiveProcess()
                running.set(false)
            }
        }.apply { name = "AetherConfigForge"; isDaemon = true; start() }
    }
}
