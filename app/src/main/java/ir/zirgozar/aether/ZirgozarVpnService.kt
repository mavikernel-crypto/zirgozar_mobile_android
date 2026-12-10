package ir.zirgozar.aether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

class ZirgozarVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var backendProcess: Process? = null
    private var xrayProcess: Process? = null
    private var workerThread: Thread? = null
    @Volatile private var stopping = false
    @Volatile private var tproxyStarted = false

    companion object {
        const val ACTION_START = "ir.zirgozar.aether.START"
        const val ACTION_STOP = "ir.zirgozar.aether.STOP"
        const val XRAY_SOCKS_PORT = 10808
        private const val BACKEND_SOCKS_PORT = 10818
        private const val CHANNEL_ID = "zirgozar_mobile_vpn"
        private const val NOTIF_ID = 101
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (VpnStateStore.status == "CONNECTING" || VpnStateStore.status == "CONNECTED") {
                    return START_STICKY
                }
                EndpointScanner.cancelScan()
                startForeground(NOTIF_ID, buildNotification("در حال راه‌اندازی هسته‌های زیرگذر..."))
                startVpn()
            }
        }
        return START_STICKY
    }

    private fun startVpn() {
        stopping = false
        tproxyStarted = false
        VpnStateStore.status = "CONNECTING"
        VpnStateStore.statusMessage = "در حال اتصال و اعمال قوانین تفکیک ترافیک..."
        VpnStateStore.rxBytes = 0L
        VpnStateStore.txBytes = 0L
        VpnStateStore.rxSpeedBps = 0L
        VpnStateStore.txSpeedBps = 0L
        VpnStateStore.lastPingMs = -1
        VpnStateStore.clearLogs()

        workerThread = Thread {
            try {
                val cfg = AetherConfig.load(this)
                val stateDir = File(filesDir, "aether_state").apply { mkdirs() }
                val geoDir = TrafficManager.getGeoDir(this)

                val xrayBin = CoreManager.resolveBinary(this, "xray")
                    ?: throw IllegalStateException("هسته مرکزی Xray در برنامه یافت نشد.")

                if (cfg.activeEngine == "aether") {
                    val aetherBin = CoreManager.resolveBinary(this, "aether")
                        ?: throw IllegalStateException("هسته Aether یافت نشد.")
                    val cmd = cfg.buildAetherCommand(
                        aetherBin = aetherBin,
                        stateDir = stateDir,
                        socksPort = BACKEND_SOCKS_PORT,
                        forceScanOnly = false
                    )
                    VpnStateStore.appendLog("[Aether] اجرای هسته Aether روی پورت $BACKEND_SOCKS_PORT...")
                    val proc = EndpointScanner.startBinaryWithFallback(this, "aether", cmd, stateDir)
                    backendProcess = proc
                    pipeLogs(proc, "Aether")

                    var backendReady = false
                    for (i in 1..120) {
                        if (stopping || !proc.isAlive) break
                        if (isLocalPortOpen(BACKEND_SOCKS_PORT)) {
                            backendReady = true
                            break
                        }
                        Thread.sleep(500)
                    }
                    if (!backendReady || stopping) {
                        throw IllegalStateException("هسته Aether نتوانست به درگاه وصل شود. کادر لاگ را ببینید یا «اسکن اندپوینت» را بزنید.")
                    }
                    VpnStateStore.appendLog("[OK] هسته آزاد Aether آماده به کار شد.")
                } else if (cfg.activeEngine == "mihomo") {
                    val mihomoBin = CoreManager.resolveBinary(this, "mihomo")
                        ?: throw IllegalStateException("هسته Mihomo یافت نشد.")
                    val mihomoDir = File(filesDir, "mihomo_state").apply { mkdirs() }
                    val cfgFile = File(mihomoDir, "config.yaml")
                    val yamlContent = cfg.mihomoConfig.ifBlank {
                        throw IllegalStateException("لطفاً کانفیگ YAML کلش متا را در بخش تنظیمات Mihomo وارد کنید.")
                    }
                    cfgFile.writeText("mixed-port: $BACKEND_SOCKS_PORT\nallow-lan: false\nmode: global\n$yamlContent")
                    val proc = EndpointScanner.startBinaryWithFallback(
                        this,
                        "mihomo",
                        listOf(mihomoBin.absolutePath, "-d", mihomoDir.absolutePath, "-f", cfgFile.absolutePath),
                        mihomoDir
                    )
                    backendProcess = proc
                    pipeLogs(proc, "Mihomo")
                    Thread.sleep(1500)
                }

                val xrayConfigJson = TrafficManager.buildXrayConfig(
                    context = this,
                    appCfg = cfg,
                    xraySocksPort = XRAY_SOCKS_PORT,
                    backendSocksPort = BACKEND_SOCKS_PORT
                )
                val xrayConfigFile = File(cacheDir, "xray-routing.json")
                xrayConfigFile.writeText(xrayConfigJson)

                VpnStateStore.appendLog("[Xray] راه‌اندازی موتور مسیریابی و تفکیک ترافیک ایران...")
                val xProc = EndpointScanner.startBinaryWithFallback(
                    context = this,
                    coreId = "xray",
                    cmd = listOf(xrayBin.absolutePath, "run", "-c", xrayConfigFile.absolutePath),
                    workDir = cacheDir,
                    extraEnv = mapOf("XRAY_LOCATION_ASSET" to geoDir.absolutePath)
                )
                xrayProcess = xProc
                pipeLogs(xProc, "Xray")

                var xrayReady = false
                for (i in 1..40) {
                    if (stopping || !xProc.isAlive) break
                    if (isLocalPortOpen(XRAY_SOCKS_PORT)) {
                        xrayReady = true
                        break
                    }
                    Thread.sleep(250)
                }
                if (!xrayReady || stopping) {
                    throw IllegalStateException("موتور مسیریابی Xray آماده نشد. لاگ را بررسی کنید.")
                }

                val builder = Builder()
                    .setSession("Zirgozar Mobile")
                    .setMtu(1280)
                    .addAddress("198.18.0.1", 24)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer("8.8.8.8")
                    .addDnsServer("1.1.1.1")

                // Apply Per-App Split Tunneling
                val splitMode = SplitTunnelManager.getMode(this)
                val splitPkgs = SplitTunnelManager.getSelectedPackages(this)
                if (splitMode == "only" && splitPkgs.isNotEmpty()) {
                    var count = 0
                    for (pkg in splitPkgs) {
                        if (pkg == packageName) continue
                        try {
                            builder.addAllowedApplication(pkg)
                            count++
                        } catch (_: Throwable) {
                        }
                    }
                    VpnStateStore.appendLog("[Split] حالت «فقط برنامه‌های انتخاب‌شده» برای $count برنامه فعال شد.")
                } else {
                    try {
                        builder.addDisallowedApplication(packageName)
                    } catch (_: Throwable) {
                    }
                    if (splitMode == "bypass" && splitPkgs.isNotEmpty()) {
                        var count = 0
                        for (pkg in splitPkgs) {
                            if (pkg == packageName) continue
                            try {
                                builder.addDisallowedApplication(pkg)
                                count++
                            } catch (_: Throwable) {
                            }
                        }
                        VpnStateStore.appendLog("[Split] حالت «دور زدن VPN» برای $count برنامه فعال شد.")
                    }
                }

                val pfd = builder.establish()
                    ?: throw IllegalStateException("مجوز VPN توسط سیستم‌عامل تایید نشد.")
                vpnInterface = pfd

                val tproxyCfg = File(cacheDir, "tproxy.yml")
                tproxyCfg.writeText(
                    "tunnel:\n" +
                    "  mtu: 1280\n" +
                    "  ipv4: 198.18.0.1\n" +
                    "socks5:\n" +
                    "  port: $XRAY_SOCKS_PORT\n" +
                    "  address: 127.0.0.1\n" +
                    "  udp: 'tcp'\n" +
                    "misc:\n" +
                    "  task-stack-size: 81920\n" +
                    "  connect-timeout: 5000\n" +
                    "  read-write-timeout: 60000\n" +
                    "  log-level: warn\n"
                )

                val started = TProxyService.TProxyStartService(tproxyCfg.absolutePath, pfd.fd)
                if (!started) throw IllegalStateException("خطا در راه‌اندازی پل ترافیک tun2socks.")
                tproxyStarted = true

                val engineLabel = when (cfg.activeEngine) {
                    "xray" -> cfg.selectedNodeLabel.ifBlank { "Xray-core" }
                    "mihomo" -> "Mihomo"
                    else -> "Aether (${cfg.sni})"
                }
                VpnStateStore.connectedAtMs = System.currentTimeMillis()
                VpnStateStore.status = "CONNECTED"
                VpnStateStore.statusMessage = "متصل • $engineLabel"
                VpnStateStore.appendLog("[OK] اتصال کامل برقرار شد! تفکیک ترافیک ایران فعال است.")
                updateNotification("متصل — زیرگذر ($engineLabel)")

                var prevRx = 0L
                var prevTx = 0L

                while (!stopping && xProc.isAlive && (backendProcess == null || backendProcess!!.isAlive)) {
                    try {
                        val stats = TProxyService.TProxyGetStats()
                        if (stats != null && stats.size >= 4) {
                            val curTx = stats[1]
                            val curRx = stats[3]
                            VpnStateStore.txSpeedBps = (curTx - prevTx).coerceAtLeast(0L)
                            VpnStateStore.rxSpeedBps = (curRx - prevRx).coerceAtLeast(0L)
                            prevTx = curTx
                            prevRx = curRx
                            VpnStateStore.txBytes = curTx
                            VpnStateStore.rxBytes = curRx
                        }
                    } catch (_: Throwable) {
                    }
                    Thread.sleep(1000)
                }

                if (!stopping) {
                    VpnStateStore.status = "ERROR"
                    VpnStateStore.statusMessage = "اتصال هسته متوقف شد."
                    VpnStateStore.appendLog("[Error] یکی از هسته‌های فعال متوقف شد.")
                }
            } catch (t: Throwable) {
                if (!stopping) {
                    VpnStateStore.status = "ERROR"
                    VpnStateStore.statusMessage = t.message ?: "خطا در برقراری اتصال"
                    VpnStateStore.appendLog("[Error] ${t.message}")
                }
            } finally {
                cleanupResources()
                stopSelf()
            }
        }.apply { start() }
    }

    private fun pipeLogs(proc: Process, tag: String) {
        Thread {
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        line?.let { VpnStateStore.appendLog("[$tag] $it") }
                    }
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun isLocalPortOpen(port: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 250)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun cleanupResources() {
        VpnStateStore.connectedAtMs = 0L
        VpnStateStore.rxSpeedBps = 0L
        VpnStateStore.txSpeedBps = 0L
        if (tproxyStarted) {
            try {
                TProxyService.TProxyStopService()
            } catch (_: Throwable) {
            }
            tproxyStarted = false
        }
        try {
            vpnInterface?.close()
            vpnInterface = null
        } catch (_: Throwable) {
        }
        try {
            xrayProcess?.destroy()
            xrayProcess = null
        } catch (_: Throwable) {
        }
        try {
            backendProcess?.destroy()
            backendProcess = null
        } catch (_: Throwable) {
        }
        if (VpnStateStore.status != "ERROR") {
            VpnStateStore.status = "DISCONNECTED"
            VpnStateStore.statusMessage = "آماده اتصال به شبکه آزاد"
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    private fun stopVpn() {
        stopping = true
        VpnStateStore.appendLog("[Zirgozar] در حال قطع اتصال...")
        cleanupResources()
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        cleanupResources()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "سرویس تونل زیرگذر",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("زیرگذر موبایل")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Throwable) {
        }
    }
}
