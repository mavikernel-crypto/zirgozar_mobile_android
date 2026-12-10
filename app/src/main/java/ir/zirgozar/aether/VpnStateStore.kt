package ir.zirgozar.aether

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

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
    @Volatile var exitIpInfo: String = ""

    private val logs = CopyOnWriteArrayList<String>()
    private val logSeq = AtomicLong(0L)

    fun appendLog(line: String) {
        if (line.isBlank()) return
        logs.add(line)
        while (logs.size > 220) {
            logs.removeAt(0)
        }
        logSeq.incrementAndGet()
    }

    fun clearLogs() {
        logs.clear()
        logSeq.incrementAndGet()
    }

    fun getLogVersion(): Long = logSeq.get()

    fun getLogsText(): String = logs.joinToString("\n")
}
