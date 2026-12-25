package ir.zirgozar.aether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZirgozarUnitTest {

    @Test
    fun testSingBoxInputDetection() {
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("hy2://pass@1.2.3.4:443?sni=example.com"))
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("tuic://uuid:pass@1.2.3.4:443"))
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("anytls://secret@1.2.3.4:443?sni=cloudflare.com"))
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("shadowtls://secret@1.2.3.4:443?version=3&sni=cloudflare.com"))
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("wireguard://privkey@1.2.3.4:51820"))
        assertTrue(SingBoxConfigBuilder.isSingBoxInput("{\"outbounds\":[{\"type\":\"direct\"}]}"))
        assertFalse(SingBoxConfigBuilder.isSingBoxInput("vless://uuid@1.2.3.4:443"))
    }

    @Test
    fun testSingBoxJsonInboundInjection() {
        val raw = "{\"outbounds\":[{\"type\":\"direct\",\"tag\":\"direct\"}]}"
        val built = SingBoxConfigBuilder.buildConfig(raw, 10829)
        assertNotNull(built)
        assertTrue(built!!.contains("\"listen_port\": 10829"))
        assertTrue(built.contains("\"socks-in\""))
    }

    @Test
    fun testBackupEncryptedDetection() {
        assertTrue(BackupManager.isEncryptedBackup("{\"app\":\"ZirgozarEncryptedBackup\",\"cipher\":\"AES-256-GCM\"}"))
        assertFalse(BackupManager.isEncryptedBackup("{\"app\":\"ZirgozarMobile\",\"version\":11}"))
        assertFalse(BackupManager.isEncryptedBackup("not-json"))
    }

    @Test
    fun testAetherConfigJsonRoundTrip() {
        val original = AetherConfig(
            activeEngine = "aether",
            sni = "cloudflare.com",
            ultraEcoAuto = true,
            ghostDetector = true,
            zeroTraceDisconnect = true,
            dailyDataCapMb = 2048
        )
        val json = original.toJson()
        val parsed = AetherConfig.fromJson(json)
        assertEquals("aether", parsed.activeEngine)
        assertEquals("cloudflare.com", parsed.sni)
        assertEquals(true, parsed.ultraEcoAuto)
        assertEquals(true, parsed.ghostDetector)
        assertEquals(true, parsed.zeroTraceDisconnect)
        assertEquals(2048, parsed.dailyDataCapMb)
    }

    @Test
    fun testShuntRuleJsonRoundTrip() {
        val rule = ShuntRule(
            id = "test_rule",
            remarks = "Test Block",
            action = "block",
            domains = listOf("ads.example.com"),
            ips = listOf("1.2.3.4")
        )
        val restored = ShuntRule.fromJson(rule.toJson())
        assertEquals(rule.id, restored.id)
        assertEquals(rule.remarks, restored.remarks)
        assertEquals(rule.action, restored.action)
        assertEquals(rule.domains, restored.domains)
        assertEquals(rule.ips, restored.ips)
    }

    @Test
    fun testAppUpdaterAbiSelection() {
        val assets = org.json.JSONArray()
            .put(org.json.JSONObject().put("name", "Zirgozar-Mobile-armeabi-v7a.apk").put("browser_download_url", "https://example.com/v7.apk"))
            .put(org.json.JSONObject().put("name", "Zirgozar-Mobile-arm64-v8a.apk").put("browser_download_url", "https://example.com/arm64.apk"))
            .put(org.json.JSONObject().put("name", "Zirgozar-Mobile-universal.apk").put("browser_download_url", "https://example.com/uni.apk"))

        assertEquals("https://example.com/arm64.apk", AppUpdater.pickBestApkUrl(assets, arrayOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("https://example.com/v7.apk", AppUpdater.pickBestApkUrl(assets, arrayOf("armeabi-v7a")))
        assertEquals("https://example.com/uni.apk", AppUpdater.pickBestApkUrl(assets, arrayOf("x86_64")))
    }

    @Test
    fun testTunnelConfigFactoryPureModeAndGoEnv() {
        val eco = TunnelConfigFactory.buildGoMemEnv(true)
        assertEquals("1", eco["GOMAXPROCS"])
        assertEquals("24MiB", eco["GOMEMLIMIT"])
        assertEquals("20", eco["GOGC"])

        val normal = TunnelConfigFactory.buildGoMemEnv(false)
        assertEquals("2", normal["GOMAXPROCS"])
        assertEquals("32MiB", normal["GOMEMLIMIT"])
        assertEquals("40", normal["GOGC"])

        val pureAether = AetherConfig(activeEngine = "aether", pureSingleCore = true, chainMode = "none", allowLan = false)
        assertTrue(TunnelConfigFactory.canUsePureSingleCore(pureAether))

        val lanAether = pureAether.copy(allowLan = true)
        assertFalse(TunnelConfigFactory.canUsePureSingleCore(lanAether))

        val yaml = TunnelConfigFactory.buildHevTunnelYaml(10818, true)
        assertTrue(yaml.contains("port: 10818"))
        assertTrue(yaml.contains("task-stack-size: 24576"))
        assertTrue(yaml.contains("udp-read-write-timeout: 25000"))
        assertTrue(yaml.contains("ipv6: 'fdfe:dcba:9876::1'"))
    }

    @Test
    fun testAetherConfigUiModeAndPureModeRoundTrip() {
        val cfg = AetherConfig(pureSingleCore = true, uiMode = "simple", appLang = "en")
        val restored = AetherConfig.fromJson(cfg.toJson())
        assertTrue(restored.pureSingleCore)
        assertEquals("simple", restored.uiMode)
        assertEquals("en", restored.appLang)
    }

    @Test
    fun testIspTunerProfiles() {
        val mci = IspTuner.profileForOperatorName("IR-MCI")
        assertEquals("mci", mci.ispKey)
        assertEquals("10-30", mci.fragmentLength)

        val irancell = IspTuner.profileForOperatorName("MTN Irancell")
        assertEquals("irancell", irancell.ispKey)
        assertEquals("20-50", irancell.fragmentLength)

        val shatel = IspTuner.profileForOperatorName("Shatel Mobile")
        assertEquals("shatel", shatel.ispKey)
        assertEquals(1320, shatel.mtu)
    }

    @Test
    fun testV13ConfigFieldsRoundTrip() {
        val cfg = AetherConfig(smartWaterfall = true, ispAutoTune = false, uiMode = "simple", appLang = "en")
        val restored = AetherConfig.fromJson(cfg.toJson())
        assertTrue(restored.smartWaterfall)
        assertFalse(restored.ispAutoTune)
        assertEquals("simple", restored.uiMode)
        assertEquals("en", restored.appLang)
    }

    @Test
    fun testSurvivalWorkerCleanIpInjection() {
        val raw = "vless://11111111-2222-3333-4444-555555555555@my-node.workers.dev:443?type=xhttp&security=tls&path=/ws#MyNode"
        val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(raw, "188.114.96.1:443")
        assertTrue(injected.contains("@188.114.96.1:443?"))
        assertTrue(injected.contains("sni=my-node.workers.dev"))
        assertTrue(injected.contains("host=my-node.workers.dev"))
        assertTrue(injected.contains("type=xhttp"))
    }

    @Test
    fun testFourSurvivalLayersConfigRoundTrip() {
        val cfg = AetherConfig(
            layer1AetherTcpCleanIp = false,
            layer2WorkerXhttp = true,
            workerXhttpLink = "vless://id@test.workers.dev:443?type=xhttp",
            layer3AltCdnMirror = false,
            layer4TorPtSurvival = true
        )
        val restored = AetherConfig.fromJson(cfg.toJson())
        assertFalse(restored.layer1AetherTcpCleanIp)
        assertTrue(restored.layer2WorkerXhttp)
        assertEquals("vless://id@test.workers.dev:443?type=xhttp", restored.workerXhttpLink)
        assertFalse(restored.layer3AltCdnMirror)
        assertTrue(restored.layer4TorPtSurvival)
    }

    @Test
    fun testWarmPoolNormalizationAndSafety() {
        assertEquals("162.159.198.231:443", EndpointScanner.normalizeEndpointInput("162.159.198.231"))
        assertEquals("162.159.198.175:443", EndpointScanner.normalizeEndpointInput(" 162.159.198.175:443 "))
        assertNull(EndpointScanner.normalizeEndpointInput("127.0.0.1:443"))
        assertNull(EndpointScanner.normalizeEndpointInput("not an ip"))
    }

    @Test
    fun testOfflineCleanIpsExcludeWireGuardOnlyRange() {
        assertTrue(SurvivalLayersManager.OFFLINE_CLEAN_IPS.size >= 5)
        assertTrue(SurvivalLayersManager.OFFLINE_CLEAN_IPS.none { it.startsWith("162.159.192.") })
    }

    @Test
    fun testIspWinnerCachePrioritization() {
        val items = listOf("a", "b", "c", "d")
        assertEquals(listOf("c", "a", "b", "d"), IspWinnerCache.prioritizeByWinner(items, "c") { it })
        assertEquals(items, IspWinnerCache.prioritizeByWinner(items, "missing") { it })
        assertEquals(items, IspWinnerCache.prioritizeByWinner(items, null) { it })
    }

    @Test
    fun testPreFlightTcpRejectsInvalidInput() {
        assertEquals(-1, EndpointScanner.preFlightTcpCheck("invalid-no-port", 200))
        assertEquals(-1, EndpointScanner.preFlightTcpCheck(":443", 200))
    }

    @Test
    fun testSeparateWgUdpPoolAndParser() {
        assertTrue(SurvivalLayersManager.OFFLINE_WG_UDP_ENDPOINTS.all { SurvivalLayersManager.isWireGuardRange(it) })
        assertTrue(SurvivalLayersManager.OFFLINE_CLEAN_IPS.none { SurvivalLayersManager.isWireGuardRange(it) })
        assertEquals("162.159.192.11:894", EndpointScanner.normalizeWgEndpointInput("162.159.192.11"))
        assertEquals("162.159.198.231" to 443, EndpointScanner.parseHostPort("162.159.198.231:443"))
    }

    @Test
    fun testWarpAccountTomlPublicStatusHidesSecrets() {
        val sample = """
            device_id = "abc-123"
            private_key = "SUPER_SECRET_PRIVATE_KEY_VALUE"
            ipv4 = "172.16.0.2"
        """.trimIndent()
        val pub = WarpAccountManager.parseTomlPublicStatus(sample)
        assertEquals("abc-123", pub.optString("device_id"))
        assertEquals("172.16.0.2", pub.optString("ipv4"))
        assertFalse(pub.toString().contains("SUPER_SECRET"))
    }

    @Test
    fun testWarpStandardWgConfBuilder() {
        val valid = """
            private_key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAA"
            peer_public_key = "BBBBBBBBBBBBBBBBBBBBBBBBBBBB"
            ipv4 = "172.16.0.2"
            reserved = [12, 34, 56]
        """.trimIndent()
        val conf = WarpAccountManager.buildStandardWgConfFromToml(valid, "162.159.192.11:894")
        assertNotNull(conf)
        assertTrue(conf!!.contains("[Interface]") && conf.contains("Endpoint = 162.159.192.11:894"))
        assertNull(WarpAccountManager.buildStandardWgConfFromToml("ipv4 = \"172.16.0.2\""))
    }

    @Test
    fun testDynamicConcurrencyTiers() {
        assertEquals(5 to 4, WarpAccountManager.computeConcurrencyTier(8192L, 8))
        assertEquals(4 to 3, WarpAccountManager.computeConcurrencyTier(4096L, 4))
        assertEquals(2 to 2, WarpAccountManager.computeConcurrencyTier(2048L, 4))
    }

    @Test
    fun testAetherConfigRespectsExplicitH3() {
        val cfg = AetherConfig(protocol = "masque", transport = "h3", layer1AetherTcpCleanIp = true)
        val cmd = cfg.buildAetherCommand(java.io.File("/tmp/aether"), java.io.File("/tmp"), 10818)
        assertTrue(cmd.contains("--h3"))
        assertFalse(cmd.contains("--h2"))
    }

    @Test
    fun testWarpMatrixCoversAllModesAndSeparatesTcpUdp() {
        val recipes = AetherConfigForge.buildMatrixRecipesPure(
            base = AetherConfig(ech = true, fingerprint = "firefox"),
            ispDisplayName = "MCI",
            cachedWinnerId = "forge_wg_over_masque_h2",
            hasPsiphon = true,
            reachableCleanIps = listOf("162.159.198.231:443", "162.159.192.11:2408", "162.159.198.175:443"),
            wgUdpEndpoints = listOf("162.159.192.11:894", "162.159.192.11:2408", "162.159.192.1:500", "162.159.198.231:443")
        )
        // Cached ISP winner must be promoted to index 0
        assertEquals("forge_wg_over_masque_h2", recipes.first().id)

        val ids = recipes.map { it.id }.toSet()
        assertTrue(ids.contains("forge_h2_clean_0"))
        assertTrue(ids.contains("forge_h2_frag"))
        assertTrue(ids.contains("forge_wg_over_masque_h2"))
        assertTrue(ids.contains("forge_wg_over_masque_h3"))
        assertTrue(ids.contains("forge_mim_h2"))
        assertTrue(ids.contains("forge_h3_0"))
        assertTrue(ids.contains("forge_wg_udp_0"))
        assertTrue(ids.contains("forge_wg_udp_1"))
        assertTrue(ids.contains("forge_wg_udp_bal"))
        assertTrue(ids.contains("forge_h2_autoscan"))
        assertTrue(ids.contains("forge_aether_psiphon_chain"))
        assertTrue(ids.contains("forge_psiphon_only"))
        assertTrue(ids.contains("forge_aether_tor_chain"))
        assertTrue(ids.contains("forge_tor_only"))

        // Clean baseline: ECH must be disabled and TCP/UDP pools strictly separated
        for (r in recipes) {
            assertFalse(r.config.ech)
            if (r.config.protocol == "wg") {
                assertTrue(SurvivalLayersManager.isWireGuardRange(r.config.peer))
            } else if (r.config.peer.isNotBlank()) {
                assertFalse(SurvivalLayersManager.isWireGuardRange(r.config.peer))
            }
        }
    }

    @Test
    fun testZeroPortCollisionBetweenForgeRescueAndWarpAccount() {
        val forgeAll = AetherConfigForge.SLOT_PORTS.flatMap { listOf(it, it + 2) }.toSet()
        val rescueAll = AutoRescueEngine.RESCUE_PORTS.flatMap { listOf(it, it + 2) }.toSet()
        val warpAccountPorts = setOf(10871, 10873, 10875)
        assertTrue(forgeAll.intersect(rescueAll).isEmpty())
        assertTrue(forgeAll.intersect(warpAccountPorts).isEmpty())
        assertTrue(rescueAll.intersect(warpAccountPorts).isEmpty())
    }

    @Test
    fun testCoreManagerElfAndSha256Verification() {
        assertTrue(CoreManager.isValidElfHeader(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2)))
        assertFalse(CoreManager.isValidElfHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        val dgst = "MD5= 1234\nSHA2-256= aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n"
        assertEquals(
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            CoreManager.extractSha256FromText(dgst, "Xray-android-arm64-v8a.zip")
        )
    }

    @Test
    fun testXrayFlatAndLegacySocksOutbound() {
        assertEquals(26, TrafficManager.parseXrayMajorVersion("Xray 26.12.22 (Xray, Penetrates Everything.)"))
        assertEquals(25, TrafficManager.parseXrayMajorVersion("Xray 25.3.6 (Xray)"))
        assertNull(TrafficManager.parseXrayMajorVersion("unknown output"))

        val flat = TrafficManager.buildSocksOutboundJson(10818, flatSettings = true, tag = "proxy")
        val flatSettings = flat.getJSONObject("settings")
        assertEquals("proxy", flat.getString("tag"))
        assertEquals("socks", flat.getString("protocol"))
        assertEquals("127.0.0.1", flatSettings.getString("address"))
        assertEquals(10818, flatSettings.getInt("port"))
        assertFalse(flatSettings.has("servers"))

        val legacy = TrafficManager.buildSocksOutboundJson(10818, flatSettings = false, tag = "aether-entry")
        val servers = legacy.getJSONObject("settings").getJSONArray("servers")
        assertEquals("aether-entry", legacy.getString("tag"))
        assertEquals("127.0.0.1", servers.getJSONObject(0).getString("address"))
        assertEquals(10818, servers.getJSONObject(0).getInt("port"))
    }

    @Test
    fun testPureSingleCoreAcceptsOffChainMode() {
        val cfg = AetherConfig(activeEngine = "aether", pureSingleCore = true, chainMode = "off", allowLan = false)
        assertTrue(TunnelConfigFactory.canUsePureSingleCore(cfg))
    }

    @Test
    fun testAetherConfigSanitizesInvalidScanMode() {
        val cfg = AetherConfig(scan = "fast")
        val cmd = cfg.buildAetherCommand(java.io.File("/tmp/aether"), java.io.File("/tmp"), 10818)
        val idx = cmd.indexOf("--scan")
        assertTrue(idx >= 0 && cmd[idx + 1] == "balanced")
    }

    @Test
    fun testCoreManagerVersionTokenExtraction() {
        assertEquals("1.11.4", CoreManager.extractVersionToken("sing-box version 1.11.4"))
        assertEquals("v2.5.0", CoreManager.extractVersionToken("Aether v2.5.0"))
        assertEquals("26.12.22", CoreManager.extractVersionToken("Xray 26.12.22 (Xray, Penetrates Everything.)"))
        assertNull(CoreManager.extractVersionToken("version unknown"))
    }

    @Test
    fun testFullAetherTournamentCoversAllFiveProtocolsAndModes() {
        val recipes = AetherConfigForge.buildFullTournamentRecipesPure(
            base = AetherConfig(),
            ispDisplayName = "Wi-Fi",
            cachedWinnerId = null,
            hasPsiphon = true,
            reachableCleanIps = listOf("162.159.198.231:443"),
            wgUdpEndpoints = listOf("162.159.192.11:894", "162.159.192.11:2408", "162.159.192.1:500")
        )
        val protos = recipes.map { it.config.protocol }.toSet()
        assertTrue(protos.containsAll(setOf("masque", "wg", "wg-over-masque", "gool", "mim")))
        val psiModes = recipes.map { it.config.psiphon }.toSet()
        assertTrue(psiModes.containsAll(setOf("off", "chain", "reverse", "only")))
        val torModes = recipes.map { it.config.tor }.toSet()
        assertTrue(torModes.containsAll(setOf("off", "chain", "reverse", "only")))

        val liveScans = recipes.filter { it.autoScan }
        val liveScanProtos = liveScans.map { it.config.protocol }.toSet()
        assertTrue(liveScanProtos.containsAll(setOf("masque", "wg", "wg-over-masque", "gool", "mim")))
        assertTrue(liveScans.any { it.config.protocol == "masque" && it.config.transport == "h2" })
        assertTrue(liveScans.any { it.config.protocol == "masque" && it.config.transport == "h3" })
        for (ls in liveScans) {
            assertEquals("", ls.config.peer)
            assertEquals("turbo", ls.config.scan)
        }
    }
}