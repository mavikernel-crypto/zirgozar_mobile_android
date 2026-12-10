package ir.zirgozar.aether

import java.util.concurrent.CopyOnWriteArrayList

object VpnStateStore {
    @Volatile var status: String = "DISCONNECTED"
    @Volatile var statusMessage: String = "آماده اتصال به شبکه آزاد"
    @Volatile var rxBytes: Long = 0L
    @Volatile var txBytes: Long = 0L
    @Volatile var rxSpeedBps: Long = 0L
    @Volatile var txSpeedBps: Long = 0L
    @Volatile var connectedAtMs: Long = 0L
    @Volatile var lastPingMs: Int = -1
    @Volatile var lanProxyInfo: String = ""

    private val logs = CopyOnWriteArrayList<String>()

    fun appendLog(line: String) {
        if (line.isBlank()) return
        logs.add(line)
        while (logs.size > 350) {
            logs.removeAt(0)
        }
    }

    fun clearLogs() {
        logs.clear()
    }

    fun getLogsText(): String = logs.joinToString("\n")
}
