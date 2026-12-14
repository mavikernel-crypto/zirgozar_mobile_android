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

        // Stage 3: Aether (MASQUE / WARP)
        val cur = AetherConfig.load(context)
        if (minStage <= 3) {
            AetherConfig.save(
                context,
                cur.copy(
                    activeEngine = "aether",
                    psiphon = "off",
                    tor = "off",
                    selectedNodeLabel = "Aether (Smart Waterfall)"
                )
            )
            return WaterfallDecision(3, "Aether (MASQUE/WARP)", "aether", "تونل مستقیم Aether")
        }

        // Stage 4: Aether + Psiphon/Tor fallback
        AetherConfig.save(
            context,
            cur.copy(
                activeEngine = "aether",
                psiphon = "auto",
                tor = "off",
                selectedNodeLabel = "Aether + Psiphon (Waterfall)"
            )
        )
        return WaterfallDecision(4, "Psiphon / Tor", "aether", "مسیر اضطراری Psiphon")
    }
}
