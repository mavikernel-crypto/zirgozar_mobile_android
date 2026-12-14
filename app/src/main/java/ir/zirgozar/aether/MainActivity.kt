package ir.zirgozar.aether

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val bgExecutor = Executors.newCachedThreadPool()
    @Volatile private var pendingBackupPassword: String = ""
    @Volatile private var pendingEncryptedBackupJson: String = ""
    private val autoFindAiRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val autoRescueRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private data class RescueCandidate(
        val id: String,
        val title: String,
        val detail: String,
        val maxWaitSec: Int,
        val apply: () -> Unit
    )
    private val autoRescueOptions = java.util.concurrent.ConcurrentHashMap<String, RescueCandidate>()

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) launchVpnService()
        else Toast.makeText(this, "برای اتصال باید مجوز VPN را تایید کنید.", Toast.LENGTH_LONG).show()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val qrScannerLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim()
        if (!raw.isNullOrEmpty()) {
            handleImportedText(raw, "اسکن QR")
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        bgExecutor.execute {
            try {
                val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                if (content.isNotBlank()) {
                    if (BackupManager.isEncryptedBackup(content)) {
                        pendingEncryptedBackupJson = content
                        emitJsEvent("backup_need_password", JSONObject().put("message", "این فایل بکاپ رمزگذاری شده است؛ رمز عبور را وارد کنید."))
                    } else if (content.trimStart().startsWith("{") && content.contains("\"ZirgozarMobile\"")) {
                        val (ok, msg) = BackupManager.importAllJson(applicationContext, content)
                        emitJsEvent("config_updated", JSONObject().put("message", msg))
                        if (ok) emitJsEvent("subs_updated", JSONObject().put("ok", true).put("message", ""))
                    } else if (content.contains("<ca>") && content.contains("remote ")) {
                        emitJsEvent("toast", JSONObject().put("message", "فایل .ovpn شناسایی شد. هسته‌های فعلی (Aether/Xray/sing-box/Mihomo) از پروتکل‌های مدرن و WireGuard (.conf) پشتیبانی می‌کنند."))
                    } else {
                        handleImportedText(content, "فایل انتخاب‌شده")
                    }
                }
            } catch (t: Throwable) {
                emitJsEvent("toast", JSONObject().put("message", "خطا در خواندن فایل: ${t.message}"))
            }
        }
    }

    private val backupExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        bgExecutor.execute {
            try {
                val pwd = pendingBackupPassword
                pendingBackupPassword = ""
                val json = if (pwd.isNotBlank()) BackupManager.exportEncryptedJson(applicationContext, pwd) else BackupManager.exportAllJson(applicationContext)
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
                emitJsEvent("toast", JSONObject().put("message", if (pwd.isNotBlank()) "بکاپ رمزگذاری‌شده (AES-256-GCM) ذخیره شد 🔒" else "بکاپ کامل تنظیمات با موفقیت ذخیره شد!"))
            } catch (t: Throwable) {
                emitJsEvent("toast", JSONObject().put("message", "خطا در ذخیره بکاپ: ${t.message}"))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        TrafficManager.ensureBundledGeo(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        applyPrivacyShield(AetherConfig.load(this).privacyShield)
        SubscriptionManager.ensureDefaultFreeSubs(this)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this)
        webView.setBackgroundColor(0xFF070B14.toInt())
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(ZirgozarBridge(), "ZirgozarAndroid")
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")

        if (intent?.action == "ir.zirgozar.aether.SHORTCUT_TOGGLE") {
            toggleVpnInternal()
        }

        // Background 24h auto-update for subscriptions & Geo rules
        val cfg = AetherConfig.load(this)
        if (cfg.biometricLock) {
            promptBiometricLock()
        }
        if (cfg.autoUpdate24h) {
            bgExecutor.execute {
                try {
                    SubscriptionManager.refreshStaleSubscriptions(applicationContext)
                    if (TrafficManager.needsAutoGeoUpdate(applicationContext)) {
                        val src = TrafficManager.load(applicationContext).geoSource
                        TrafficManager.updateGeoFiles(applicationContext, src)
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    private fun handleImportedText(raw: String, sourceLabel: String) {
        val trimmed = raw.trim()
        val low = trimmed.lowercase()
        val cur = AetherConfig.load(this)

        when {
            low.startsWith("http://") || low.startsWith("https://") -> {
                emitJsEvent("toast", JSONObject().put("message", "در حال دریافت اشتراک از $sourceLabel..."))
                bgExecutor.execute {
                    val (ok, msg) = SubscriptionManager.addAndFetchSubscription(applicationContext, sourceLabel, trimmed)
                    emitJsEvent("subs_updated", JSONObject().put("ok", ok).put("message", msg))
                }
            }
            low.startsWith("zirgozar-bundle://") -> {
                val (_, msg) = BackupManager.importBundleLink(this, trimmed)
                emitJsEvent("config_updated", JSONObject().put("message", msg))
            }
            low.startsWith("aether://") -> {
                val parsed = AetherConfig.parseAetherUri(trimmed, cur)
                if (parsed != null) {
                    AetherConfig.save(this, parsed)
                    emitJsEvent("config_updated", JSONObject().put("message", "پروفایل Aether از $sourceLabel اعمال شد"))
                }
            }
            low.contains("[interface]") && low.contains("[peer]") -> {
                SubscriptionManager.importRawLinks(this, trimmed)
                emitJsEvent("config_updated", JSONObject().put("message", "فایل WireGuard (.conf) وارد و روی sing-box فعال شد!"))
            }
            low.contains("proxies:") -> {
                AetherConfig.save(this, cur.copy(activeEngine = "mihomo", mihomoConfig = trimmed))
                emitJsEvent("config_updated", JSONObject().put("message", "فایل YAML روی هسته Mihomo بارگذاری شد!"))
            }
            else -> {
                val added = SubscriptionManager.importRawLinks(this, trimmed)
                if (added > 0) {
                    val firstNode = SubscriptionManager.loadNodes(this).firstOrNull()
                    if (firstNode != null) SubscriptionManager.activateNode(this, firstNode.id)
                    emitJsEvent("subs_updated", JSONObject().put("ok", true).put("message", "$added سرور از $sourceLabel وارد شد!"))
                    emitJsEvent("config_updated", JSONObject().put("message", ""))
                } else {
                    emitJsEvent("toast", JSONObject().put("message", "فرمت محتوای $sourceLabel پشتیبانی نمی‌شود."))
                }
            }
        }
    }

    private fun emitJsEvent(event: String, payload: JSONObject) {
        val encoded = JSONObject.quote(payload.toString())
        runOnUiThread {
            try {
                webView.evaluateJavascript("window.__onAndroidEvent && window.__onAndroidEvent('$event', JSON.parse($encoded));", null)
            } catch (_: Throwable) {}
        }
    }

    private fun applyPrivacyShield(enabled: Boolean) {
        runOnUiThread {
            if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == "ir.zirgozar.aether.SHORTCUT_TOGGLE") {
            toggleVpnInternal()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            try { webView.clearCache(false) } catch (_: Throwable) {}
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        webView.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        webView.resumeTimers()
        webView.onResume()
        if (AppUpdater.isDownloading) {
            emitJsEvent("app_update_progress", AppUpdater.getProgressJson())
        } else if (AppUpdater.readyApkPath.isNotEmpty()) {
            emitJsEvent("app_update_progress", AppUpdater.getProgressJson())
            AppUpdater.launchInstallerIfReady(this)
        }
    }

    override fun onDestroy() {
        autoFindAiRunning.set(false)
        autoRescueRunning.set(false)
        AetherConfigForge.stopForge()
        try { bgExecutor.shutdownNow() } catch (_: Throwable) {}
        try { webView.destroy() } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun promptBiometricLock() {
        val bm = BiometricManager.from(this)
        if (bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) != BiometricManager.BIOMETRIC_SUCCESS) {
            return
        }
        webView.alpha = 0f
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                webView.alpha = 1f
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                finish()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("قفل امنیتی زیرگذر موبایل")
            .setSubtitle("برای دسترسی به تنظیمات و کانفیگ‌ها احراز هویت کنید")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    private fun toggleVpnInternal() {
        val st = VpnStateStore.status
        if (st == "CONNECTED" || st == "CONNECTING") {
            startService(Intent(this, ZirgozarVpnService::class.java).apply { action = ZirgozarVpnService.ACTION_STOP })
        } else {
            val cfg = AetherConfig.load(this)
            if (cfg.proxyOnly) {
                launchVpnService()
            } else {
                val prepareIntent = VpnService.prepare(this)
                if (prepareIntent != null) vpnPermissionLauncher.launch(prepareIntent)
                else launchVpnService()
            }
        }
    }

    private fun launchVpnService() {
        val curCfg = AetherConfig.load(this)
        if (curCfg.uiMode == "simple" && curCfg.smartWaterfall) {
            val dec = SmartWaterfallManager.selectBestTarget(this, 1)
            VpnStateStore.appendLog("[Waterfall] اتصال یک‌کلیک جادویی (مرحله ${dec.stage}): ${dec.stageName} — ${dec.detail}")
        }
        val intent = Intent(this, ZirgozarVpnService::class.java).apply { action = ZirgozarVpnService.ACTION_START }
        ContextCompat.startForegroundService(this, intent)
    }

    inner class ZirgozarBridge {

        @JavascriptInterface
        fun getConfig(): String = AetherConfig.load(this@MainActivity).toJson()

        @JavascriptInterface
        fun saveConfig(jsonStr: String): Boolean {
            return try {
                val parsed = AetherConfig.fromJson(jsonStr)
                AetherConfig.save(this@MainActivity, parsed)
                applyPrivacyShield(parsed.privacyShield)
                true
            } catch (_: Throwable) { false }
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
            if (trimmed.isEmpty()) return ""
            handleImportedText(trimmed, "لینک")
            return AetherConfig.load(this@MainActivity).toJson()
        }

        @JavascriptInterface
        fun openQrScanner() {
            runOnUiThread {
                val opts = ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt("کد QR کانفیگ یا لینک اشتراک را اسکن کنید")
                    setBeepEnabled(false)
                    setOrientationLocked(true)
                }
                qrScannerLauncher.launch(opts)
            }
        }

        @JavascriptInterface
        fun openFileImporter() {
            runOnUiThread {
                filePickerLauncher.launch(arrayOf("*/*"))
            }
        }

        // --- Async Subscriptions & Nodes (Non-blocking!) ---
        @JavascriptInterface
        fun getSubscriptionsState(): String = SubscriptionManager.getStateJson(this@MainActivity)

        @JavascriptInterface
        fun addSubscriptionAsync(name: String, url: String) {
            bgExecutor.execute {
                val (ok, msg) = SubscriptionManager.addAndFetchSubscription(applicationContext, name, url)
                emitJsEvent("subs_updated", JSONObject().put("ok", ok).put("message", msg))
            }
        }

        @JavascriptInterface
        fun refreshSubscriptionAsync(subId: String) {
            bgExecutor.execute {
                val (ok, msg) = SubscriptionManager.refreshSubscription(applicationContext, subId)
                emitJsEvent("subs_updated", JSONObject().put("ok", ok).put("message", msg))
            }
        }

        @JavascriptInterface
        fun deleteSubscription(subId: String): Boolean {
            SubscriptionManager.deleteSubscription(this@MainActivity, subId)
            return true
        }

        @JavascriptInterface
        fun toggleSubscription(subId: String, enabled: Boolean): Boolean {
            return SubscriptionManager.toggleSubscriptionEnabled(this@MainActivity, subId, enabled)
        }

        @JavascriptInterface
        fun saveCurrentAetherNode(): String {
            return SubscriptionManager.saveCurrentAetherAsNode(this@MainActivity).toJson().toString()
        }

        @JavascriptInterface
        fun toggleNodePin(nodeId: String): Boolean {
            return SubscriptionManager.toggleNodePin(this@MainActivity, nodeId)
        }

        @JavascriptInterface
        fun rotateAiPsiphonRegion(): String {
            val regions = listOf("DE", "NL", "US", "GB", "AT", "CA", "FR")
            val cur = AetherConfig.load(this@MainActivity)
            val idx = regions.indexOf(cur.region.uppercase())
            val nextRegion = regions[(idx + 1) % regions.size]
            val updated = cur.copy(
                activeEngine = "aether",
                protocol = "masque",
                transport = "h2",
                sni = "chatgpt.com",
                psiphon = "chain",
                psiphonMode = "direct",
                region = nextRegion,
                aiMode = true,
                perfProfile = "low"
            )
            AetherConfig.save(this@MainActivity, updated)
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                runOnUiThread {
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                            action = ZirgozarVpnService.ACTION_RECONNECT
                        }
                    )
                }
            }
            return updated.toJson()
        }

        @JavascriptInterface
        fun cancelAutoFindAi() {
            autoFindAiRunning.set(false)
        }

        @JavascriptInterface
        fun autoFindCleanAiRegionAsync() {
            if (!autoFindAiRunning.compareAndSet(false, true)) return
            bgExecutor.execute {
                val regions = listOf("DE", "NL", "US", "GB", "AT", "CA", "FR")
                val cur = AetherConfig.load(applicationContext)
                val startIdx = (regions.indexOf(cur.region.uppercase()) + 1) % regions.size
                val ordered = (0 until regions.size).map { regions[(startIdx + it) % regions.size] }
                var foundRegion = ""
                try {
                    for ((step, reg) in ordered.withIndex()) {
                        if (!autoFindAiRunning.get()) {
                            emitJsEvent("ai_autofind_done", JSONObject().put("ok", false).put("cancelled", true).put("message", "جستجوی خودکار کشور AI لغو شد."))
                            return@execute
                        }
                        emitJsEvent("ai_autofind_progress", JSONObject().put("region", reg).put("step", step + 1).put("total", ordered.size))
                        val updated = AetherConfig.load(applicationContext).copy(
                            activeEngine = "aether",
                            protocol = "masque",
                            transport = "h2",
                            sni = "chatgpt.com",
                            psiphon = "chain",
                            psiphonMode = "direct",
                            region = reg,
                            aiMode = true,
                            perfProfile = "low"
                        )
                        AetherConfig.save(applicationContext, updated)
                        runOnUiThread {
                            ContextCompat.startForegroundService(
                                this@MainActivity,
                                Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                                    action = ZirgozarVpnService.ACTION_RECONNECT
                                }
                            )
                        }
                        val tWait = android.os.SystemClock.elapsedRealtime()
                        Thread.sleep(2500L)
                        while (autoFindAiRunning.get() && android.os.SystemClock.elapsedRealtime() - tWait < 14000L) {
                            if (VpnStateStore.status == "CONNECTED" && VpnStateStore.exitIpInfo.isNotBlank()) break
                            Thread.sleep(600L)
                        }
                        if (!autoFindAiRunning.get()) {
                            emitJsEvent("ai_autofind_done", JSONObject().put("ok", false).put("cancelled", true).put("message", "جستجوی خودکار کشور AI لغو شد."))
                            return@execute
                        }
                        if (VpnStateStore.status == "CONNECTED") {
                            val check = AiUnlockChecker.runCheck()
                            emitJsEvent("ai_unlock_done", check)
                            val arr = check.optJSONArray("results")
                            var aiOkCount = 0
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val o = arr.optJSONObject(i) ?: continue
                                    val id = o.optString("id")
                                    if (id in setOf("chatgpt", "gemini", "claude") && o.optBoolean("ok", false)) {
                                        aiOkCount++
                                    }
                                }
                            }
                            if (aiOkCount >= 3) {
                                foundRegion = reg
                                break
                            }
                        }
                    }
                    if (foundRegion.isNotEmpty()) {
                        emitJsEvent("ai_autofind_done", JSONObject()
                            .put("ok", true)
                            .put("region", foundRegion)
                            .put("message", "بهترین کشور کاملاً سبز پیدا و قفل شد: $foundRegion"))
                    } else {
                        emitJsEvent("ai_autofind_done", JSONObject()
                            .put("ok", false)
                            .put("message", "همه کشورها تست شدند؛ آخرین نتیجه روی صفحه نمایش داده شد."))
                    }
                } catch (t: Throwable) {
                    emitJsEvent("ai_autofind_done", JSONObject().put("ok", false).put("message", "خطا در جستجوی کشور AI: ${t.message}"))
                } finally {
                    autoFindAiRunning.set(false)
                }
            }
        }

        @JavascriptInterface
        fun applyRoutingPreset(preset: String): String {
            val (updated, msg) = TrafficManager.applyPreset(this@MainActivity, preset)
            return JSONObject().apply {
                put("ok", true)
                put("message", msg)
                put("settings", updated.toJson())
            }.toString()
        }

        @JavascriptInterface
        fun rotateWarmEndpoint(): String {
            val cur = AetherConfig.load(this@MainActivity)
            val nextEp = EndpointScanner.rotateWarmEndpoint(this@MainActivity, cur.peer)
            val updated = cur.copy(activeEngine = "aether", peer = nextEp)
            AetherConfig.save(this@MainActivity, updated)
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                runOnUiThread {
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                            action = ZirgozarVpnService.ACTION_RECONNECT
                        }
                    )
                }
            }
            return updated.toJson()
        }

        @JavascriptInterface
        fun openSystemVpnSettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {
                    emitJsEvent("toast", JSONObject().put("message", "تنظیمات VPN سیستم‌عامل در این دستگاه باز نشد."))
                }
            }
        }

        @JavascriptInterface
        fun updateOnlineAdBlockAsync() {
            bgExecutor.execute {
                val (ok, msg) = TrafficManager.updateOnlineAdBlockList(applicationContext)
                emitJsEvent("adblock_updated", JSONObject().put("ok", ok).put("message", msg))
            }
        }

        @JavascriptInterface
        fun getBundleQrLink(): String {
            return BackupManager.exportBundleLink(this@MainActivity)
        }

        @JavascriptInterface
        fun rotateSmartSni(): String {
            val res = SecurityDiagnostics.rotateAndVerifySni(this@MainActivity)
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                runOnUiThread {
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                            action = ZirgozarVpnService.ACTION_RECONNECT
                        }
                    )
                }
            }
            return res.toString()
        }

        @JavascriptInterface
        fun runFragmentTunerAsync() {
            bgExecutor.execute {
                val res = SecurityDiagnostics.runAdaptiveFragmentTuner(applicationContext)
                emitJsEvent("frag_tuner_done", res)
            }
        }

        @JavascriptInterface
        fun runSslAndGeoGuardAsync() {
            bgExecutor.execute {
                val res = SecurityDiagnostics.checkSslMitmAndGeoGuard()
                emitJsEvent("ssl_geo_done", res)
            }
        }

        @JavascriptInterface
        fun runStreamingCheckAsync() {
            bgExecutor.execute {
                val res = SecurityDiagnostics.runStreamingAndFinanceCheck()
                emitJsEvent("stream_check_done", res)
            }
        }

        @JavascriptInterface
        fun runNetworkLabAsync(host: String) {
            bgExecutor.execute {
                val res = SecurityDiagnostics.runNetworkDiagnosticsLab(host)
                emitJsEvent("net_lab_done", res)
            }
        }

        @JavascriptInterface
        fun smartWaterfallConnect(): String {
            val dec = SmartWaterfallManager.selectBestTarget(this@MainActivity, 1)
            VpnStateStore.appendLog("[Waterfall] انتخاب هوشمند مرحله ${dec.stage}: ${dec.stageName} (${dec.detail})")
            runOnUiThread {
                val action = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                    ZirgozarVpnService.ACTION_RECONNECT
                } else {
                    ZirgozarVpnService.ACTION_START
                }
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { this.action = action }
                )
            }
            return org.json.JSONObject()
                .put("stage", dec.stage)
                .put("stageName", dec.stageName)
                .put("detail", dec.detail)
                .put("config", AetherConfig.load(this@MainActivity).toJson())
                .toString()
        }

        @JavascriptInterface
        fun getIspTuningInfo(): String {
            return IspTuner.toJson(IspTuner.detectAndRecommend(this@MainActivity))
        }

        @JavascriptInterface
        fun fetchEmergencyMirrors() {
            bgExecutor.execute {
                val useAlt = AetherConfig.load(this@MainActivity).layer3AltCdnMirror
                val res = EmergencyMirrorManager.refreshEmergencyPool(this@MainActivity, useAlt)
                emitJsEvent("emergency_mirrors_done", JSONObject(res))
            }
        }

        @JavascriptInterface
        fun connectWorkerXhttpLayer(): String {
            val cur = AetherConfig.load(this@MainActivity)
            if (!cur.layer2WorkerXhttp) {
                return org.json.JSONObject().put("ok", false).put("message", "ابتدا کلید لایه ۲ (Worker XHTTP) را فعال کنید.").toString()
            }
            if (cur.workerXhttpLink.isBlank()) {
                return org.json.JSONObject().put("ok", false).put("message", "لطفاً ابتدا لینک VLESS/Trojan کلودفلر Worker خود را وارد کنید.").toString()
            }
            val cleanEp = EndpointScanner.getWarmPool(this@MainActivity).firstOrNull() ?: "162.159.198.231:443"
            val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(cur.workerXhttpLink, cleanEp)
            val updated = cur.copy(
                activeEngine = "xray",
                customNodeLink = injected,
                selectedNodeLabel = "Worker XHTTP (${SurvivalLayersManager.extractHostOnly(cleanEp)})"
            )
            AetherConfig.save(this@MainActivity, updated)
            VpnStateStore.appendLog("[Layer-2] جایگذاری خودکار IP تمیز (${SurvivalLayersManager.extractHostOnly(cleanEp)}) روی نود شخصی کلودفلر انجام شد.")
            runOnUiThread {
                val action = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                    ZirgozarVpnService.ACTION_RECONNECT
                } else {
                    ZirgozarVpnService.ACTION_START
                }
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { this.action = action }
                )
            }
            return org.json.JSONObject()
                .put("ok", true)
                .put("cleanIp", SurvivalLayersManager.extractHostOnly(cleanEp))
                .put("config", updated.toJson())
                .toString()
        }

        @JavascriptInterface
        fun connectTorSurvivalLayer(): String {
            val cur = AetherConfig.load(this@MainActivity)
            if (!cur.layer4TorPtSurvival) {
                return org.json.JSONObject().put("ok", false).put("message", "ابتدا کلید لایه ۴ (Tor WebTunnel/Snowflake) را فعال کنید.").toString()
            }
            val updated = cur.copy(
                activeEngine = "aether",
                psiphon = "off",
                tor = "only",
                selectedNodeLabel = "Tor Survival (Snowflake/WebTunnel)"
            )
            AetherConfig.save(this@MainActivity, updated)
            VpnStateStore.appendLog("[Layer-4] فعال‌سازی خط آخر بقا: Tor Snowflake/WebTunnel با liblyrebird.so...")
            runOnUiThread {
                val action = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                    ZirgozarVpnService.ACTION_RECONNECT
                } else {
                    ZirgozarVpnService.ACTION_START
                }
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { this.action = action }
                )
            }
            return org.json.JSONObject()
                .put("ok", true)
                .put("config", updated.toJson())
                .toString()
        }

        @JavascriptInterface
        fun stopAutoRescue() {
            autoRescueRunning.set(false)
            emitJsEvent("auto_rescue_done", JSONObject().put("ok", false).put("stopped", true).put("message", "جستجوی خودکار متوقف شد."))
        }

        @JavascriptInterface
        fun connectAutoRescueOption(optionId: String): String {
            val cand = autoRescueOptions[optionId]
                ?: return JSONObject().put("ok", false).put("message", "این روش دیگر در لیست موجود نیست؛ دوباره تست بگیرید.").toString()
            autoRescueRunning.set(false)
            return try {
                cand.apply()
                VpnStateStore.appendLog("[Auto-Rescue] انتخاب کاربر: اتصال به ${cand.title} (${cand.detail})...")
                runOnUiThread {
                    val act = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                        ZirgozarVpnService.ACTION_RECONNECT
                    } else {
                        ZirgozarVpnService.ACTION_START
                    }
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { action = act }
                    )
                }
                JSONObject()
                    .put("ok", true)
                    .put("title", cand.title)
                    .put("detail", cand.detail)
                    .put("config", AetherConfig.load(this@MainActivity).toJson())
                    .put("message", "✅ در حال اتصال به ${cand.title} (${cand.detail})...")
                    .toString()
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("message", "خطا در اتصال: ${t.message ?: "نامشخص"}").toString()
            }
        }

        @JavascriptInterface
        fun startAutoRescue() {
            if (!autoRescueRunning.compareAndSet(false, true)) {
                return
            }
            bgExecutor.execute {
                try {
                    autoRescueOptions.clear()
                    val cfg = AetherConfig.load(this@MainActivity)
                    val activeNodes = SubscriptionManager.loadActiveNodes(this@MainActivity)
                    val plan = mutableListOf<RescueCandidate>()

                    // 1) Top 3 subscription servers
                    val rankedNodes = activeNodes.sortedWith(
                        compareByDescending<ProxyNode> { it.pinned }
                            .thenBy { it.pingMs <= 0 }
                            .thenBy { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }
                    ).take(3)
                    rankedNodes.forEachIndexed { idx, node ->
                        val tag = if (node.pinned) "پین‌شده" else "سرور برتر ${idx + 1}"
                        plan.add(
                            RescueCandidate(
                                id = "sub_$idx",
                                title = "اشتراک ($tag)",
                                detail = node.name,
                                maxWaitSec = 10,
                                apply = { SubscriptionManager.activateNode(this@MainActivity, node.id) }
                            )
                        )
                    }

                    // Build clean Cloudflare MASQUE H2 IP pool (up to 5 unique valid IPs)
                    val cleanIps = (EndpointScanner.getWarmPool(this@MainActivity) + SurvivalLayersManager.OFFLINE_CLEAN_IPS)
                        .map { it.trim() }
                        .filter { it.contains(":") && !it.startsWith("162.159.192.") }
                        .distinct()
                        .take(5)

                    // 2) Layer 2: Personal Worker XHTTP
                    if (cfg.layer2WorkerXhttp && cfg.workerXhttpLink.isNotBlank()) {
                        val firstClean = cleanIps.firstOrNull() ?: "162.159.198.231:443"
                        val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(cfg.workerXhttpLink, firstClean)
                        plan.add(
                            RescueCandidate(
                                id = "layer2_worker",
                                title = "لایه ۲: Worker XHTTP",
                                detail = "IP تمیز ${SurvivalLayersManager.extractHostOnly(firstClean)}",
                                maxWaitSec = 11,
                                apply = {
                                    val cur = AetherConfig.load(this@MainActivity)
                                    AetherConfig.save(
                                        this@MainActivity,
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

                    // 3) Layer 1: Clean Cloudflare IPs on Aether TCP/443 (MASQUE H2, clean baseline)
                    if (cfg.layer1AetherTcpCleanIp) {
                        cleanIps.forEachIndexed { idx, ep ->
                            plan.add(
                                RescueCandidate(
                                    id = "layer1_ip_$idx",
                                    title = "لایه ۱: Aether TCP/443 (IP ${idx + 1}/${cleanIps.size})",
                                    detail = ep,
                                    maxWaitSec = 11,
                                    apply = {
                                        val cur = AetherConfig.load(this@MainActivity)
                                        AetherConfig.save(
                                            this@MainActivity,
                                            cur.copy(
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
                                                selectedNodeLabel = "Aether TCP/443 ($ep)"
                                            )
                                        )
                                    }
                                )
                            )
                        }
                    }

                    // 4a) Chained Psiphon over Aether H2 (very high success rate when H2 works!)
                    val bestPsiEdge = cleanIps.firstOrNull() ?: "162.159.198.231:443"
                    plan.add(
                        RescueCandidate(
                            id = "psiphon_chain",
                            title = "مسیر زنجیره‌ای Aether + Psiphon",
                            detail = "$bestPsiEdge → Psiphon (Auto)",
                            maxWaitSec = 28,
                            apply = {
                                val cur = AetherConfig.load(this@MainActivity)
                                AetherConfig.save(
                                    this@MainActivity,
                                    cur.copy(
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
                                        selectedNodeLabel = "Aether + Psiphon Chain (Auto-Rescue)"
                                    )
                                )
                            }
                        )
                    )

                    // 4b) Standalone Psiphon (auto mode, any region, 30s timeout)
                    plan.add(
                        RescueCandidate(
                            id = "psiphon_only",
                            title = "مسیر مستقل Psiphon",
                            detail = "Psiphon Only (Auto / بدون کلودفلر)",
                            maxWaitSec = 30,
                            apply = {
                                val cur = AetherConfig.load(this@MainActivity)
                                AetherConfig.save(
                                    this@MainActivity,
                                    cur.copy(
                                        activeEngine = "aether",
                                        psiphon = "only",
                                        psiphonMode = "auto",
                                        region = "",
                                        tor = "off",
                                        ech = false,
                                        selectedNodeLabel = "Psiphon Standalone (Auto-Rescue)"
                                    )
                                )
                            }
                        )
                    )

                    // 5) Last-Resort Layer 4: Tor
                    if (cfg.layer4TorPtSurvival) {
                        plan.add(
                            RescueCandidate(
                                id = "layer4_tor",
                                title = "لایه ۴: شبکه Tor",
                                detail = "خط آخر بقا (مسیر مستقیم/پل)",
                                maxWaitSec = 40,
                                apply = {
                                    val cur = AetherConfig.load(this@MainActivity)
                                    AetherConfig.save(
                                        this@MainActivity,
                                        cur.copy(
                                            activeEngine = "aether",
                                            psiphon = "off",
                                            tor = "only",
                                            selectedNodeLabel = "Tor Survival (Auto-Rescue)"
                                        )
                                    )
                                }
                            )
                        )
                    }

                    plan.forEach { autoRescueOptions[it.id] = it }

                    val total = plan.size
                    val workingList = mutableListOf<JSONObject>()

                    fun buildWorkingArray(): org.json.JSONArray {
                        val arr = org.json.JSONArray()
                        workingList.sortedBy { it.optInt("pingMs", 99999) }.forEach { arr.put(it) }
                        return arr
                    }

                    for ((idx, step) in plan.withIndex()) {
                        if (!autoRescueRunning.get()) break
                        step.apply()
                        emitJsEvent(
                            "auto_rescue_progress",
                            JSONObject()
                                .put("step", idx + 1)
                                .put("total", total)
                                .put("stageName", step.title)
                                .put("detail", step.detail)
                                .put("working", buildWorkingArray())
                                .put("message", "⏳ تست روش ${idx + 1} از $total: ${step.title} (${step.detail}) — پیدا شده: ${workingList.size}")
                        )
                        VpnStateStore.appendLog("[Auto-Rescue] تست روش ${idx + 1}/$total: ${step.title} — ${step.detail}")

                        runOnUiThread {
                            val act = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                                ZirgozarVpnService.ACTION_RECONNECT
                            } else {
                                ZirgozarVpnService.ACTION_START
                            }
                            ContextCompat.startForegroundService(
                                this@MainActivity,
                                Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { action = act }
                            )
                        }

                        var latencyMs = -1
                        for (sec in 1..step.maxWaitSec) {
                            if (!autoRescueRunning.get()) break
                            try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                            if (sec >= 3) {
                                val probeMs = EndpointScanner.probeSocksLatencyMs(ZirgozarVpnService.liveSocksPort, 4000)
                                if (probeMs > 0) {
                                    latencyMs = probeMs
                                    break
                                }
                            }
                        }

                        if (!autoRescueRunning.get()) break

                        if (latencyMs > 0) {
                            val item = JSONObject()
                                .put("id", step.id)
                                .put("title", step.title)
                                .put("detail", step.detail)
                                .put("pingMs", latencyMs)
                            workingList.add(item)
                            VpnStateStore.appendLog("[Auto-Rescue] ✅ تایید شد: ${step.title} (${step.detail}) — ${latencyMs}ms")
                            emitJsEvent(
                                "auto_rescue_progress",
                                JSONObject()
                                    .put("step", idx + 1)
                                    .put("total", total)
                                    .put("stageName", step.title)
                                    .put("detail", step.detail)
                                    .put("working", buildWorkingArray())
                                    .put("message", "✅ روش ${step.title} تایید شد (${latencyMs}ms) — ادامه تست برای یافتن گزینه‌های بیشتر...")
                            )
                        } else {
                            VpnStateStore.appendLog("[Auto-Rescue] ❌ ${step.title} پاسخ نداد؛ رفتن به روش بعدی...")
                        }
                    }

                    // Only emit final summary if user did not already click a working method mid-scan
                    if (autoRescueRunning.get()) {
                        // Stop temporary test tunnel so user explicitly clicks their chosen method
                        runOnUiThread {
                            try {
                                startService(Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                                    action = ZirgozarVpnService.ACTION_STOP
                                })
                            } catch (_: Throwable) {}
                        }

                        val finalArr = buildWorkingArray()
                        if (finalArr.length() > 0) {
                            emitJsEvent(
                                "auto_rescue_done",
                                JSONObject()
                                    .put("ok", true)
                                    .put("working", finalArr)
                                    .put("message", "✅ تست پایان یافت! ${finalArr.length()} روش فعال پیدا شد — روی هرکدام کلیک کنید تا وصل شود:")
                            )
                        } else {
                            emitJsEvent(
                                "auto_rescue_done",
                                JSONObject()
                                    .put("ok", false)
                                    .put("working", finalArr)
                                    .put("message", "هیچ‌کدام از $total روش در این لحظه پاسخ ندادند. اینترنت پایه گوشی را بررسی کرده و دوباره امتحان کنید.")
                            )
                        }
                    }
                } catch (t: Throwable) {
                    emitJsEvent(
                        "auto_rescue_done",
                        JSONObject().put("ok", false).put("message", "خطا در جستجوی خودکار: ${t.message ?: "نامشخص"}")
                    )
                } finally {
                    autoRescueRunning.set(false)
                }
            }
        }

        @JavascriptInterface
        fun stopAetherForge() {
            AetherConfigForge.stopForge()
            emitJsEvent("aether_forge_done", JSONObject().put("ok", false).put("stopped", true).put("message", "ساخت خودکار کانفیگ اتر متوقف شد."))
        }

        @JavascriptInterface
        fun startAetherForge() {
            // Stop active VPN first so Aether Forge measures the real underlying ISP directly
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                runOnUiThread {
                    try {
                        startService(Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                            action = ZirgozarVpnService.ACTION_STOP
                        })
                    } catch (_: Throwable) {}
                }
            }
            AetherConfigForge.startForge(
                context = this@MainActivity,
                onProgress = { obj -> emitJsEvent("aether_forge_progress", obj) },
                onDone = { obj -> emitJsEvent("aether_forge_done", obj) }
            )
        }

        @JavascriptInterface
        fun connectForgedAetherConfig(forgeId: String): String {
            val res = AetherConfigForge.getForgedResult(forgeId)
                ?: return JSONObject().put("ok", false).put("message", "این کانفیگ در حافظه موقت نیست؛ دوباره کانفیگ‌ساز را اجرا کنید.").toString()
            AetherConfigForge.stopForge()
            return try {
                AetherConfig.save(this@MainActivity, res.config)
                VpnStateStore.appendLog("[Aether-Forge] اتصال به کانفیگ انتخابی: ${res.title} (${res.endpoint}) — ${res.pingMs}ms")
                runOnUiThread {
                    val act = if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                        ZirgozarVpnService.ACTION_RECONNECT
                    } else {
                        ZirgozarVpnService.ACTION_START
                    }
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { action = act }
                    )
                }
                JSONObject()
                    .put("ok", true)
                    .put("title", res.title)
                    .put("config", res.config.toJson())
                    .put("message", "✅ در حال اتصال به ${res.title} (${res.pingMs} ms)...")
                    .toString()
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("message", "خطا در اتصال: ${t.message ?: "نامشخص"}").toString()
            }
        }

        @JavascriptInterface
        fun getWarmPoolList(): String {
            return EndpointScanner.getWarmPoolJson(this@MainActivity)
        }

        @JavascriptInterface
        fun selectWarmEndpoint(ep: String): String {
            val norm = EndpointScanner.normalizeEndpointInput(ep)
                ?: return JSONObject().put("ok", false).put("message", "فرمت IP معتبر نیست (مثال: 162.159.198.231:443)").toString()
            EndpointScanner.recordWarmEndpoint(this@MainActivity, norm)
            val cur = AetherConfig.load(this@MainActivity)
            val updated = cur.copy(activeEngine = "aether", peer = norm, selectedNodeLabel = "Aether ($norm)")
            AetherConfig.save(this@MainActivity, updated)
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                runOnUiThread {
                    ContextCompat.startForegroundService(
                        this@MainActivity,
                        Intent(this@MainActivity, ZirgozarVpnService::class.java).apply {
                            action = ZirgozarVpnService.ACTION_RECONNECT
                        }
                    )
                }
            }
            return JSONObject()
                .put("ok", true)
                .put("peer", norm)
                .put("config", updated.toJson())
                .put("pool", org.json.JSONArray(EndpointScanner.getWarmPoolJson(this@MainActivity)))
                .put("message", "اندپوینت انتخاب شد: $norm")
                .toString()
        }

        @JavascriptInterface
        fun addWarmEndpointManual(ep: String): String {
            val norm = EndpointScanner.normalizeEndpointInput(ep)
                ?: return JSONObject().put("ok", false).put("message", "فرمت IP معتبر نیست (مثال: 162.159.198.231:443)").toString()
            EndpointScanner.recordWarmEndpoint(this@MainActivity, norm)
            return JSONObject()
                .put("ok", true)
                .put("endpoint", norm)
                .put("pool", org.json.JSONArray(EndpointScanner.getWarmPoolJson(this@MainActivity)))
                .put("message", "✅ اندپوینت $norm به لیست Warm Pool اضافه شد.")
                .toString()
        }

        @JavascriptInterface
        fun removeWarmEndpoint(ep: String): String {
            EndpointScanner.removeWarmEndpoint(this@MainActivity, ep)
            return JSONObject()
                .put("ok", true)
                .put("pool", org.json.JSONArray(EndpointScanner.getWarmPoolJson(this@MainActivity)))
                .put("message", "اندپوینت از لیست حذف شد.")
                .toString()
        }

        @JavascriptInterface
        fun saveForgedAetherToSubs(forgeId: String): String {
            val res = AetherConfigForge.getForgedResult(forgeId)
                ?: return JSONObject().put("ok", false).put("message", "این کانفیگ در حافظه موقت نیست؛ دوباره کانفیگ‌ساز را اجرا کنید.").toString()
            return try {
                val label = if (res.endpoint.isNotBlank()) "${res.title} (${res.endpoint})" else res.title
                val node = SubscriptionManager.saveAetherConfigAsNode(
                    this@MainActivity,
                    res.config,
                    customTitle = label,
                    pingMs = res.pingMs
                )
                VpnStateStore.appendLog("[Aether-Forge] ✅ در لیست اشتراک‌ها ذخیره شد: ${node.name}")
                JSONObject()
                    .put("ok", true)
                    .put("nodeId", node.id)
                    .put("name", node.name)
                    .put("message", "✅ به لیست اشتراک‌ها اضافه شد: ${node.name}")
                    .toString()
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("message", "خطا در ذخیره اشتراک: ${t.message ?: "نامشخص"}").toString()
            }
        }

        @JavascriptInterface
        fun saveAutoRescueToSubs(optionId: String): String {
            val cand = autoRescueOptions[optionId]
                ?: return JSONObject().put("ok", false).put("message", "این روش دیگر در لیست موجود نیست؛ دوباره تست بگیرید.").toString()
            if (optionId.startsWith("sub_")) {
                return JSONObject().put("ok", true).put("message", "این سرور از قبل در لیست اشتراک‌ها موجود است ✅").toString()
            }
            return try {
                val cur = AetherConfig.load(this@MainActivity)
                when {
                    optionId == "layer2_worker" && cur.workerXhttpLink.isNotBlank() -> {
                        val cleanEp = EndpointScanner.getWarmPool(this@MainActivity).firstOrNull() ?: "162.159.198.231:443"
                        val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(cur.workerXhttpLink, cleanEp)
                        SubscriptionManager.importRawLinks(this@MainActivity, injected)
                        JSONObject().put("ok", true).put("message", "✅ نود Worker XHTTP به لیست اشتراک‌ها اضافه شد.").toString()
                    }
                    optionId.startsWith("layer1_ip_") -> {
                        val aCfg = cur.copy(
                            activeEngine = "aether",
                            protocol = "masque",
                            transport = "h2",
                            peer = cand.detail,
                            psiphon = "off",
                            tor = "off",
                            layer1AetherTcpCleanIp = true
                        )
                        val node = SubscriptionManager.saveAetherConfigAsNode(this@MainActivity, aCfg, "${cand.title} (${cand.detail})")
                        JSONObject().put("ok", true).put("message", "✅ به لیست اشتراک‌ها اضافه شد: ${node.name}").toString()
                    }
                    optionId == "psiphon_chain" -> {
                        val bestEp = EndpointScanner.getWarmPool(this@MainActivity).firstOrNull() ?: "162.159.198.231:443"
                        val pcCfg = cur.copy(
                            activeEngine = "aether",
                            protocol = "masque",
                            transport = "h2",
                            peer = bestEp,
                            sni = "cloudflareaccess.com",
                            fragment = false,
                            ech = false,
                            fingerprint = "chrome",
                            psiphon = "chain",
                            psiphonMode = "auto",
                            region = "",
                            tor = "off"
                        )
                        val node = SubscriptionManager.saveAetherConfigAsNode(this@MainActivity, pcCfg, "Aether + Psiphon Chain ($bestEp)")
                        JSONObject().put("ok", true).put("message", "✅ به لیست اشتراک‌ها اضافه شد: ${node.name}").toString()
                    }
                    optionId == "psiphon_only" -> {
                        val pCfg = cur.copy(activeEngine = "aether", psiphon = "only", psiphonMode = "auto", region = "", tor = "off")
                        val node = SubscriptionManager.saveAetherConfigAsNode(this@MainActivity, pCfg, "Aether + Psiphon (Auto)")
                        JSONObject().put("ok", true).put("message", "✅ به لیست اشتراک‌ها اضافه شد: ${node.name}").toString()
                    }
                    optionId == "layer4_tor" -> {
                        val tCfg = cur.copy(activeEngine = "aether", psiphon = "off", tor = "only")
                        val node = SubscriptionManager.saveAetherConfigAsNode(this@MainActivity, tCfg, "Tor Survival (Aether)")
                        JSONObject().put("ok", true).put("message", "✅ به لیست اشتراک‌ها اضافه شد: ${node.name}").toString()
                    }
                    else -> JSONObject().put("ok", false).put("message", "امکان ذخیره این روش وجود ندارد.").toString()
                }
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("message", "خطا در ذخیره: ${t.message ?: "نامشخص"}").toString()
            }
        }

        @JavascriptInterface
        fun evaluateRealQuality() {
            bgExecutor.execute {
                val res = QualityEvaluator.evaluate(ZirgozarVpnService.liveSocksPort)
                emitJsEvent("quality_eval_done", JSONObject(res))
            }
        }

        @JavascriptInterface
        fun generateWindowsSyncBundle(password: String): String {
            return try {
                if (password.isNotBlank()) {
                    BackupManager.exportEncryptedJson(this@MainActivity, password)
                } else {
                    BackupManager.exportAllJson(this@MainActivity)
                }
            } catch (_: Throwable) {
                ""
            }
        }

        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Zirgozar", text))
                } catch (_: Throwable) {}
            }
        }

        @JavascriptInterface
        fun clearAllNodes(): Boolean {
            SubscriptionManager.clearAllNodes(this@MainActivity)
            return true
        }

        @JavascriptInterface
        fun pingAllNodesAsync() {
            bgExecutor.execute {
                val okCount = SubscriptionManager.pingAllNodes(applicationContext)
                emitJsEvent("ping_all_done", JSONObject().put("okCount", okCount))
            }
        }

        @JavascriptInterface
        fun selectFastestNodeAsync() {
            bgExecutor.execute {
                val best = SubscriptionManager.selectFastestNode(applicationContext)
                val obj = JSONObject().apply {
                    put("found", best != null)
                    if (best != null) put("node", best.toJson())
                }
                emitJsEvent("fastest_done", obj)
            }
        }

        @JavascriptInterface
        fun activateNode(nodeId: String): String {
            val node = SubscriptionManager.activateNode(this@MainActivity, nodeId) ?: return ""
            return node.toJson().toString()
        }

        // --- Per-App Split Tunneling ---
        @JavascriptInterface
        fun getInstalledAppsAsync(includeSystem: Boolean) {
            bgExecutor.execute {
                val json = SplitTunnelManager.getInstalledAppsJson(applicationContext, includeSystem)
                emitJsEvent("apps_loaded", JSONObject(json))
            }
        }

        @JavascriptInterface
        fun setSplitTunnelMode(mode: String): Boolean {
            SplitTunnelManager.setMode(this@MainActivity, mode)
            return true
        }

        @JavascriptInterface
        fun toggleSplitApp(pkg: String, selected: Boolean): Int =
            SplitTunnelManager.togglePackage(this@MainActivity, pkg, selected)

        @JavascriptInterface
        fun autoSelectIranianApps(): Int = SplitTunnelManager.autoSelectIranianApps(this@MainActivity)

        @JavascriptInterface
        fun clearSplitSelection(): Boolean {
            SplitTunnelManager.clearSelection(this@MainActivity)
            return true
        }

        // --- Async Real Ping ---
        @JavascriptInterface
        fun measurePingAsync() {
            bgExecutor.execute {
                val ms = try {
                    val t0 = SystemClock.elapsedRealtime()
                    val conn = if (VpnStateStore.status == "CONNECTED") {
                        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", ZirgozarVpnService.XRAY_SOCKS_PORT))
                        URL("https://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection
                    } else {
                        URL("https://www.gstatic.com/generate_204").openConnection() as HttpURLConnection
                    }
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    conn.requestMethod = "GET"
                    val code = conn.responseCode
                    conn.disconnect()
                    val elapsed = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
                    if (code in 200..299) { VpnStateStore.lastPingMs = elapsed; elapsed } else -1
                } catch (_: Throwable) { -1 }
                emitJsEvent("ping_done", JSONObject().put("ms", ms))
            }
        }

        // --- Endpoint Scan ---
        @JavascriptInterface
        fun startEndpointScan(draftJson: String) {
            if (VpnStateStore.status == "CONNECTED" || VpnStateStore.status == "CONNECTING") {
                startService(Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { action = ZirgozarVpnService.ACTION_STOP })
            }
            EndpointScanner.startScan(this@MainActivity, draftJson)
        }

        @JavascriptInterface
        fun cancelEndpointScan() = EndpointScanner.cancelScan()

        @JavascriptInterface
        fun getEndpointScanStatus(): String = EndpointScanner.getStatusJson()

        // --- Traffic Management ---
        @JavascriptInterface
        fun getTrafficSettings(): String = TrafficManager.load(this@MainActivity).toJson().toString()

        @JavascriptInterface
        fun saveTrafficSettings(jsonStr: String): Boolean {
            return try {
                val j = JSONObject(jsonStr)
                fun strList(key: String): List<String> {
                    val arr = j.optJSONArray(key) ?: return emptyList()
                    return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                }
                val rulesArr = j.optJSONArray("shuntRules") ?: JSONArray()
                val rules = (0 until rulesArr.length()).mapNotNull { idx -> rulesArr.optJSONObject(idx)?.let { ShuntRule.fromJson(it) } }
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
            } catch (_: Throwable) { false }
        }

        @JavascriptInterface
        fun getGeoStatus(): String = TrafficManager.getGeoStatusJson(this@MainActivity)

        @JavascriptInterface
        fun updateGeoFilesAsync(sourceId: String) {
            bgExecutor.execute {
                val (ok, msg) = TrafficManager.updateGeoFiles(applicationContext, sourceId)
                emitJsEvent("geo_updated", JSONObject().put("ok", ok).put("message", msg))
            }
        }

        // --- Core Manager ---
        @JavascriptInterface
        fun getCoresStatus(): String = CoreManager.getCoresStatusJson(this@MainActivity)

        @JavascriptInterface
        fun updateCoreAsync(coreId: String) {
            bgExecutor.execute {
                val (ok, msg) = CoreManager.updateCoreFromGithub(applicationContext, coreId)
                emitJsEvent("core_updated", JSONObject().put("coreId", coreId).put("ok", ok).put("message", msg))
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String = AppUpdater.getCurrentVersionName(this@MainActivity)

        @JavascriptInterface
        fun checkAppUpdateAsync() {
            bgExecutor.execute {
                val res = AppUpdater.checkLatestRelease(applicationContext)
                emitJsEvent("app_update_checked", res)
            }
        }

        @JavascriptInterface
        fun installAppUpdateAsync(apkUrl: String) {
            bgExecutor.execute {
                val (ok, msg) = AppUpdater.downloadAndInstallApk(applicationContext, apkUrl) { pct, dl, total ->
                    emitJsEvent("app_update_progress", JSONObject().apply {
                        put("percent", pct)
                        put("downloaded", dl)
                        put("total", total)
                    })
                }
                emitJsEvent("app_update_install", JSONObject().put("ok", ok).put("message", msg))
            }
        }

        @JavascriptInterface
        fun getUsageAnalytics(): String = UsageStatsManager.getAnalyticsJson(this@MainActivity)

        @JavascriptInterface
        fun clearUsageAnalytics(): Boolean {
            UsageStatsManager.clearStats(this@MainActivity)
            return true
        }

        @JavascriptInterface
        fun getNetworkProfilesStatus(): String = NetworkProfileManager.getStatusJson(this@MainActivity)

        @JavascriptInterface
        fun setAutoNetworkSwitch(enabled: Boolean): Boolean {
            NetworkProfileManager.setAutoSwitchEnabled(this@MainActivity, enabled)
            return true
        }

        @JavascriptInterface
        fun saveCurrentToNetworkProfile(netType: String): Boolean {
            NetworkProfileManager.saveProfileForNetwork(this@MainActivity, netType, AetherConfig.load(this@MainActivity))
            return true
        }

        @JavascriptInterface
        fun exportBackup() {
            pendingBackupPassword = ""
            runOnUiThread {
                backupExportLauncher.launch("zirgozar-mobile-backup.json")
            }
        }

        @JavascriptInterface
        fun exportBackupWithPassword(password: String) {
            pendingBackupPassword = password
            runOnUiThread {
                val fname = if (password.isNotBlank()) "zirgozar-backup-encrypted.zbak.json" else "zirgozar-mobile-backup.json"
                backupExportLauncher.launch(fname)
            }
        }

        @JavascriptInterface
        fun decryptAndImportBackup(password: String) {
            val raw = pendingEncryptedBackupJson
            if (raw.isBlank()) {
                emitJsEvent("toast", JSONObject().put("message", "فایل بکاپ رمزگذاری‌شده‌ای در حافظه نیست."))
                return
            }
            bgExecutor.execute {
                val (ok, msg) = BackupManager.importEncryptedJson(applicationContext, raw, password)
                if (ok) pendingEncryptedBackupJson = ""
                emitJsEvent("config_updated", JSONObject().put("message", msg))
                if (ok) emitJsEvent("subs_updated", JSONObject().put("ok", true).put("message", ""))
            }
        }

        @JavascriptInterface
        fun pingSingleNodeAsync(nodeId: String) {
            bgExecutor.execute {
                val ms = SubscriptionManager.pingSingleNode(applicationContext, nodeId)
                emitJsEvent("single_ping_done", JSONObject().put("nodeId", nodeId).put("ms", ms))
            }
        }

        @JavascriptInterface
        fun runLeakTestAsync() {
            bgExecutor.execute {
                val res = LeakChecker.runCheck(applicationContext)
                emitJsEvent("leak_test_done", res)
            }
        }

        @JavascriptInterface
        fun fetchPatternihaFreeAsync() {
            bgExecutor.execute {
                SubscriptionManager.ensureDefaultFreeSubs(applicationContext)
                val (ok, msg) = SubscriptionManager.refreshSubscription(applicationContext, SubscriptionManager.PATTERNIHA_SUB_ID)
                if (ok) {
                    val best = SubscriptionManager.selectFastestNode(applicationContext)
                    emitJsEvent("patterniha_ready", JSONObject().apply {
                        put("ok", true)
                        put("message", if (best != null) "اکانت رایگان پترنیها آماده شد: ${best.name} (${best.pingMs} ms)" else msg)
                    })
                } else {
                    emitJsEvent("patterniha_ready", JSONObject().put("ok", false).put("message", msg))
                }
            }
        }

        // --- Connection ---
        @JavascriptInterface
        fun toggleConnection() {
            runOnUiThread { toggleVpnInternal() }
        }

        @JavascriptInterface
        fun pauseResumeVpn() {
            runOnUiThread {
                if (VpnStateStore.status != "CONNECTED") return@runOnUiThread
                val act = if (VpnStateStore.isPaused) ZirgozarVpnService.ACTION_RESUME else ZirgozarVpnService.ACTION_PAUSE
                startService(Intent(this@MainActivity, ZirgozarVpnService::class.java).apply { action = act })
            }
        }

        @JavascriptInterface
        fun testGeoRoute(query: String): String = TrafficManager.testDomainRoute(this@MainActivity, query)

        @JavascriptInterface
        fun getLiveConnections(): String = VpnStateStore.getLiveConnectionsJson()

        @JavascriptInterface
        fun quickRouteDomain(host: String, action: String): Boolean {
            val clean = host.trim()
            if (clean.isEmpty()) return false
            val cur = TrafficManager.load(this@MainActivity)
            val updated = when (action) {
                "direct" -> cur.copy(directDomains = (cur.directDomains + "domain:$clean").distinct())
                "block", "proxy" -> {
                    val rule = ShuntRule("sr_" + System.currentTimeMillis(), "مسیر سریع: $clean", action, listOf("domain:$clean"), emptyList())
                    cur.copy(shuntRules = cur.shuntRules + rule)
                }
                else -> cur
            }
            TrafficManager.save(this@MainActivity, updated)
            return true
        }

        @JavascriptInterface
        fun realDelaySiftAsync() {
            bgExecutor.execute {
                val (okCount, best) = SubscriptionManager.realDelaySift(applicationContext)
                emitJsEvent("sift_done", JSONObject().apply {
                    put("okCount", okCount)
                    if (best != null) put("bestName", best.name)
                    if (best != null) put("bestPing", best.pingMs)
                })
            }
        }

        @JavascriptInterface
        fun runSpeedBenchmarkAsync() {
            bgExecutor.execute {
                val res = SubscriptionManager.runSpeedBenchmark()
                emitJsEvent("speed_done", res)
            }
        }

        @JavascriptInterface
        fun checkAiUnlockAsync() {
            bgExecutor.execute {
                val res = AiUnlockChecker.runCheck()
                emitJsEvent("ai_unlock_done", res)
            }
        }

        @JavascriptInterface
        fun openTelegramProxy() {
            runOnUiThread {
                val tgUri = Uri.parse("tg://socks?server=127.0.0.1&port=${ZirgozarVpnService.XRAY_SOCKS_PORT}")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, tgUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {
                    Toast.makeText(this@MainActivity, "اپلیکیشن تلگرام نصب نیست یا از لینک tg:// پشتیبانی نمی‌کند. (پورت محلی: 127.0.0.1:${ZirgozarVpnService.XRAY_SOCKS_PORT})", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun applyAiModePreset(): String {
            val cur = AetherConfig.load(this@MainActivity)
            val aiCfg = cur.copy(
                activeEngine = "aether",
                protocol = "masque",
                transport = "h2",
                sni = "chatgpt.com",
                psiphon = "chain",
                psiphonMode = "direct",
                region = if (cur.region in listOf("DE", "NL", "US", "GB", "AT")) cur.region else "DE",
                aiMode = true,
                perfProfile = "low"
            )
            AetherConfig.save(this@MainActivity, aiCfg)
            return aiCfg.toJson()
        }

        @JavascriptInterface
        fun runIspAutoTunerAsync() {
            bgExecutor.execute {
                val net = NetworkProfileManager.getCurrentNetworkType(applicationContext)
                val cur = AetherConfig.load(applicationContext)
                val tuned = if (net == "mobile") {
                    cur.copy(activeEngine = "aether", protocol = "masque", transport = "h2", fragment = true, noize = "firewall", psiphon = "chain", psiphonMode = "direct", perfProfile = "low")
                } else {
                    cur.copy(activeEngine = "aether", protocol = "masque", transport = "h2", fragment = false, noize = "firewall", psiphon = "chain", psiphonMode = "direct", perfProfile = "low")
                }
                AetherConfig.save(applicationContext, tuned)
                val label = if (net == "mobile") "دیتای موبایل (MASQUE H2 + Fragment + Psiphon)" else "شبکه Wi-Fi (MASQUE H2 + Psiphon)"
                emitJsEvent("config_updated", JSONObject().put("message", "دستیار هوشمند تنظیمات بهینه برای $label را اعمال کرد!"))
            }
        }

        @JavascriptInterface
        fun clearCache(): Boolean {
            return try {
                File(filesDir, "aether_state").listFiles()?.forEach { f ->
                    if (f.name.contains("lastconn")) f.delete()
                    if (f.name.contains("psiphon")) f.deleteRecursively()
                }
                VpnStateStore.appendLog("[Zirgozar] کش آخرین درگاه‌های سالم پاک شد.")
                true
            } catch (_: Throwable) { false }
        }

        @JavascriptInterface
        fun getStatus(lastLogVer: Long): String {
            val uptimeSec = if (VpnStateStore.connectedAtMs > 0L) {
                ((System.currentTimeMillis() - VpnStateStore.connectedAtMs) / 1000L).coerceAtLeast(0L)
            } else 0L
            val curLogVer = VpnStateStore.getLogVersion()
            return JSONObject().apply {
                put("status", VpnStateStore.status)
                put("message", VpnStateStore.statusMessage)
                put("rxBytes", VpnStateStore.rxBytes)
                put("txBytes", VpnStateStore.txBytes)
                put("rxSpeedBps", VpnStateStore.rxSpeedBps)
                put("txSpeedBps", VpnStateStore.txSpeedBps)
                put("uptimeSec", uptimeSec)
                put("lastPingMs", VpnStateStore.lastPingMs)
                put("lanProxyInfo", VpnStateStore.lanProxyInfo)
                put("exitIpInfo", VpnStateStore.exitIpInfo)
                put("isPaused", VpnStateStore.isPaused)
                put("isProxyOnly", VpnStateStore.isProxyOnly)
                put("logVer", curLogVer)
                if (curLogVer != lastLogVer) {
                    put("logs", VpnStateStore.getLogsText())
                }
            }.toString()
        }
    }
}
