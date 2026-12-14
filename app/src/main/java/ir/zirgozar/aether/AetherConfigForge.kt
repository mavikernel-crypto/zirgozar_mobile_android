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
     * Generates a smart matrix of Aether configs tailored for the current ISP.
     */
    fun buildRecipes(context: Context, base: AetherConfig, isp: IspTuner.IspProfile): List<ForgedRecipe> {
        val cleanIps = (EndpointScanner.getWarmPool(context) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
            .map { it.trim() }
            .filter { it.contains(":") && !it.startsWith("162.159.192.") }
            .distinct()
            .take(4)

        val recipes = mutableListOf<ForgedRecipe>()
        val snis = listOf("cloudflareaccess.com", "engage.cloudflareclient.com", "consumer-masque.cloudflareclient.com")

        // 1. MASQUE H2 (TCP/443) + Fragment + Firewall Noize on top Clean IPs
        cleanIps.forEachIndexed { idx, ep ->
            val sni = snis[idx % snis.size]
            val fp = if (idx % 2 == 0) "chrome" else "firefox"
            val cfg = base.copy(
                activeEngine = "aether",
                protocol = "masque",
                transport = "h2",
                peer = ep,
                innerPeer = "",
                sni = sni,
                noize = "firewall",
                fragment = true,
                fingerprint = fp,
                psiphon = "off",
                tor = "off",
                layer1AetherTcpCleanIp = true,
                selectedNodeLabel = "Aether H2 ($ep)"
            )
            recipes.add(
                ForgedRecipe(
                    id = "forge_h2_$idx",
                    title = "MASQUE H2 (TCP/443) #${idx + 1}",
                    subtitle = "$ep • SNI: $sni",
                    waitSec = 7,
                    config = cfg
                )
            )
        }

        // 2. MASQUE H3 (QUIC/UDP 443) — Ultra-fast when UDP is open on Wi-Fi / Irancell
        val h3Ep = cleanIps.firstOrNull() ?: "162.159.198.231:443"
        recipes.add(
            ForgedRecipe(
                id = "forge_h3_0",
                title = "MASQUE H3 (QUIC سریع)",
                subtitle = "$h3Ep • UDP/443 • ${isp.displayName}",
                waitSec = 7,
                config = base.copy(
                    activeEngine = "aether",
                    protocol = "masque",
                    transport = "h3",
                    peer = h3Ep,
                    innerPeer = "",
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fragment = false,
                    fingerprint = "chrome",
                    psiphon = "off",
                    tor = "off",
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "Aether H3 QUIC ($h3Ep)"
                )
            )
        )

        // 3. MASQUE H2 Live Edge Auto-Scan (discovers a brand new IP on the current ISP)
        recipes.add(
            ForgedRecipe(
                id = "forge_h2_autoscan",
                title = "MASQUE H2 (شکار IP تازه روی ${isp.displayName})",
                subtitle = "اسکن زنده اندپوینت اختصاصی همین اینترنت",
                waitSec = 14,
                config = base.copy(
                    activeEngine = "aether",
                    protocol = "masque",
                    transport = "h2",
                    scan = "fast",
                    peer = "",
                    innerPeer = "",
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fragment = true,
                    fingerprint = "chrome",
                    psiphon = "off",
                    tor = "off",
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether H2 Auto-Edge"
                ),
                autoScan = true
            )
        )

        // 4. WireGuard-over-MASQUE (Gool H2) for aggressive DPI bypass
        val goolEp = cleanIps.firstOrNull() ?: "162.159.198.231:443"
        recipes.add(
            ForgedRecipe(
                id = "forge_gool_h2",
                title = "Gool (WG روی MASQUE H2)",
                subtitle = "$goolEp • تونل دولایه ضد DPI",
                waitSec = 9,
                config = base.copy(
                    activeEngine = "aether",
                    protocol = "wg-over-masque",
                    transport = "h2",
                    peer = goolEp,
                    innerPeer = "",
                    sni = "engage.cloudflareclient.com",
                    noize = "firewall",
                    fragment = true,
                    fingerprint = "firefox",
                    psiphon = "off",
                    tor = "off",
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether Gool H2 ($goolEp)"
                )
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
                val aetherBin = CoreManager.resolveBinary(appCtx, "aether")
                    ?: throw IllegalStateException("هسته Aether در این بیلد یافت نشد.")
                val stateDir = File(appCtx.filesDir, "aether_state").apply { mkdirs() }
                val baseCfg = AetherConfig.load(appCtx)
                val isp = IspTuner.detectAndRecommend(appCtx)
                val recipes = buildRecipes(appCtx, baseCfg, isp)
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

                VpnStateStore.appendLog("[Aether-Forge] شروع ساخت و تست $total کانفیگ اتر برای اینترنت ${isp.displayName}...")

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
                    val cmd = recipe.config.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = stateDir,
                        socksPort = FORGE_PORT,
                        forceScanOnly = recipe.autoScan
                    )

                    val proc = try {
                        EndpointScanner.startBinaryWithFallback(appCtx, "aether", cmd, stateDir)
                    } catch (t: Throwable) {
                        VpnStateStore.appendLog("[Aether-Forge] خطا در اجرای ${recipe.title}: ${t.message}")
                        continue
                    }
                    activeProcess = proc

                    // Drain stdout asynchronously & capture dynamically scanned edge IP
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
                                }
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }

                    var latencyMs = -1
                    for (sec in 1..recipe.waitSec) {
                        if (!running.get() || !proc.isAlive) break
                        try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                        if (isLocalPortOpen(FORGE_PORT)) {
                            val ms = EndpointScanner.probeSocksLatencyMs(FORGE_PORT, 4000)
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
                            selectedNodeLabel = "${recipe.title} ($finalPeer)"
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
                        VpnStateStore.appendLog("[Aether-Forge] ✅ کانفیگ سالم ساخته شد: ${res.title} ($finalPeer) — ${latencyMs}ms")

                        onProgress(
                            JSONObject()
                                .put("step", idx + 1)
                                .put("total", total)
                                .put("isp", isp.displayName)
                                .put("results", buildResultsArray())
                                .put("message", "✅ کانفیگ سالم پیدا شد (${foundList.size} مورد) — ادامه جستجو برای بهترین‌ها...")
                        )
                    } else {
                        VpnStateStore.appendLog("[Aether-Forge] ❌ ${recipe.title} روی ${isp.displayName} پاسخ نداد.")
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
                                .put("message", "✅ ${arr.length()} کانفیگ سالم اتر برای ${isp.displayName} ساخته شد (مرتب‌شده از سریع‌ترین):")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "در این لحظه هیچ کانفیگ اتر روی ${isp.displayName} پاسخ نداد. از «شکارچی خودکار» یا لایه ۴ (Tor) استفاده کنید.")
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
