package ir.zirgozar.aether

import android.content.Context

object SmartWaterfallManager {

    data class WaterfallDecision(
        val stage: Int,
        val stageName: String,
        val engine: String,
        val detail: String
    )

    fun selectBestTarget(context: Context, minStage: Int = 1): WaterfallDecision {
        val activeNodes = SubscriptionManager.loadActiveNodes(context)
        val cur = AetherConfig.load(context)

        // Stage 1: Pinned servers (lowest positive ping first)
        if (minStage <= 1) {
            val pinned = activeNodes.filter { it.pinned }
                .sortedWith(compareBy({ it.pingMs <= 0 }, { if (it.pingMs <= 0) Int.MAX_VALUE else it.pingMs }))
                .firstOrNull()
            if (pinned != null) {
                SubscriptionManager.activateNode(context, pinned.id)
                return WaterfallDecision(1, "سرور پین‌شده", pinned.proto, pinned.name)
            }
        }

        // Stage 2: Fastest subscription node
        if (minStage <= 2) {
            val fastest = activeNodes.filter { !it.pinned && it.pingMs > 0 }
                .minByOrNull { it.pingMs }
                ?: activeNodes.firstOrNull { !it.pinned }
            if (fastest != null) {
                SubscriptionManager.activateNode(context, fastest.id)
                return WaterfallDecision(2, "سریع‌ترین اشتراک", fastest.proto, fastest.name)
            }
        }

        // Stage 3 (Layer 2): Personal Cloudflare Worker / Pages XHTTP + Auto Clean IP
        if (minStage <= 3 && cur.layer2WorkerXhttp && cur.workerXhttpLink.isNotBlank()) {
            val cleanIp = EndpointScanner.getWarmPool(context).firstOrNull() ?: "162.159.198.231:443"
            val injected = SurvivalLayersManager.injectCleanIpIntoWorkerLink(cur.workerXhttpLink, cleanIp)
            AetherConfig.save(
                context,
                cur.copy(
                    activeEngine = "xray",
                    customNodeLink = injected,
                    selectedNodeLabel = "Worker XHTTP (${SurvivalLayersManager.extractHostOnly(cleanIp)})"
                )
            )
            return WaterfallDecision(3, "لایه ۲: Worker XHTTP", "xray", "IP تمیز: ${SurvivalLayersManager.extractHostOnly(cleanIp)}")
        }

        // Stage 4 (Layer 1): Aether MASQUE H2 (TCP/443) + Offline Clean IP Pool
        if (minStage <= 4 && cur.layer1AetherTcpCleanIp) {
            val cleanIp = cur.peer.ifBlank { EndpointScanner.getWarmPool(context).firstOrNull() ?: "162.159.198.231:443" }
            AetherConfig.save(
                context,
                cur.copy(
                    activeEngine = "aether",
                    protocol = "masque",
                    transport = "h2",
                    peer = cleanIp,
                    psiphon = "off",
                    tor = "off",
                    selectedNodeLabel = "Aether TCP/443 ($cleanIp)"
                )
            )
            return WaterfallDecision(4, "لایه ۱: Aether TCP/443", "aether", "اندپوینت آفلاین: $cleanIp")
        }

        // Stage 5 (Layer 4): Tor WebTunnel/Snowflake via liblyrebird.so OR Psiphon fallback
        if (cur.layer4TorPtSurvival) {
            AetherConfig.save(
                context,
                cur.copy(
                    activeEngine = "aether",
                    psiphon = "off",
                    tor = "only",
                    selectedNodeLabel = "Tor Survival (Snowflake/WebTunnel)"
                )
            )
            return WaterfallDecision(5, "لایه ۴: Tor WebTunnel/Snowflake", "aether", "خط آخر بقا (liblyrebird.so)")
        }

        AetherConfig.save(
            context,
            cur.copy(
                activeEngine = "aether",
                psiphon = "auto",
                tor = "off",
                selectedNodeLabel = "Aether + Psiphon (Waterfall)"
            )
        )
        return WaterfallDecision(5, "Psiphon Fallback", "aether", "مسیر اضطراری Psiphon")
    }
}
