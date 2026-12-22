package ir.zirgozar.aether

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class LiveConnItem(
    val host: String,
    val target: String,
    val time: String
)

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
    @Volatile var isPaused: Boolean = false
    @Volatile var isProxyOnly: Boolean = false

    private val logs = CopyOnWriteArrayList<String>()
    private val logSeq = AtomicLong(0L)
    private val liveConns = CopyOnWriteArrayList<LiveConnItem>()
    private val timeFmt = object : ThreadLocal<SimpleDateFormat>() { override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.US) }

    fun appendLog(line: String) {
        if (line.isBlank()) return
        logs.add(line)
        while (logs.size > 220) logs.removeAt(0)
        logSeq.incrementAndGet()
    }

    fun clearLogs() {
        logs.clear()
        liveConns.clear()
        logSeq.incrementAndGet()
    }

    fun recordConnection(host: String, target: String) {
        val cleanHost = host.substringBefore(":").trim()
        if (cleanHost.isEmpty() || cleanHost == "127.0.0.1") return
        val item = LiveConnItem(cleanHost, target.lowercase(Locale.US), (timeFmt.get() ?: SimpleDateFormat("HH:mm:ss", Locale.US)).format(Date()))
        liveConns.add(0, item)
        while (liveConns.size > 60) liveConns.removeAt(liveConns.size - 1)
    }

    fun getLiveConnectionsJson(): String {
        val arr = JSONArray()
        for (c in liveConns) {
            arr.put(JSONObject().apply {
                put("host", c.host)
                put("target", c.target)
                put("time", c.time)
            })
        }
        return arr.toString()
    }

    fun getLogVersion(): Long = logSeq.get()
    fun getLogsText(): String = logs.joinToString("\n")
}
