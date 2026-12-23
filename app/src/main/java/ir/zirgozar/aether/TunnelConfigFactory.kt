package ir.zirgozar.aether

object TunnelConfigFactory {

    fun buildGoMemEnv(startUltraEco: Boolean): Map<String, String> {
        return if (startUltraEco) {
            mapOf("GOMAXPROCS" to "1", "GOMEMLIMIT" to "24MiB", "GOGC" to "20")
        } else {
            mapOf("GOMAXPROCS" to "2", "GOMEMLIMIT" to "32MiB", "GOGC" to "40")
        }
    }

    fun canUsePureSingleCore(cfg: AetherConfig): Boolean {
        return cfg.pureSingleCore &&
            cfg.activeEngine in setOf("aether", "singbox", "mihomo") &&
            cfg.chainMode in setOf("off", "none", "") &&
            !cfg.allowLan
    }

    fun buildHevTunnelYaml(socksPort: Int, ipv6Protect: Boolean): String {
        val ipv6Line = if (ipv6Protect) "  ipv6: 'fdfe:dcba:9876::1'\n" else ""
        return "tunnel:\n" +
            "  mtu: 1280\n" +
            "  ipv4: 198.18.0.1\n" +
            ipv6Line +
            "socks5:\n" +
            "  port: $socksPort\n" +
            "  address: 127.0.0.1\n" +
            "  udp: 'udp'\n" +
            "misc:\n" +
            "  task-stack-size: 24576\n" +
            "  connect-timeout: 5000\n" +
            "  tcp-read-write-timeout: 45000\n" +
            "  udp-read-write-timeout: 25000\n" +
            "  read-write-timeout: 30000\n" +
            "  log-level: error\n"
    }
}
