package ir.zirgozar.aether

import android.content.Context

/**
 * Optimization #5: ISP Winner Cache
 * Remembers the fastest working recipe/rescue candidate per ISP (mci, irancell, wifi, etc.)
 * so subsequent runs test the winning method first!
 */
object IspWinnerCache {

    private const val PREFS_NAME = "soomali_isp_winner_cache_v14"

    fun getWinnerId(context: Context, scope: String, ispKey: String): String? {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val v = sp.getString("${scope}_${ispKey}", null)?.trim()
        return if (v.isNullOrBlank()) null else v
    }

    fun recordWinner(context: Context, scope: String, ispKey: String, winnerId: String) {
        val clean = winnerId.trim()
        if (clean.isBlank() || ispKey.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("${scope}_${ispKey}", clean)
            .apply()
    }

    /**
     * Pure helper (JVM unit-testable): moves the cached ISP winner to index 0 while
     * preserving relative order of all other items.
     */
    fun <T> prioritizeByWinner(items: List<T>, winnerId: String?, idSelector: (T) -> String): List<T> {
        if (winnerId.isNullOrBlank() || items.size <= 1) return items
        val idx = items.indexOfFirst { idSelector(it) == winnerId }
        if (idx <= 0) return items
        val out = ArrayList<T>(items.size)
        out.add(items[idx])
        for (i in items.indices) {
            if (i != idx) out.add(items[i])
        }
        return out
    }
}
