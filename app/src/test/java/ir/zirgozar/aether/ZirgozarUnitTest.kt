package ir.zirgozar.aether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
            activeEngine = "dnstt",
            sni = "cloudflare.com",
            ultraEcoAuto = true,
            ghostDetector = true,
            zeroTraceDisconnect = true,
            dailyDataCapMb = 2048,
            dnsttDomain = "t.example.com",
            dnsttPubkey = "abcdef1234567890",
            dnsttResolver = "1.1.1.1:53"
        )
        val json = original.toJson()
        val parsed = AetherConfig.fromJson(json)
        assertEquals("dnstt", parsed.activeEngine)
        assertEquals("cloudflare.com", parsed.sni)
        assertEquals(true, parsed.ultraEcoAuto)
        assertEquals(true, parsed.ghostDetector)
        assertEquals(true, parsed.zeroTraceDisconnect)
        assertEquals(2048, parsed.dailyDataCapMb)
        assertEquals("t.example.com", parsed.dnsttDomain)
        assertEquals("abcdef1234567890", parsed.dnsttPubkey)
        assertEquals("1.1.1.1:53", parsed.dnsttResolver)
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
}
