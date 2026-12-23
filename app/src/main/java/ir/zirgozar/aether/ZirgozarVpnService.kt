package ir.zirgozar.aether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import android.net.VpnService
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

class ZirgozarVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var backendProcess: Process? = null
    private var xrayProcess: Process? = null
    private var workerThread: Thread? = null
    private val stopping = AtomicBoolean(false)
    private val tproxyStarted = AtomicBoolean(false)
    private val lifecycleLock = ReentrantLock()
    private val sessionSeq = AtomicLong(0L)
    @Volatile private var isScreenOn = true
    @Volatile private var currentActiveSocksPort: Int = XRAY_SOCKS_PORT
    @Volatile private var lastXrayError: String = ""
    private val standbyLock = Object()

    private fun wakeStandbyLoop() {
        synchronized(standbyLock) {
            standbyLock.notifyAll()
        }
    }
    @Volatile private var screenOffSinceMs = 0L
    @Volatile private var idleBytesSinceScreenOff = 0L
    @Volatile private var autoSlept = false
    private var screenReceiver: BroadcastReceiver? = null
    private var networkMonitor: NetworkMonitor? = null

    companion object {
        const val ACTION_START = "ir.zirgozar.aether.START"
        const val ACTION_STOP = "ir.zirgozar.aether.STOP"
        const val ACTION_RECONNECT = "ir.zirgozar.aether.RECONNECT"
        const val ACTION_PAUSE = "ir.zirgozar.aether.PAUSE"
        const val ACTION_RESUME = "ir.zirgozar.aether.RESUME"
        const val XRAY_SOCKS_PORT = 10808
        @Volatile var liveSocksPort: Int = XRAY_SOCKS_PORT
        const val XRAY_HTTP_PORT = 10809
        private const val BACKEND_SOCKS_PORT = 10818
        private const val CHAIN_UPSTREAM_PORT = 10819
        private const val CHANNEL_ID = "zirgozar_mobile_vpn"
        private const val NOTIF_ID = 101
    }

    override fun onCreate() {
        super.onCreate()
        isScreenOn = try {
            (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        } catch (_: Throwable) { true }

        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        isScreenOn = false
                        screenOffSinceMs = System.currentTimeMillis()
                        idleBytesSinceScreenOff = 0L
                    }
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        isScreenOn = true
                        screenOffSinceMs = 0L
                        idleBytesSinceScreenOff = 0L
                        wakeStandbyLoop()
                        if (autoSlept && VpnStateStore.status == "CONNECTED" && VpnStateStore.isPaused) {
                            autoSlept = false
                            VpnStateStore.appendLog("[SmartSleep] صفحه روشن شد؛ ادامه فوری تونل...")
                            resumeTunOnly()
                        }
                    }
                }
            }
        }
        screenReceiver = rx
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try { ContextCompat.registerReceiver(this, rx, filter, ContextCompat.RECEIVER_NOT_EXPORTED) } catch (_: Throwable) {}
        networkMonitor = NetworkMonitor(this) { transport ->
            VpnStateStore.appendLog("[Network] تغییر فوری شبکه به $transport شناسایی شد.")
            wakeStandbyLoop()
        }.also { it.start() }
    }

    private fun startForegroundCompat(notif: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                pauseTunOnly()
                return START_STICKY
            }
            ACTION_RESUME -> {
                resumeTunOnly()
                return START_STICKY
            }
            ACTION_RECONNECT -> {
                stopping.set(true)
                cleanupResources(keepStatus = true)
                startForegroundCompat(buildNotification("در حال اتصال مجدد هوشمند..."))
                startVpn()
            }
            null -> {
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (VpnStateStore.status == "CONNECTING" || VpnStateStore.status == "CONNECTED") {
                    return START_STICKY
                }
                EndpointScanner.cancelScan()
                startForegroundCompat(buildNotification("در حال راه‌اندازی هسته‌های زیرگذر..."))
                startVpn()
            }
        }
        return START_STICKY
    }

    // FIX BUG #1: Cleanly stop all cores when user disconnects from Android system VPN settings
    override fun onRevoke() {
        VpnStateStore.appendLog("[Zirgozar] اتصال توسط سیستم‌عامل اندروید قطع شد (onRevoke).")
        stopVpn()
        super.onRevoke()
    }

    private fun startVpn() {
        stopping.set(false)
        tproxyStarted.set(false)
        VpnStateStore.status = "CONNECTING"
        VpnStateStore.statusMessage = "در حال اتصال و اعمال قوانین تفکیک ترافیک..."
        VpnStateStore.rxBytes = 0L
        VpnStateStore.txBytes = 0L
        VpnStateStore.rxSpeedBps = 0L
        VpnStateStore.txSpeedBps = 0L
        VpnStateStore.lastPingMs = -1
        VpnStateStore.lanProxyInfo = ""
        VpnStateStore.exitIpInfo = ""
        VpnStateStore.isPaused = false
        VpnStateStore.isProxyOnly = false
        VpnStateStore.clearLogs()
        val mySession = sessionSeq.incrementAndGet()
        ZirgozarTileService.requestSync(this)
        ZirgozarWidgetProvider.updateAllWidgets(this)

        workerThread = Thread {
            var triggerFailover = false
            var accRx = 0L
            var accTx = 0L
            try {
                val switchedNet = NetworkProfileManager.applyProfileForCurrentNetwork(this)
                if (switchedNet != null) {
                    VpnStateStore.appendLog("[Profile] پروفایل هوشمند «$switchedNet» به صورت خودکار اعمال شد.")
                }
                var cfg = AetherConfig.load(this)
                if (cfg.ispAutoTune) {
                    val isp = IspTuner.detectAndRecommend(this)
                    VpnStateStore.appendLog("[ISP-Tune] اپراتور شناسایی شد: ${isp.displayName} (Fragment=${isp.fragmentLength}, MTU=${isp.mtu})")
                }
                if (cfg.layer1AetherTcpCleanIp && cfg.activeEngine == "aether" && cfg.tor == "off" && cfg.psiphon != "only" && cfg.protocol != "wg" && cfg.protocol != "gool" && cfg.transport == "h2") {
                    val offlineEp = cfg.peer.ifBlank { EndpointScanner.getWarmPool(this).firstOrNull() ?: "162.159.198.231:443" }
                    cfg = cfg.copy(peer = offlineEp)
                    VpnStateStore.appendLog("[Layer-1] حالت بقای Aether TCP/443 (H2) با IP تمیز آفلاین فعال شد: $offlineEp")
                } else if (cfg.activeEngine == "aether" && cfg.tor == "off" && cfg.psiphon != "only" && cfg.protocol == "wg" && cfg.peer.isBlank()) {
                    val wgEp = EndpointScanner.getWgWarmPool(this).firstOrNull() ?: "162.159.192.11:894"
                    cfg = cfg.copy(peer = wgEp)
                    VpnStateStore.appendLog("[WARP-WG] اندپوینت رزرو UDP وایرگارد انتخاب شد: $wgEp")
                }
                if (cfg.layer4TorPtSurvival && cfg.activeEngine == "aether" && cfg.tor != "off") {
                    VpnStateStore.appendLog("[Layer-4] تونل بقای Tor (Snowflake / WebTunnel) با هسته liblyrebird.so فعال است.")
                }
                val stateDir = File(filesDir, "aether_state").apply { mkdirs() }
                val geoDir = TrafficManager.getGeoDir(this)

                val wantPatterniha = cfg.activeEngine == "patterniha" ||
                    (cfg.activeEngine == "xray" && (cfg.customNodeLink.contains("fm=", true) || cfg.customNodeLink.contains("security=none", true)))
                val xrayCoreId = if (wantPatterniha && CoreManager.resolveBinary(this, "xray_patterniha") != null) "xray_patterniha" else "xray"
                val xrayBin = CoreManager.resolveBinary(this, xrayCoreId)
                    ?: CoreManager.resolveBinary(this, "xray")
                    ?: throw IllegalStateException("هسته مرکزی Xray در برنامه یافت نشد.")
                val initBm = getSystemService(BATTERY_SERVICE) as? BatteryManager
                val initPct = initBm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
                val initCharging = initBm?.isCharging ?: false
                val startUltraEco = cfg.ultraEcoAuto && !initCharging && initPct in 1..20
                val goMemEnv = TunnelConfigFactory.buildGoMemEnv(startUltraEco)

                val needAetherForChain = cfg.chainMode == "node_over_aether" &&
                    (cfg.activeEngine == "xray" || cfg.activeEngine == "patterniha") &&
                    cfg.customNodeLink.isNotBlank()
                val needAetherOverNode = cfg.chainMode == "aether_over_node" &&
                    cfg.activeEngine == "aether" &&
                    cfg.customNodeLink.isNotBlank()

                // 1. Launch backend core (Aether / sing-box / Mihomo)
                when {
                    cfg.activeEngine == "aether" && !needAetherOverNode || needAetherForChain -> {
                        val aetherBin = CoreManager.resolveBinary(this, "aether")
                            ?: throw IllegalStateException("هسته Aether یافت نشد.")
                        val psiphonBin = File(applicationInfo.nativeLibraryDir, "libpsiphon.so").takeIf { it.exists() }
                        val lyrebirdBin = File(applicationInfo.nativeLibraryDir, "liblyrebird.so").takeIf { it.exists() }
                        if (cfg.psiphon != "off" && psiphonBin == null) {
                            throw IllegalStateException("فایل کمکی سایفون (libpsiphon.so) در این بیلد وجود ندارد. لطفاً آخرین نسخه رسمی را با فایل build-apk.yml جدید بیلد بگیرید یا سایفون را خاموش کنید.")
                        }
                        val aetherEnv = mutableMapOf<String, String>()
                        if (psiphonBin != null) aetherEnv["AETHER_PSIPHON_BIN"] = psiphonBin.absolutePath
                        if (lyrebirdBin != null) aetherEnv["AETHER_TOR_PT"] = lyrebirdBin.absolutePath
                        val cmd = cfg.buildAetherCommand(aetherBin, stateDir, BACKEND_SOCKS_PORT, forceScanOnly = false, psiphonBin = psiphonBin, lyrebirdBin = lyrebirdBin)
                        VpnStateStore.appendLog("[Aether] اجرای هسته Aether روی پورت $BACKEND_SOCKS_PORT...")
                        val proc = EndpointScanner.startBinaryWithFallback(this, "aether", cmd, stateDir, extraEnv = aetherEnv)
                        backendProcess = proc
                        pipeLogs(proc, "Aether")

                        var backendReady = false
                        for (i in 1..120) {
                            if (stopping.get() || !proc.isAlive) break
                            if (isSocks5HandshakeReady(BACKEND_SOCKS_PORT)) { backendReady = true; break }
                            Thread.sleep(500)
                        }
                        if (!backendReady || stopping.get()) {
                            throw IllegalStateException("هسته Aether نتوانست به درگاه وصل شود. «اسکن اندپوینت» را بزنید.")
                        }
                        VpnStateStore.appendLog("[OK] هسته آزاد Aether آماده به کار شد.")
                    }
                    cfg.activeEngine == "singbox" -> {
                        val sbBin = CoreManager.resolveBinary(this, "singbox")
                            ?: throw IllegalStateException("هسته sing-box یافت نشد.")
                        val sbJson = SingBoxConfigBuilder.buildConfig(cfg.customNodeLink, BACKEND_SOCKS_PORT)
                            ?: throw IllegalStateException("فرمت کانفیگ Hysteria2 / TUIC / WireGuard معتبر نیست.")
                        val sbCfgFile = File(cacheDir, "singbox-backend.json")
                        sbCfgFile.writeText(sbJson)
                        VpnStateStore.appendLog("[sing-box] اجرای هسته sing-box (Hysteria2/TUIC/WireGuard)...")
                        val proc = EndpointScanner.startBinaryWithFallback(
                            this, "singbox",
                            listOf(sbBin.absolutePath, "run", "-c", sbCfgFile.absolutePath),
                            cacheDir,
                            extraEnv = goMemEnv
                        )
                        backendProcess = proc
                        pipeLogs(proc, "sing-box")

                        var sbReady = false
                        for (i in 1..40) {
                            if (stopping.get() || !proc.isAlive) break
                            if (isLocalPortOpen(BACKEND_SOCKS_PORT)) { sbReady = true; break }
                            Thread.sleep(250)
                        }
                        if (!sbReady || stopping.get()) throw IllegalStateException("هسته sing-box آماده نشد.")
                        VpnStateStore.appendLog("[OK] هسته sing-box آماده شد.")
                    }
                    cfg.activeEngine == "mihomo" -> {
                        val mihomoBin = CoreManager.resolveBinary(this, "mihomo")
                            ?: throw IllegalStateException("هسته Mihomo یافت نشد.")
                        val mihomoDir = File(filesDir, "mihomo_state").apply { mkdirs() }
                        val cfgFile = File(mihomoDir, "config.yaml")
                        val yamlContent = cfg.mihomoConfig.ifBlank {
                            throw IllegalStateException("لطفاً کانفیگ YAML کلش متا را وارد کنید.")
                        }
                        cfgFile.writeText("mixed-port: $BACKEND_SOCKS_PORT\nallow-lan: false\nmode: global\n$yamlContent")
                        val proc = EndpointScanner.startBinaryWithFallback(
                            this, "mihomo",
                            listOf(mihomoBin.absolutePath, "-d", mihomoDir.absolutePath, "-f", cfgFile.absolutePath),
                            mihomoDir,
                            extraEnv = goMemEnv
                        )
                        backendProcess = proc
                        pipeLogs(proc, "Mihomo")
                        Thread.sleep(1500)
                    }
                }

                // 2. Start Xray Central Routing Engine (or bypass in Zero-Xray Pure Single-Core Mode)
                val usePureSingleCore = TunnelConfigFactory.canUsePureSingleCore(cfg)
                val activeSocksPort = if (usePureSingleCore) BACKEND_SOCKS_PORT else XRAY_SOCKS_PORT
                currentActiveSocksPort = activeSocksPort; liveSocksPort = activeSocksPort
                var xProc: Process? = null
                if (usePureSingleCore) {
                    VpnStateStore.appendLog("[PureMode] حالت تک‌هسته‌ای خالص فعال است (Xray میانی حذف شد • صرفه‌جویی ~25MB رم).")
                } else {
                    lastXrayError = ""
                    val useFlatSocks = TrafficManager.supportsFlatSocksOutbound(xrayBin)
                    val xrayConfigJson = TrafficManager.buildXrayConfig(
                        context = this,
                        appCfg = cfg,
                        xraySocksPort = XRAY_SOCKS_PORT,
                        xrayHttpPort = XRAY_HTTP_PORT,
                        backendSocksPort = BACKEND_SOCKS_PORT,
                        upstreamChainPort = if (needAetherOverNode) CHAIN_UPSTREAM_PORT else 0,
                        useFlatSocksOutbound = useFlatSocks
                    )
                    val xrayConfigFile = File(cacheDir, "xray-routing.json")
                    xrayConfigFile.writeText(xrayConfigJson)

                    VpnStateStore.appendLog("[Xray] راه‌اندازی موتور مسیریابی و تفکیک ترافیک ایران...")
                    val startedXray = EndpointScanner.startBinaryWithFallback(
                        context = this,
                        coreId = xrayCoreId,
                        cmd = listOf(xrayBin.absolutePath, "run", "-c", xrayConfigFile.absolutePath),
                        workDir = cacheDir,
                        extraEnv = goMemEnv + mapOf("XRAY_LOCATION_ASSET" to geoDir.absolutePath)
                    )
                    xProc = startedXray
                    xrayProcess = startedXray
                    pipeLogs(startedXray, "Xray")

                    var xrayReady = false
                    for (i in 1..40) {
                        if (stopping.get() || !startedXray.isAlive) break
                        if (isLocalPortOpen(XRAY_SOCKS_PORT)) { xrayReady = true; break }
                        Thread.sleep(250)
                    }
                    if (!xrayReady || stopping.get()) {
                        val detail = if (lastXrayError.isNotBlank()) " ($lastXrayError)" else " لاگ را بررسی کنید."
                        throw IllegalStateException("موتور مسیریابی Xray آماده نشد.$detail")
                    }
                }

                if (needAetherOverNode) {
                    val aetherBin = CoreManager.resolveBinary(this, "aether")
                        ?: throw IllegalStateException("هسته Aether یافت نشد.")
                    val psiphonBin = File(applicationInfo.nativeLibraryDir, "libpsiphon.so").takeIf { it.exists() }
                    val lyrebirdBin = File(applicationInfo.nativeLibraryDir, "liblyrebird.so").takeIf { it.exists() }
                    val aetherEnv = mutableMapOf<String, String>()
                    if (psiphonBin != null) aetherEnv["AETHER_PSIPHON_BIN"] = psiphonBin.absolutePath
                    if (lyrebirdBin != null) aetherEnv["AETHER_TOR_PT"] = lyrebirdBin.absolutePath
                    val cmd = cfg.buildAetherCommand(aetherBin, stateDir, BACKEND_SOCKS_PORT, forceScanOnly = false, upstreamSocksPort = CHAIN_UPSTREAM_PORT, psiphonBin = psiphonBin, lyrebirdBin = lyrebirdBin)
                    VpnStateStore.appendLog("[Chain] اجرای Aether روی سرور Xray (پورت زنجیره‌ای $CHAIN_UPSTREAM_PORT)...")
                    val proc = EndpointScanner.startBinaryWithFallback(this, "aether", cmd, stateDir, extraEnv = aetherEnv)
                    backendProcess = proc
                    pipeLogs(proc, "Aether-Chain")
                    var ready = false
                    for (i in 1..120) {
                        if (stopping.get() || !proc.isAlive) break
                        if (isSocks5HandshakeReady(BACKEND_SOCKS_PORT)) { ready = true; break }
                        Thread.sleep(500)
                    }
                    if (!ready || stopping.get()) throw IllegalStateException("اتصال زنجیره‌ای Aether روی سرور آماده نشد.")
                    VpnStateStore.appendLog("[OK] اتصال زنجیره‌ای Aether روی سرور برقرار شد.")
                }

                // 3. Build Android TUN Interface (or skip in Proxy-Only Mode!)
                if (cfg.proxyOnly) {
                    VpnStateStore.isProxyOnly = true
                    VpnStateStore.appendLog("[Proxy-Only] حالت پروکسی محلی فعال شد (بدون اشغال اسلات VPN). SOCKS5: 127.0.0.1:$XRAY_SOCKS_PORT")
                } else {
                    establishTunBridge(cfg, activeSocksPort)
                }

                if (cfg.allowLan) {
                    val lanIp = findLocalLanIp() ?: "192.168.43.1"
                    val authTag = if (cfg.lanUser.isNotBlank() && cfg.lanPass.isNotBlank()) " [Auth]" else ""
                    VpnStateStore.lanProxyInfo = "HTTP: $lanIp:$XRAY_HTTP_PORT | SOCKS5: $lanIp:${XRAY_HTTP_PORT + 1}$authTag"
                    VpnStateStore.appendLog("[LAN] اشتراک‌گذاری هات‌اسپات فعال شد -> ${VpnStateStore.lanProxyInfo}")
                }

                val engineLabel = when (cfg.activeEngine) {
                    "xray" -> cfg.selectedNodeLabel.ifBlank { "Xray-core" }
                    "patterniha" -> cfg.selectedNodeLabel.ifBlank { "Xray Patterniha" }
                    "singbox" -> cfg.selectedNodeLabel.ifBlank { "sing-box" }
                    "mihomo" -> "Mihomo"
                    else -> if (cfg.psiphon != "off") "Aether + Psiphon (${cfg.region.ifBlank { "Auto" }})" else if (cfg.tor != "off") "Aether + Tor" else "Aether (${cfg.sni})"
                }
                VpnStateStore.connectedAtMs = System.currentTimeMillis()
                VpnStateStore.status = "CONNECTED"
                VpnStateStore.statusMessage = "متصل • $engineLabel"
                VpnStateStore.appendLog("[OK] اتصال کامل برقرار شد! تفکیک ترافیک ایران فعال است.")
                updateNotification("متصل — Soomali ($engineLabel)")
                ZirgozarTileService.requestSync(this)
                ZirgozarWidgetProvider.updateAllWidgets(this)

                // Fetch Exit IP & Country asynchronously through the active tunnel
                Thread {
                    val info = UsageStatsManager.fetchExitIpInfo(activeSocksPort)
                    if (info.isNotBlank() && sessionSeq.get() == mySession) {
                        VpnStateStore.exitIpInfo = info
                        VpnStateStore.appendLog("[Exit] خروجی فعلی: $info")
                        ZirgozarTileService.requestSync(this)
                        ZirgozarWidgetProvider.updateAllWidgets(this)
                    }
                }.start()

                // 4. Screen-Aware Eco Telemetry + Smart Sleep Timer + Auto-Failover Watchdog
                var prevRx = 0L
                var prevTx = 0L
                var baseRx = 0L
                var baseTx = 0L
                var elapsedSec = 0L
                var lastUsageFlushSec = 0L
                var lastWidgetSyncSec = 0L
                var lastNotifSyncSec = 0L
                var lastBatteryCheckSec = -60L
                var ultraEcoActive = false
                var ghostSec = 0L
                if (cfg.activeEngine == "aether" && cfg.peer.isNotBlank()) EndpointScanner.recordWarmEndpoint(this, cfg.peer)
                var lastWatchdogSec = 0L
                var failStreak = 0
                autoSlept = false

                while (!stopping.get() && (xProc == null || xProc.isAlive) && (backendProcess == null || backendProcess!!.isAlive)) {
                    val stepSec = when {
                        isScreenOn -> 1L
                        ultraEcoActive || VpnStateStore.isPaused || autoSlept -> 30L
                        else -> 20L
                    }
                    if (!VpnStateStore.isPaused && !VpnStateStore.isProxyOnly) {
                        try {
                            val stats = TProxyService.TProxyGetStats()
                            if (stats != null && stats.size >= 4) {
                                val curTx = stats[1]
                                val curRx = stats[3]
                                val dTx = if (curTx < prevTx) {
                                    baseTx += prevTx
                                    curTx
                                } else {
                                    curTx - prevTx
                                }
                                val dRx = if (curRx < prevRx) {
                                    baseRx += prevRx
                                    curRx
                                } else {
                                    curRx - prevRx
                                }
                                VpnStateStore.txSpeedBps = dTx / stepSec
                                VpnStateStore.rxSpeedBps = dRx / stepSec
                                accTx += dTx
                                accRx += dRx
                                if (!isScreenOn) idleBytesSinceScreenOff += (dTx + dRx)
                                // Ghost Connection Detector (H3 Fixed): TX > 8KB with 0 RX for 15 consecutive seconds
                                // Routes cleanly through triggerFailover = true so finally{} reconnects instead of calling stopSelf().
                                if (cfg.ghostDetector && isScreenOn && !VpnStateStore.isPaused && !VpnStateStore.isProxyOnly) {
                                    if (dTx > 8192L && dRx == 0L) {
                                        ghostSec += stepSec
                                        if (ghostSec >= 15L) {
                                            ghostSec = 0L
                                            VpnStateStore.appendLog("[GhostDetector] اتصال شبح شناسایی شد (ارسال بالای ۸ کیلوبایت بدون دریافت به مدت ۱۵ ثانیه) — اتصال مجدد هوشمند...")
                                            triggerFailover = true
                                            break
                                        }
                                    } else if (dRx > 0L) {
                                        ghostSec = 0L
                                    }
                                }
                                prevTx = curTx
                                prevRx = curRx
                                VpnStateStore.txBytes = baseTx + curTx
                                VpnStateStore.rxBytes = baseRx + curRx
                            }
                        } catch (_: Throwable) {
                        }
                    }

                    elapsedSec += stepSec

                    // Smart Sleep Timer: if screen is OFF >= 30 min with negligible traffic (<32KB), auto-Pause TUN
                    if (cfg.smartSleep && !isScreenOn && !VpnStateStore.isPaused && !VpnStateStore.isProxyOnly && screenOffSinceMs > 0L) {
                        val offDurationMs = System.currentTimeMillis() - screenOffSinceMs
                        if (offDurationMs >= 1_800_000L) {
                            if (idleBytesSinceScreenOff < 32_768L) {
                                autoSlept = true
                                VpnStateStore.appendLog("[SmartSleep] ۳۰ دقیقه بیکاری با صفحه خاموش؛ توقف موقت خودکار برای صرفه‌جویی باتری.")
                                pauseTunOnly()
                            } else {
                                // Active background download detected; reset 30-min idle window
                                screenOffSinceMs = System.currentTimeMillis()
                                idleBytesSinceScreenOff = 0L
                            }
                        }
                    }

                    if (elapsedSec - lastUsageFlushSec >= 20L && (accRx > 0L || accTx > 0L)) {
                        UsageStatsManager.recordDelta(this, accRx, accTx)
                        accRx = 0L; accTx = 0L
                        lastUsageFlushSec = elapsedSec
                        if (cfg.dailyDataCapMb > 0 && UsageStatsManager.shouldFireDailyCapAlert(this, cfg.dailyDataCapMb)) {
                            sendDataCapAlertNotification(cfg.dailyDataCapMb)
                        }
                    }
                    // Ultra-Eco Battery Saver check every 60s (zero BroadcastReceiver overhead)
                    if (cfg.ultraEcoAuto && elapsedSec - lastBatteryCheckSec >= 60L) {
                        lastBatteryCheckSec = elapsedSec
                        val bm = getSystemService(BATTERY_SERVICE) as? BatteryManager
                        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
                        val charging = bm?.isCharging ?: false
                        val nowUltra = !charging && pct in 1..20
                        if (nowUltra != ultraEcoActive) {
                            ultraEcoActive = nowUltra
                            if (ultraEcoActive) {
                                VpnStateStore.appendLog("[Ultra-Eco] باتری زیر ۲۰٪ ($pct٪) — حالت فوق‌کم‌مصرف فعال شد.")
                                updateNotification("متصل (حالت فوق‌کم‌مصرف باتری)")
                            } else {
                                VpnStateStore.appendLog("[Ultra-Eco] وضعیت باتری نرمال شد ($pct٪).")
                            }
                        }
                    }
                    // Live speed in persistent notification ONLY when screen is ON & NOT in Ultra-Eco mode
                    if (isScreenOn && !ultraEcoActive && !VpnStateStore.isPaused && !VpnStateStore.isProxyOnly && elapsedSec - lastNotifSyncSec >= 3L) {
                        val spTxt = "↓ ${fmtSpeedBps(VpnStateStore.rxSpeedBps)}  ↑ ${fmtSpeedBps(VpnStateStore.txSpeedBps)}"
                        val exitTxt = if (VpnStateStore.exitIpInfo.isNotBlank()) " • ${VpnStateStore.exitIpInfo}" else ""
                        updateNotification(spTxt + exitTxt)
                        lastNotifSyncSec = elapsedSec
                    }
                    // Update home widget ONLY when screen is ON (zero wasted renders while screen is off)
                    if (isScreenOn && !ultraEcoActive && elapsedSec - lastWidgetSyncSec >= 15L) {
                        ZirgozarWidgetProvider.updateAllWidgets(this)
                        lastWidgetSyncSec = elapsedSec
                    }
                    // Run Watchdog ONLY when screen is ON and not paused (lets cellular modem sleep deeply at night!)
                    if (cfg.autoFailover && isScreenOn && !VpnStateStore.isPaused && elapsedSec - lastWatchdogSec >= 15L) {
                        lastWatchdogSec = elapsedSec
                        val ok = EndpointScanner.verifySocksConnectivity(activeSocksPort)
                        if (ok) {
                            failStreak = 0
                        } else {
                            failStreak++
                            VpnStateStore.appendLog("[Watchdog] هشدار اختلال اتصال ($failStreak/2)...")
                            if (failStreak >= 2) {
                                VpnStateStore.appendLog("[Watchdog] قطع شدن مسیر تایید شد؛ در حال سوئیچ هوشمند خودکار...")
                                if (cfg.activeEngine == "xray" || cfg.activeEngine == "patterniha" || cfg.activeEngine == "singbox") {
                                    val next = SubscriptionManager.selectNextFailoverNode(this, cfg.customNodeLink)
                                    if (next != null) {
                                        VpnStateStore.appendLog("[Watchdog] سوئیچ به سرور جایگزین: ${next.name}")
                                    }
                                }
                                triggerFailover = true
                                break
                            }
                        }
                    }
                    synchronized(standbyLock) {
                        if (!stopping.get()) {
                            try { standbyLock.wait(stepSec * 1000L) } catch (_: InterruptedException) {}
                        }
                    }
                }

                if (!stopping.get() && !triggerFailover) {
                    VpnStateStore.status = "ERROR"
                    VpnStateStore.statusMessage = "اتصال هسته متوقف شد."
                    VpnStateStore.appendLog("[Error] یکی از هسته‌های فعال متوقف شد.")
                }
            } catch (t: Throwable) {
                if (!stopping.get()) {
                    VpnStateStore.status = "ERROR"
                    VpnStateStore.statusMessage = t.message ?: "خطا در برقراری اتصال"
                    VpnStateStore.appendLog("[Error] ${t.message}")
                }
            } finally {
                if (accRx > 0L || accTx > 0L) {
                    try { UsageStatsManager.recordDelta(this, accRx, accTx) } catch (_: Throwable) {}
                }
                if (sessionSeq.get() == mySession) {
                    cleanupResources(keepStatus = triggerFailover)
                    if (triggerFailover && !stopping.get()) {
                        val retry = Intent(this, ZirgozarVpnService::class.java).apply { action = ACTION_RECONNECT }
                        startService(retry)
                    } else {
                        stopSelf()
                    }
                }
            }
        }.apply { start() }
    }

    private fun establishTunBridge(cfg: AetherConfig, socksPort: Int = XRAY_SOCKS_PORT) {
        val builder = Builder()
            .setSession("Soomali VPN")
            .setMtu(1280)
            .addAddress("198.18.0.1", 24)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")
            .addDnsServer("1.1.1.1")

        if (cfg.ipv6Protect) {
            try {
                builder.addAddress("fdfe:dcba:9876::1", 126)
                builder.addRoute("::", 0)
            } catch (_: Throwable) {}
        }

        val splitMode = SplitTunnelManager.getMode(this)
        val splitPkgs = SplitTunnelManager.getSelectedPackages(this)
        if (splitMode == "only" && splitPkgs.isNotEmpty()) {
            var count = 0
            for (pkg in splitPkgs) {
                if (pkg == packageName) continue
                try { builder.addAllowedApplication(pkg); count++ } catch (_: Throwable) {}
            }
            VpnStateStore.appendLog("[Split] فقط $count برنامه انتخاب‌شده از تونل عبور می‌کنند.")
        } else {
            try { builder.addDisallowedApplication(packageName) } catch (_: Throwable) {}
            if (splitMode == "bypass" && splitPkgs.isNotEmpty()) {
                var count = 0
                for (pkg in splitPkgs) {
                    if (pkg == packageName) continue
                    try { builder.addDisallowedApplication(pkg); count++ } catch (_: Throwable) {}
                }
                VpnStateStore.appendLog("[Split] $count برنامه ایرانی/بانکی مستقیم از نت ایران عبور می‌کنند.")
            }
        }

        val pfd = builder.establish() ?: throw IllegalStateException("مجوز VPN توسط سیستم‌عامل تایید نشد.")
        vpnInterface = pfd

        val tproxyCfg = File(cacheDir, "tproxy.yml")
        tproxyCfg.writeText(TunnelConfigFactory.buildHevTunnelYaml(socksPort, cfg.ipv6Protect))

        val started = TProxyService.TProxyStartService(tproxyCfg.absolutePath, pfd.fd)
        if (!started) throw IllegalStateException("خطا در راه‌اندازی پل ترافیک tun2socks.")
        tproxyStarted.set(true)
    }

    private fun pauseTunOnly() {
        if (VpnStateStore.status != "CONNECTED" || VpnStateStore.isPaused || VpnStateStore.isProxyOnly) return
        lifecycleLock.lock()
        try {
            if (tproxyStarted.getAndSet(false)) {
                try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
            }
            try { vpnInterface?.close(); vpnInterface = null } catch (_: Throwable) {}
            VpnStateStore.isPaused = true
            VpnStateStore.rxSpeedBps = 0L
            VpnStateStore.txSpeedBps = 0L
            VpnStateStore.statusMessage = if (autoSlept) "خواب هوشمند (صرفه‌جویی باتری)" else "توقف موقت (هسته‌ها گرم و آماده)"
            VpnStateStore.appendLog("[Pause] تونل موقتاً متوقف شد؛ هسته Aether/Xray در پس‌زمینه آماده است.")
            updateNotification("توقف موقت — آماده ادامه فوری")
            ZirgozarTileService.requestSync(this)
            ZirgozarWidgetProvider.updateAllWidgets(this)
        } finally {
            lifecycleLock.unlock()
        }
    }

    private fun resumeTunOnly() {
        if (VpnStateStore.status != "CONNECTED" || !VpnStateStore.isPaused) return
        Thread {
            lifecycleLock.lock()
            try {
                val cfg = AetherConfig.load(this)
                establishTunBridge(cfg, currentActiveSocksPort)
                VpnStateStore.isPaused = false
                VpnStateStore.statusMessage = "متصل (ادامه فوری)"
                VpnStateStore.appendLog("[Resume] اتصال در کمتر از ۱ ثانیه برقرار شد!")
                updateNotification("متصل — Soomali")
                ZirgozarTileService.requestSync(this)
                ZirgozarWidgetProvider.updateAllWidgets(this)
            } catch (t: Throwable) {
                VpnStateStore.appendLog("[Error] خطا در ادامه فوری: ${t.message}")
            } finally {
                lifecycleLock.unlock()
            }
        }.start()
    }

    private fun findLocalLanIp(): String? {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip
                    }
                }
            }
            null
        } catch (_: Throwable) { null }
    }

    private fun pipeLogs(proc: Process, tag: String) {
        Thread {
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String?
                    val connRegex = Regex("accepted\\s+(?:tcp:|udp:)?([^\\s]+)\\s+\\[[^\\]]*->\\s*([^\\]]+)\\]")
                    while (reader.readLine().also { line = it } != null) {
                        line?.let { l ->
                            if (tag == "Xray" && l.contains("accepted")) {
                                connRegex.find(l)?.let { m ->
                                    VpnStateStore.recordConnection(m.groupValues[1], m.groupValues[2])
                                }
                            } else {
                                if (tag == "Xray" && (l.contains("Failed to start") || l.contains("common/errors") || l.contains("infra/conf"))) {
                                    lastXrayError = l.takeLast(220)
                                }
                                VpnStateStore.appendLog("[$tag] $l")
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }.start()
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { socket -> socket.connect(InetSocketAddress("127.0.0.1", port), 250); true }
        } catch (_: Throwable) { false }
    }

    private fun isSocks5HandshakeReady(port: Int, timeoutMs: Int = 800): Boolean {
        return try {
            Socket().use { s ->
                s.soTimeout = timeoutMs
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val rep = ByteArray(2)
                var read = 0
                while (read < 2) {
                    val r = inp.read(rep, read, 2 - read)
                    if (r <= 0) return false
                    read += r
                }
                rep[0] == 0x05.toByte() && rep[1] == 0x00.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun terminateSafely(proc: Process?) {
        if (proc == null) return
        try {
            proc.destroy()
            if (!proc.waitFor(1200, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
        } catch (_: Throwable) {
            try { proc.destroyForcibly() } catch (_: Throwable) {}
        }
    }

    private fun cleanupResources(keepStatus: Boolean = false) {
        wakeStandbyLoop()
        lifecycleLock.lock()
        try {
            VpnStateStore.connectedAtMs = 0L
            VpnStateStore.rxSpeedBps = 0L
            VpnStateStore.txSpeedBps = 0L
            VpnStateStore.lanProxyInfo = ""
            if (tproxyStarted.getAndSet(false)) {
                try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
            }
            try { vpnInterface?.close(); vpnInterface = null } catch (_: Throwable) {}
            terminateSafely(xrayProcess); xrayProcess = null
            terminateSafely(backendProcess); backendProcess = null
            listOf("xray-routing.json", "singbox-backend.json", "tproxy.yml").forEach { f -> try { File(cacheDir, f).delete() } catch (_: Throwable) {} }
        } finally {
            lifecycleLock.unlock()
        }
        if (!keepStatus && VpnStateStore.status != "ERROR") {
            if (AetherConfig.load(this).zeroTraceDisconnect) {
            try {
                cacheDir.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp") || f.name.endsWith(".log"))) {
                        f.delete()
                    }
                }
            } catch (_: Throwable) {}
        }
        VpnStateStore.status = "DISCONNECTED"
            VpnStateStore.statusMessage = "آماده اتصال به شبکه آزاد"
        }
        if (!keepStatus) {
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        }
        ZirgozarTileService.requestSync(this)
        ZirgozarWidgetProvider.updateAllWidgets(this)
    }

    private fun stopVpn() {
        stopping.set(true)
        VpnStateStore.appendLog("[Zirgozar] در حال قطع اتصال...")
        cleanupResources(keepStatus = false)
        stopSelf()
    }

    override fun onDestroy() {
        try { screenReceiver?.let { unregisterReceiver(it) }; screenReceiver = null } catch (_: Throwable) {}
        try { networkMonitor?.stop(); networkMonitor = null } catch (_: Throwable) {}
        stopping.set(true)
        cleanupResources(keepStatus = false)
        super.onDestroy()
    }

    private fun sendDataCapAlertNotification(capMb: Int) {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val alertChannelId = "zirgozar_alerts_ch"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(alertChannelId, "هشدارهای مصرف زیرگذر", NotificationManager.IMPORTANCE_DEFAULT)
                nm.createNotificationChannel(ch)
            }
            val openIntent = PendingIntent.getActivity(this, 102, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val capText = if (capMb >= 1024) "${capMb / 1024} گیگابایت" else "$capMb مگابایت"
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, alertChannelId)
            else @Suppress("DEPRECATION") Notification.Builder(this)
            val notif = builder
                .setContentTitle("هشدار سقف مصرف روزانه زیرگذر")
                .setContentText("مصرف امروز شما از سقف تعیین‌شده ($capText) عبور کرد.")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
            nm.notify(1002, notif)
            VpnStateStore.appendLog("[DataCap] هشدار: مصرف روزانه از سقف $capText عبور کرد.")
        } catch (_: Throwable) {}
    }

    private fun fmtSpeedBps(bps: Long): String {
        if (bps <= 0L) return "0 B/s"
        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s")
        var i = 0
        var v = bps.toDouble()
        while (v >= 1024.0 && i < units.lastIndex) { v /= 1024.0; i++ }
        return if (i == 0) "${v.toInt()} B/s" else String.format(java.util.Locale.US, "%.1f %s", v, units[i])
    }

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Soomali Tunnel Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Soomali")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(text: String) {
        try { getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text)) } catch (_: Throwable) {}
    }
}
