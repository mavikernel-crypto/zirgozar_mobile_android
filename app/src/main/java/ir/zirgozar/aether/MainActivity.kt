package ir.zirgozar.aether

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            launchVpnService()
        } else {
            Toast.makeText(this, "برای اتصال باید مجوز VPN را تایید کنید.", Toast.LENGTH_LONG).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        TrafficManager.ensureBundledGeo(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        webView = WebView(this)
        webView.setBackgroundColor(0xFF070B14.toInt())
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
        }
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(ZirgozarBridge(), "ZirgozarAndroid")
        webView.loadUrl("file:///android_asset/index.html")
    }

    private fun launchVpnService() {
        val intent = Intent(this, ZirgozarVpnService::class.java).apply {
            action = ZirgozarVpnService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    inner class ZirgozarBridge {

        @JavascriptInterface
        fun getConfig(): String {
            return AetherConfig.load(this@MainActivity).toJson()
        }

        @JavascriptInterface
        fun saveConfig(jsonStr: String): Boolean {
            return try {
                val cfg = AetherConfig.fromJson(jsonStr)
                AetherConfig.save(this@MainActivity, cfg)
                true
            } catch (_: Throwable) {
                false
            }
        }

        @JavascriptInterface
        fun resetDefaultPreset(): String {
            val cur = AetherConfig.load(this@MainActivity)
            val parsed = AetherConfig.parseAetherUri(AetherConfig.DEFAULT_ZIRGOZAR_LINK, cur) ?: AetherConfig()
            AetherConfig.save(this@MainActivity, parsed)
            return parsed.toJson()
        }

        @JavascriptInterface
        fun importAetherLink(link: String): String {
            val trimmed = link.trim()
            val cur = AetherConfig.load(this@MainActivity)
            if (trimmed.startsWith("aether://", ignoreCase = true)) {
                val parsed = AetherConfig.parseAetherUri(trimmed, cur) ?: return ""
                AetherConfig.save(this@MainActivity, parsed)
                return parsed.toJson()
            } else if (
                trimmed.startsWith("vless://", ignoreCase = true) ||
                trimmed.startsWith("vmess://", ignoreCase = true) ||
                trimmed.startsWith("trojan://", ignoreCase = true) ||
                trimmed.startsWith("ss://", ignoreCase = true)
            ) {
                val added = SubscriptionManager.importRawLinks(this@MainActivity, trimmed)
                val updated = cur.copy(activeEngine = "xray", customNodeLink = trimmed.lines().first().trim())
                AetherConfig.save(this@MainActivity, updated)
                if (added > 0) {
                    Toast.makeText(this@MainActivity, "$added لینک به لیست سرورها اضافه شد.", Toast.LENGTH_SHORT).show()
                }
                return updated.toJson()
            }
            return ""
        }

        // --- Subscriptions & Nodes ---
        @JavascriptInterface
        fun getSubscriptionsState(): String {
            return SubscriptionManager.getStateJson(this@MainActivity)
        }

        @JavascriptInterface
        fun addSubscription(name: String, url: String): String {
            val (ok, msg) = SubscriptionManager.addAndFetchSubscription(this@MainActivity, name, url)
            return JSONObject().apply {
                put("ok", ok)
                put("message", msg)
            }.toString()
        }

        @JavascriptInterface
        fun refreshSubscription(subId: String): String {
            val (ok, msg) = SubscriptionManager.refreshSubscription(this@MainActivity, subId)
            return JSONObject().apply {
                put("ok", ok)
                put("message", msg)
            }.toString()
        }

        @JavascriptInterface
        fun deleteSubscription(subId: String): Boolean {
            SubscriptionManager.deleteSubscription(this@MainActivity, subId)
            return true
        }

        @JavascriptInterface
        fun importBulkLinks(rawText: String): Int {
            return SubscriptionManager.importRawLinks(this@MainActivity, rawText)
        }

        @JavascriptInterface
        fun clearAllNodes(): Boolean {
            SubscriptionManager.clearAllNodes(this@MainActivity)
            return true
        }

        @JavascriptInterface
        fun pingAllNodes(): Int {
            return SubscriptionManager.pingAllNodes(this@MainActivity)
        }

        @JavascriptInterface
        fun selectFastestNode(): String {
            val best = SubscriptionManager.selectFastestNode(this@MainActivity) ?: return ""
            return best.toJson().toString()
        }

        @JavascriptInterface
        fun activateNode(nodeId: String): String {
            val node = SubscriptionManager.activateNode(this@MainActivity, nodeId) ?: return ""
            return node.toJson().toString()
        }

        // --- Per-App Split Tunneling ---
        @JavascriptInterface
        fun getInstalledApps(includeSystem: Boolean): String {
            return SplitTunnelManager.getInstalledAppsJson(this@MainActivity, includeSystem)
        }

        @JavascriptInterface
        fun setSplitTunnelMode(mode: String): Boolean {
            SplitTunnelManager.setMode(this@MainActivity, mode)
            return true
        }

        @JavascriptInterface
        fun toggleSplitApp(pkg: String, selected: Boolean): Int {
            return SplitTunnelManager.togglePackage(this@MainActivity, pkg, selected)
        }

        @JavascriptInterface
        fun autoSelectIranianApps(): Int {
            return SplitTunnelManager.autoSelectIranianApps(this@MainActivity)
        }

        @JavascriptInterface
        fun clearSplitSelection(): Boolean {
            SplitTunnelManager.clearSelection(this@MainActivity)
            return true
        }

        // --- Ping & Endpoint Scan ---
        @JavascriptInterface
        fun measurePing(): Int {
            return try {
                val t0 = SystemClock.elapsedRealtime()
                val conn = if (VpnStateStore.status == "CONNECTED") {
                    val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.XRAY_SOCKS_PORT))
                    URL("http://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection
                } else {
                    URL("http://www.gstatic.com/generate_204").openConnection() as HttpURLConnection
                }
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.requestMethod = "GET"
                val code = conn.responseCode
                conn.disconnect()
                val elapsed = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
                if (code in 200..299) {
                    VpnStateStore.lastPingMs = elapsed
                    elapsed
                } else {
                    -1
                }
            } catch (_: Throwable) {
                -1
            }
        }

        @JavascriptInterface
        fun startEndpointScan(draftJson: String) {
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                val stopIntent = Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                    action = ZirgozarVpnService.ACTION_STOP
                }
                startService(stopIntent)
            }
            EndpointScanner.startScan(this@MainActivity, draftJson)
        }

        @JavascriptInterface
        fun cancelEndpointScan() {
            EndpointScanner.cancelScan()
        }

        @JavascriptInterface
        fun getEndpointScanStatus(): String {
            return EndpointScanner.getStatusJson()
        }

        // --- Traffic Management ---
        @JavascriptInterface
        fun getTrafficSettings(): String {
            return TrafficManager.load(this@MainActivity).toJson().toString()
        }

        @JavascriptInterface
        fun saveTrafficSettings(jsonStr: String): Boolean {
            return try {
                val j = JSONObject(jsonStr)
                fun strList(key: String): List<String> {
                    val arr = j.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                }
                val rulesArr = j.optJSONArray("shuntRules") ?: JSONArray()
                val rules = (0 until rulesArr.length()).mapNotNull { idx ->
                    rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) }
                }
                val ts = TrafficSettings(
                    routeIr = j.optBoolean("routeIr", true),
                    blockAds = j.optBoolean("blockAds", true),
                    blockTorrent = j.optBoolean("blockTorrent", true),
                    blockQuic = j.optString("blockQuic", "auto"),
                    routeGames = j.optBoolean("routeGames", false),
                    gameDomains = strList("gameDomains"),
                    directDomains = strList("directDomains"),
                    directIps = strList("directIps"),
                    geoSource = j.optString("geoSource", "chocolate4u_lite"),
                    shuntRules = rules
                )
                TrafficManager.save(this@MainActivity, ts)
                true
            } catch (_: Throwable) {
                false
            }
        }

        @JavascriptInterface
        fun getGeoStatus(): String {
            return TrafficManager.getGeoStatusJson(this@MainActivity)
        }

        @JavascriptInterface
        fun updateGeoFiles(sourceId: String): String {
            val (ok, msg) = TrafficManager.updateGeoFiles(this@MainActivity, sourceId)
            return JSONObject().apply {
                put("ok", ok)
                put("message", msg)
            }.toString()
        }

        // --- Core Manager ---
        @JavascriptInterface
        fun getCoresStatus(): String {
            return CoreManager.getCoresStatusJson(this@MainActivity)
        }

        @JavascriptInterface
        fun updateCore(coreId: String): String {
            val (ok, msg) = CoreManager.updateCoreFromGithub(this@MainActivity, coreId)
            return JSONObject().apply {
                put("ok", ok)
                put("message", msg)
            }.toString()
        }

        // --- Connection ---
        @JavascriptInterface
        fun toggleConnection() {
            runOnUiThread {
                val st = VpnStateStore.status
                if (st == "CONNECTED" || st == "CONNECTING") {
                    val stopIntent = Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                        action = ZirgozarVpnService.ACTION_STOP
                    }
                    startService(stopIntent)
                } else {
                    val prepareIntent = VpnService.prepare(this@MainActivity)
                    if (prepareIntent != null) {
                        vpnPermissionLauncher.launch(prepareIntent)
                    } else {
                        launchVpnService()
                    }
                }
            }
        }

        @JavascriptInterface
        fun clearCache(): Boolean {
            return try {
                val stateDir = File(filesDir, "aether_state")
                stateDir.listFiles()?.forEach { f ->
                    if (f.name.contains("lastconn")) f.delete()
                }
                VpnStateStore.appendLog("[Zirgozar] کش آخرین درگاه‌های سالم پاک شد.")
                true
            } catch (_: Throwable) {
                false
            }
        }

        @JavascriptInterface
        fun getStatus(): String {
            val uptimeSec = if (VpnStateStore.connectedAtMs > 0L) {
                ((System.currentTimeMillis() - VpnStateStore.connectedAtMs) / 1000L).coerceAtLeast(0L)
            } else 0L
            return JSONObject().apply {
                put("status", VpnStateStore.status)
                put("message", VpnStateStore.statusMessage)
                put("rxBytes", VpnStateStore.rxBytes)
                put("txBytes", VpnStateStore.txBytes)
                put("rxSpeedBps", VpnStateStore.rxSpeedBps)
                put("txSpeedBps", VpnStateStore.txSpeedBps)
                put("uptimeSec", uptimeSec)
                put("lastPingMs", VpnStateStore.lastPingMs)
                put("logs", VpnStateStore.getLogsText())
            }.toString()
        }
    }
}
