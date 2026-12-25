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
import java.util.concurrent.Callable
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

    // 5 non-colliding ports spaced by 4 (auxPort = socksPort + 2).
    // Strictly isolated from AutoRescueEngine (10851..10867) and WarpAccountManager (10871/10873).
    val SLOT_PORTS = intArrayOf(10831, 10835, 10839, 10843, 10847)
    private const val EARLY_EXIT_FAST_COUNT = 2
    private const val EARLY_EXIT_MAX_PING_MS = 1200
    private const val MIN_VALID_ACCOUNT_BYTES = 32L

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
    private val P_WG = Pattern.compile("selected WireGuard endpoint (\\S+)")
    private val P_GOOL = Pattern.compile("gool ready: masque (\\S+) carries wireguard (\\S+)")
    private val P_MIM = Pattern.compile("masque-in-masque ready: (\\S+) \\(outer\\) and (\\S+) \\(inner\\)")
    private val P_WIW = Pattern.compile("using cloudflare edge (\\S+) \\(outer\\) and (\\S+) \\(inner\\)")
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

    /**
     * Pure JVM-testable matrix builder covering ALL WARP & WireGuard modes with strict
     * TCP/443 vs UDP endpoint separation.
     */
    fun buildMatrixRecipesPure(
        base: AetherConfig,
        ispDisplayName: String,
        cachedWinnerId: String?,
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

        val wgPool = wgUdpEndpoints
            .map { it.trim() }
            .filter { it.contains(":") && SurvivalLayersManager.isWireGuardRange(it) }
            .distinct()
        val wgPrimary = wgPool.getOrNull(0) ?: "162.159.192.11:894"
        val wgAlt1 = wgPool.getOrNull(1) ?: "162.159.192.11:2408"
        val wgAlt2 = wgPool.getOrNull(2) ?: "162.159.192.1:500"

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

        // 1. Standard MASQUE H2 (TCP/443) on top 2 pre-filtered clean IPs
        cleanIps.take(2).forEachIndexed { idx, ep ->
            fastRecipes.add(
                ForgedRecipe(
                    id = "forge_h2_clean_$idx",
                    title = "WARP MASQUE H2 #${idx + 1}",
                    subtitle = "$ep • TCP/443 • استاندارد",
                    waitSec = 9,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = ep,
                        sni = "cloudflareaccess.com",
                        fragment = false,
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "WARP MASQUE H2 ($ep)"
                    )
                )
            )
        }

        // 2. WG-over-MASQUE H2 (Dual-layer WARP over TCP/443)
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

        // 3. Double MASQUE (MIM H2)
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

        // 4. MASQUE H2 + Fragment (DPI-hardened for strict SNI filtering)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h2_frag",
                title = "WARP MASQUE H2 (ضد DPI)",
                subtitle = "$primaryIp • Fragment فعال",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = true,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "WARP H2 Fragment ($primaryIp)"
                )
            )
        )

        // 5. MASQUE H3 (QUIC/UDP 443)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_h3_0",
                title = "WARP MASQUE H3 (QUIC)",
                subtitle = "$primaryIp • UDP/443 • $ispDisplayName",
                waitSec = 8,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h3",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP H3 QUIC ($primaryIp)"
                )
            )
        )

        // 6. WG-over-MASQUE H3 (Fast UDP dual-layer when QUIC is open)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_over_masque_h3",
                title = "WG روی MASQUE (H3 سریع)",
                subtitle = "$primaryIp • دولایه UDP/443",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg-over-masque",
                    transport = "h3",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WG-over-MASQUE H3 ($primaryIp)"
                )
            )
        )

        // 7. Pure WireGuard + Noize Aggressive (Alternate Cloudflare UDP ports #1 & #2)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_udp_0",
                title = "WireGuard Aggressive #1",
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
                title = "WireGuard Aggressive #2",
                subtitle = "$wgAlt1 • پورت جایگزین UDP کلودفلر",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg",
                    transport = "h3",
                    peer = wgAlt1,
                    noize = "aggressive",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Aggressive ($wgAlt1)"
                )
            )
        )

        // 8. Pure WireGuard + Noize Balanced (Alternate Cloudflare UDP port #3)
        fastRecipes.add(
            ForgedRecipe(
                id = "forge_wg_udp_bal",
                title = "WireGuard Balanced #3",
                subtitle = "$wgAlt2 • UDP متعادل و کم‌مصرف",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg",
                    transport = "h3",
                    peer = wgAlt2,
                    noize = "balanced",
                    fragment = false,
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Balanced ($wgAlt2)"
                )
            )
        )

        // Wave 2 (Complementary): Live Auto-Scan + Psiphon Chain + Psiphon Standalone
        heavyRecipes.add(
            ForgedRecipe(
                id = "forge_h2_autoscan",
                title = "WARP H2 (شکار IP تازه)",
                subtitle = "اسکن زنده اندپوینت روی $ispDisplayName",
                waitSec = 14,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    scan = "turbo",
                    peer = "",
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "WARP H2 Auto-Edge"
                ),
                autoScan = true,
                isHeavy = true
            )
        )
        if (hasPsiphon) {
            heavyRecipes.add(
                ForgedRecipe(
                    id = "forge_aether_psiphon_chain",
                    title = "WARP + سایفون (زنجیره‌ای)",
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
                        selectedNodeLabel = "WARP + Psiphon Chain ($primaryIp)"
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

        // Tor Chain & Tor Standalone (built-in Aether Tor + optional Lyrebird PT)
        heavyRecipes.add(
            ForgedRecipe(
                id = "forge_aether_tor_chain",
                title = "WARP + تور (زنجیره‌ای Tor)",
                subtitle = "$primaryIp → Tor • ناشناس و ضدفیلتر",
                waitSec = 32,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    fragment = false,
                    psiphon = "off",
                    tor = "chain",
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "WARP + Tor Chain ($primaryIp)"
                ),
                isHeavy = true
            )
        )
        heavyRecipes.add(
            ForgedRecipe(
                id = "forge_tor_only",
                title = "تور مستقل (Tor Only)",
                subtitle = "خط آخر بقا • بدون نیاز به کلودفلر",
                waitSec = 36,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = "",
                    psiphon = "off",
                    tor = "only",
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "Tor Standalone (Aether)"
                ),
                isHeavy = true
            )
        )

        return IspWinnerCache.prioritizeByWinner(fastRecipes, cachedWinnerId) { it.id } +
                IspWinnerCache.prioritizeByWinner(heavyRecipes, cachedWinnerId) { it.id }
    }

    fun buildRecipes(
        context: Context,
        base: AetherConfig,
        isp: IspTuner.IspProfile,
        hasPsiphon: Boolean,
        reachableCleanIps: List<String>,
        wgUdpEndpoints: List<String>
    ): List<ForgedRecipe> {
        val cachedWinner = IspWinnerCache.getWinnerId(context, "forge", isp.ispKey)
        return buildMatrixRecipesPure(
            base = base,
            ispDisplayName = isp.displayName,
            cachedWinnerId = cachedWinner,
            hasPsiphon = hasPsiphon,
            reachableCleanIps = reachableCleanIps,
            wgUdpEndpoints = wgUdpEndpoints
        )
    }

    fun buildFullTournamentRecipesPure(
        base: AetherConfig,
        ispDisplayName: String,
        cachedWinnerId: String?,
        hasPsiphon: Boolean,
        reachableCleanIps: List<String>,
        wgUdpEndpoints: List<String>
    ): List<ForgedRecipe> {
        val baseList = buildMatrixRecipesPure(
            base = base,
            ispDisplayName = ispDisplayName,
            cachedWinnerId = cachedWinnerId,
            hasPsiphon = hasPsiphon,
            reachableCleanIps = reachableCleanIps,
            wgUdpEndpoints = wgUdpEndpoints
        ).toMutableList()

        val primaryIp = reachableCleanIps.firstOrNull { it.contains(":") && !SurvivalLayersManager.isWireGuardRange(it) }
            ?: "162.159.198.231:443"
        val wgPrimary = wgUdpEndpoints.firstOrNull { it.contains(":") && SurvivalLayersManager.isWireGuardRange(it) }
            ?: "162.159.192.11:894"

        val cleanBase = base.copy(
            activeEngine = "aether",
            ech = false,
            psiphon = "off",
            tor = "off",
            innerPeer = ""
        )

        val extraFast = listOf(
            // Protocol #4: Gool Classic (WireGuard-in-WireGuard)
            ForgedRecipe(
                id = "tour_gool_classic",
                title = "Gool کلاسیک (WG-in-WG)",
                subtitle = "$wgPrimary • Noize Balanced • دو لایه وایرگارد",
                waitSec = 10,
                config = cleanBase.copy(
                    protocol = "gool",
                    transport = "h3",
                    peer = wgPrimary,
                    noize = "balanced",
                    fingerprint = "chrome",
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "Aether Gool Classic ($wgPrimary)"
                )
            ),
            // Anti-DPI GFW + Firefox + www.cloudflare.com SNI
            ForgedRecipe(
                id = "tour_masque_gfw_ff",
                title = "MASQUE H2 (GFW + Firefox)",
                subtitle = "$primaryIp • SNI: www.cloudflare.com • Fragment",
                waitSec = 10,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "www.cloudflare.com",
                    noize = "gfw",
                    fingerprint = "firefox",
                    fragment = true,
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Aether H2 GFW/Firefox ($primaryIp)"
                )
            ),
            // WireGuard Light + Go fingerprint
            ForgedRecipe(
                id = "tour_wg_light",
                title = "WireGuard Light (کم‌مصرف)",
                subtitle = "$wgPrimary • Noize Light • UDP",
                waitSec = 9,
                config = cleanBase.copy(
                    protocol = "wg",
                    transport = "h3",
                    peer = wgPrimary,
                    noize = "light",
                    fingerprint = "go",
                    layer1AetherTcpCleanIp = false,
                    selectedNodeLabel = "WARP WireGuard Light ($wgPrimary)"
                )
            )
        )

        val extraHeavy = mutableListOf<ForgedRecipe>()
        if (hasPsiphon) {
            extraHeavy.add(
                ForgedRecipe(
                    id = "tour_psiphon_de_direct",
                    title = "WARP + سایفون آلمان (DE Direct)",
                    subtitle = "$primaryIp → Psiphon DE • IP ثابت آلمان",
                    waitSec = 24,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = primaryIp,
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fingerprint = "chrome",
                        psiphon = "chain",
                        psiphonMode = "direct",
                        region = "DE",
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "WARP + Psiphon DE ($primaryIp)"
                    ),
                    isHeavy = true
                )
            )
            extraHeavy.add(
                ForgedRecipe(
                    id = "tour_psiphon_reverse_cdn",
                    title = "سایفون حامل H2 (Reverse CDN)",
                    subtitle = "Psiphon Reverse (NL/CDN) → WARP H2",
                    waitSec = 26,
                    config = cleanBase.copy(
                        protocol = "masque",
                        transport = "h2",
                        peer = primaryIp,
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fingerprint = "firefox",
                        psiphon = "reverse",
                        psiphonMode = "cdn",
                        region = "NL",
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "Psiphon Reverse CDN → WARP"
                    ),
                    isHeavy = true
                )
            )
        }
        extraHeavy.add(
            ForgedRecipe(
                id = "tour_tor_reverse",
                title = "تور حامل H2 (Tor Reverse)",
                subtitle = "Tor Reverse → WARP H2 • ضد فیلتر سنگین",
                waitSec = 34,
                config = cleanBase.copy(
                    protocol = "masque",
                    transport = "h2",
                    peer = primaryIp,
                    sni = "cloudflareaccess.com",
                    noize = "firewall",
                    fingerprint = "chrome",
                    tor = "reverse",
                    layer1AetherTcpCleanIp = true,
                    selectedNodeLabel = "Tor Reverse → WARP H2"
                ),
                isHeavy = true
            )
        )

        // Live Endpoint Auto-Scan (--scan turbo, peer = "") for ALL remaining protocols
        extraHeavy.addAll(
            listOf(
                ForgedRecipe(
                    id = "tour_autoscan_masque_h3",
                    title = "MASQUE H3 (اسکن زنده Turbo)",
                    subtitle = "شکار زنده IP تمیز QUIC/UDP روی $ispDisplayName",
                    waitSec = 20,
                    config = cleanBase.copy(
                        ip = "v4",
                        protocol = "masque",
                        transport = "h3",
                        scan = "turbo",
                        peer = "",
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fingerprint = "chrome",
                        fragment = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "WARP H3 Live-Scan"
                    ),
                    autoScan = true,
                    isHeavy = true
                ),
                ForgedRecipe(
                    id = "tour_autoscan_wg",
                    title = "WireGuard (اسکن زنده Turbo)",
                    subtitle = "شکار زنده اندپوینت UDP وایرگارد روی $ispDisplayName",
                    waitSec = 22,
                    config = cleanBase.copy(
                        ip = "v4",
                        protocol = "wg",
                        transport = "h3",
                        scan = "turbo",
                        peer = "",
                        noize = "aggressive",
                        fingerprint = "chrome",
                        fragment = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "WARP WireGuard Live-Scan"
                    ),
                    autoScan = true,
                    isHeavy = true
                ),
                ForgedRecipe(
                    id = "tour_autoscan_wg_over_masque",
                    title = "WG روی MASQUE (اسکن زنده Turbo)",
                    subtitle = "شکار زنده تونل دولایه TCP/443 روی $ispDisplayName",
                    waitSec = 22,
                    config = cleanBase.copy(
                        ip = "v4",
                        protocol = "wg-over-masque",
                        transport = "h2",
                        scan = "turbo",
                        peer = "",
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fingerprint = "chrome",
                        fragment = false,
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "WARP WG-over-MASQUE Live-Scan"
                    ),
                    autoScan = true,
                    isHeavy = true
                ),
                ForgedRecipe(
                    id = "tour_autoscan_gool",
                    title = "Gool کلاسیک (اسکن زنده Turbo)",
                    subtitle = "شکار زنده دو لایه وایرگارد روی $ispDisplayName",
                    waitSec = 24,
                    config = cleanBase.copy(
                        ip = "v4",
                        protocol = "gool",
                        transport = "h3",
                        scan = "turbo",
                        peer = "",
                        noize = "balanced",
                        fingerprint = "chrome",
                        fragment = false,
                        layer1AetherTcpCleanIp = false,
                        selectedNodeLabel = "Aether Gool Live-Scan"
                    ),
                    autoScan = true,
                    isHeavy = true
                ),
                ForgedRecipe(
                    id = "tour_autoscan_mim",
                    title = "MASQUE دوبل MIM (اسکن زنده Turbo)",
                    subtitle = "شکار زنده دو لایه MASQUE H2 روی $ispDisplayName",
                    waitSec = 22,
                    config = cleanBase.copy(
                        ip = "v4",
                        protocol = "mim",
                        transport = "h2",
                        scan = "turbo",
                        peer = "",
                        sni = "cloudflareaccess.com",
                        noize = "firewall",
                        fingerprint = "chrome",
                        fragment = false,
                        layer1AetherTcpCleanIp = true,
                        selectedNodeLabel = "WARP MIM Live-Scan"
                    ),
                    autoScan = true,
                    isHeavy = true
                )
            )
        )

        val fastPart = baseList.filter { !it.isHeavy } + extraFast
        val heavyPart = baseList.filter { it.isHeavy } + extraHeavy
        return IspWinnerCache.prioritizeByWinner(fastPart, cachedWinnerId) { it.id } +
                IspWinnerCache.prioritizeByWinner(heavyPart, cachedWinnerId) { it.id }
    }

    fun startForge(
        context: Context,
        alwaysTestPsiphonTor: Boolean = true,
        fullTournament: Boolean = false,
        onProgress: (JSONObject) -> Unit,
        onDone: (JSONObject) -> Unit
    ) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext

        Thread {
            try {
                forgedMap.clear()

                // Wait cleanly for active VPN/TUN teardown so tests measure real ISP directly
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
                val hasWgAcc = File(stateDir, "aether-wg.toml").let { it.exists() && it.length() >= MIN_VALID_ACCOUNT_BYTES }
                val hasMqAcc = File(stateDir, "aether-masque.toml").let { it.exists() && it.length() >= MIN_VALID_ACCOUNT_BYTES }
                val missingAccHint = when {
                    !hasWgAcc && !hasMqAcc -> " (توجه: اکانت‌های WARP هنوز ساخته نشده‌اند؛ در صورت خطا دکمه «🔑 ساخت / بررسی اکانت» را بزنید)"
                    !hasWgAcc -> " (توجه: اکانت WireGuard هنوز ساخته نشده؛ در بخش اکانت WARP قابل ساخت است)"
                    !hasMqAcc -> " (توجه: اکانت MASQUE هنوز ساخته نشده؛ در بخش اکانت WARP قابل ساخت است)"
                    else -> ""
                }
                if (missingAccHint.isNotEmpty()) {
                    VpnStateStore.appendLog("[WARP-Matrix] ⚠️$missingAccHint")
                }

                val baseCfg = AetherConfig.load(appCtx)
                val isp = IspTuner.detectAndRecommend(appCtx)
                val (fastSlots, heavySlots) = WarpAccountManager.computeDeviceConcurrency(appCtx)

                onProgress(
                    JSONObject()
                        .put("step", 0)
                        .put("total", 1)
                        .put("isp", isp.displayName)
                        .put("results", JSONArray())
                        .put("message", "⚡ پیش‌فیلتر سریع TCP + TLS/SNI روی ${isp.displayName} ($fastSlots اسلات)...$missingAccHint")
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

                val cachedWin = IspWinnerCache.getWinnerId(appCtx, "forge", isp.ispKey)
                val allRecipes = if (fullTournament) {
                    buildFullTournamentRecipesPure(baseCfg, isp.displayName, cachedWin, psiphonBin != null, reachableTcp, wgPool)
                } else {
                    buildRecipes(appCtx, baseCfg, isp, psiphonBin != null, reachableTcp, wgPool)
                }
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
                    var discoveredInner = recipe.config.innerPeer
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
                        VpnStateStore.appendLog("[WARP-Matrix] خطا در اجرای ${recipe.title}: ${t.message}")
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
                                    val mWg = P_WG.matcher(l)
                                    if (mWg.find()) discoveredEdge = mWg.group(1) ?: discoveredEdge
                                    val mGool = P_GOOL.matcher(l)
                                    if (mGool.find()) {
                                        discoveredEdge = mGool.group(1) ?: discoveredEdge
                                        discoveredInner = mGool.group(2) ?: discoveredInner
                                    }
                                    val mMim = P_MIM.matcher(l)
                                    if (mMim.find()) {
                                        discoveredEdge = mMim.group(1) ?: discoveredEdge
                                        discoveredInner = mMim.group(2) ?: discoveredInner
                                    }
                                    val mWiw = P_WIW.matcher(l)
                                    if (mWiw.find()) {
                                        discoveredEdge = mWiw.group(1) ?: discoveredEdge
                                        discoveredInner = mWiw.group(2) ?: discoveredInner
                                    } else {
                                        val m2 = P_EDGE.matcher(l)
                                        if (m2.find()) discoveredEdge = m2.group(1) ?: discoveredEdge
                                    }
                                    val isHarmlessNoise = l.contains("netlinkrib: permission denied", true) ||
                                        l.contains("socksPeekByte", true) ||
                                        l.contains("host has no IPv6 route", true)
                                    if (!isHarmlessNoise && (l.contains("ERROR", true) || l.contains("WARN", true) || l.contains("status: 400"))) {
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
                                val ms = EndpointScanner.probeSocksLatencyMs(port, 3000)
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
                            if (recipe.config.protocol == "wg" || SurvivalLayersManager.isWireGuardRange(finalPeer)) {
                                EndpointScanner.recordWgWarmEndpoint(appCtx, finalPeer)
                            } else {
                                EndpointScanner.recordWarmEndpoint(appCtx, finalPeer)
                            }
                        }
                        val finalInner = discoveredInner.ifBlank { recipe.config.innerPeer }
                        val finalCfg = recipe.config.copy(
                            peer = finalPeer,
                            innerPeer = finalInner,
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
                        VpnStateStore.appendLog("[WARP-Matrix] ✅ ${res.title} (${finalPeer.ifBlank { "Auto" }}) — ${latencyMs}ms")

                        val fastWins = foundList.count { it.pingMs in 1..EARLY_EXIT_MAX_PING_MS }
                        if (!fullTournament && !recipe.isHeavy && fastWins >= EARLY_EXIT_FAST_COUNT) {
                            shouldCancel.set(true)
                            earlyExit.set(true)
                            killAllActiveProcessesAsync()
                        }
                    } else if (!shouldCancel.get()) {
                        val reason = if (lastErrLine.isNotBlank()) " ($lastErrLine)" else ""
                        VpnStateStore.appendLog("[WARP-Matrix] ❌ ${recipe.title} پاسخ نداد$reason")
                    }

                    onProgress(
                        JSONObject()
                            .put("step", doneNow)
                            .put("total", totalPlanned)
                            .put("isp", isp.displayName)
                            .put("results", buildResultsArray())
                            .put("message", "🛡️ تست جامع WARP/WG ($doneNow از $totalPlanned) — فعال: ${foundList.size} مورد...")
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
                                cs.submit(Callable<Unit> {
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

                VpnStateStore.appendLog("[WARP-Matrix] 🛡️ شروع ماتریس جامع WARP/WG ($fastSlots اسلات پویا) روی ${isp.displayName}...")
                runWaveDynamic(fastWave, fastSlots, stopOnThreshold = !fullTournament)

                val fastWins = foundList.count { it.pingMs in 1..EARLY_EXIT_MAX_PING_MS }
                val skippedHeavy = !alwaysTestPsiphonTor && fastWins >= EARLY_EXIT_FAST_COUNT
                if (running.get() && skippedHeavy) {
                    earlyExit.set(true)
                    VpnStateStore.appendLog("[WARP-Matrix] ⚡ توقف زودهنگام: $fastWins مسیر سریع (≤${EARLY_EXIT_MAX_PING_MS}ms) تایید شد.")
                } else if (running.get() && heavyWave.isNotEmpty()) {
                    // If Wave 1 already found fast direct WARP IPs, skip redundant live auto-scan and focus Wave 2 on Psiphon & Tor!
                    val bestH2Win = foundList
                        .filter { it.config.protocol == "masque" && it.config.transport == "h2" }
                        .minByOrNull { it.pingMs }
                    val bestH3Win = foundList
                        .filter { it.config.protocol == "masque" && it.config.transport == "h3" }
                        .minByOrNull { it.pingMs }
                    val adaptedHeavy = when {
                        bestH2Win != null -> {
                            val h2Peer = bestH2Win.endpoint.ifBlank { bestH2Win.config.peer }
                            VpnStateStore.appendLog("[WARP-Matrix] ⚡ حامل سایفون/تور روی IP برنده H2 تنظیم شد: $h2Peer")
                            heavyWave.map { r ->
                                if (!r.autoScan && (r.config.psiphon in setOf("chain", "reverse") || r.config.tor in setOf("chain", "reverse"))) {
                                    r.copy(
                                        waitSec = r.waitSec.coerceAtLeast(30),
                                        config = r.config.copy(
                                            transport = "h2",
                                            peer = h2Peer,
                                            layer1AetherTcpCleanIp = true
                                        )
                                    )
                                } else r
                            }
                        }
                        bestH3Win != null -> {
                            val h3Peer = bestH3Win.endpoint.ifBlank { bestH3Win.config.peer }
                            VpnStateStore.appendLog("[WARP-Matrix] 🔄 H2 پاسخ نداد ولی H3 موفق بود ($h3Peer)؛ حامل سایفون/تور و اسکن WG-over-MASQUE به H3 تغییر کرد.")
                            heavyWave.map { r ->
                                when {
                                    !r.autoScan && (r.config.psiphon == "chain" || r.config.tor == "chain") -> r.copy(
                                        waitSec = r.waitSec.coerceAtLeast(30),
                                        subtitle = "$h3Peer (H3) → ${if (r.config.tor == "chain") "Tor" else "Psiphon"}",
                                        config = r.config.copy(
                                            transport = "h3",
                                            peer = h3Peer,
                                            layer1AetherTcpCleanIp = false
                                        )
                                    )
                                    r.autoScan && r.config.protocol == "wg-over-masque" -> r.copy(
                                        subtitle = "شکار زنده تونل دولایه H3/QUIC روی ${r.config.selectedNodeLabel}",
                                        config = r.config.copy(
                                            transport = "h3",
                                            layer1AetherTcpCleanIp = false
                                        )
                                    )
                                    else -> r
                                }
                            }
                        }
                        else -> heavyWave
                    }
                    val wave2Targets = if (!fullTournament && fastWins >= EARLY_EXIT_FAST_COUNT) {
                        adaptedHeavy.filter { !it.autoScan }
                    } else {
                        adaptedHeavy
                    }
                    if (wave2Targets.isNotEmpty()) {
                        onProgress(
                            JSONObject()
                                .put("step", completedCount.get())
                                .put("total", totalPlanned)
                                .put("isp", isp.displayName)
                                .put("results", buildResultsArray())
                                .put("message", "🧅 موج ۲: تست موازی حالت‌های سایفون و تور روشن (Psiphon + Tor • $heavySlots اسلات)...")
                        )
                        runWaveDynamic(wave2Targets, heavySlots, stopOnThreshold = false)
                    }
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
                                .put("message", "✅ ${arr.length()} کانفیگ سالم WARP/WG$tag برای ${isp.displayName} پیدا شد (مرتب‌شده از سریع‌ترین):")
                        )
                    } else {
                        onDone(
                            JSONObject()
                                .put("ok", false)
                                .put("isp", isp.displayName)
                                .put("results", arr)
                                .put("message", "در این لحظه هیچ کانفیگ WARP/WG پاسخ نداد.$missingAccHint کنسول زنده را بررسی کنید یا از دکمه «🔑 ساخت / بررسی اکانت» استفاده کنید.")
                        )
                    }
                }
            } catch (t: Throwable) {
                onDone(
                    JSONObject()
                        .put("ok", false)
                        .put("message", "خطا در تست جامع WARP/WG: ${t.message ?: "نامشخص"}")
                )
            } finally {
                killAllActiveProcessesAsync()
                running.set(false)
            }
        }.apply { name = "WarpMatrixForge"; isDaemon = true; start() }
    }
}
