package ir.zirgozar.aether

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

object SplitTunnelManager {
    private const val PREFS = "zirgozar_split_tunnel_v7"
    @Volatile private var cachedApps: List<JSONObject>? = null
    @Volatile private var cachedIncludeSystem: Boolean = false

    private val KNOWN_IRANIAN_KEYWORDS = listOf(
        ".ir", "bank", "mellat", "melli", "tejarat", "saderat", "sepah", "parsian", "pasargad",
        "saman", "keshavarzi", "maskan", "refah", "shahr", "sina", "ayandeh", "blu", "wepod",
        "snapp", "tapsi", "digikala", "divar", "sheypoor", "torob", "emalls", "basalam",
        "rubika", "eitaa", "bale", "soroush", "igap", "shad", "aparat", "filimo", "namava",
        "telewebion", "neshan", "balad", "asanpardakht", "780", "sekke", "tamin", "myirancell", "mci"
    )

    fun getMode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mode", "all") ?: "all"

    fun setMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", mode).apply()
    }

    fun getSelectedPackages(context: Context): MutableSet<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("packages", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toMutableSet()
    }

    fun saveSelectedPackages(context: Context, pkgs: Set<String>) {
        val arr = JSONArray().apply { pkgs.forEach { put(it) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("packages", arr.toString()).apply()
    }

    fun togglePackage(context: Context, pkg: String, selected: Boolean): Int {
        val set = getSelectedPackages(context)
        if (selected) set.add(pkg) else set.remove(pkg)
        saveSelectedPackages(context, set)
        return set.size
    }

    fun autoSelectIranianApps(context: Context): Int {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val set = getSelectedPackages(context)
        for (app in apps) {
            if (app.packageName == selfPkg) continue
            val pkgLower = app.packageName.lowercase()
            val labelLower = pm.getApplicationLabel(app).toString().lowercase()
            if (KNOWN_IRANIAN_KEYWORDS.any { kw -> pkgLower.contains(kw) || labelLower.contains(kw) }) {
                set.add(app.packageName)
            }
        }
        saveSelectedPackages(context, set)
        if (getMode(context) == "all") setMode(context, "bypass")
        return set.size
    }

    fun clearSelection(context: Context) = saveSelectedPackages(context, emptySet())

    fun getInstalledAppsJson(context: Context, includeSystem: Boolean): String {
        val selected = getSelectedPackages(context)
        val mode = getMode(context)
        var baseList = cachedApps
        if (baseList == null || cachedIncludeSystem != includeSystem) {
            val pm = context.packageManager
            val selfPkg = context.packageName
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val built = mutableListOf<JSONObject>()
            for (app in apps) {
                if (app.packageName == selfPkg) continue
                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val hasLauncher = pm.getLaunchIntentForPackage(app.packageName) != null
                if (!includeSystem && isSystem && !hasLauncher) continue
                val label = try { pm.getApplicationLabel(app).toString().trim() } catch (_: Throwable) { app.packageName }
                val iconB64 = try { drawableToBase64(pm.getApplicationIcon(app)) } catch (_: Throwable) { "" }
                built.add(JSONObject().apply {
                    put("pkg", app.packageName)
                    put("label", label)
                    put("system", isSystem)
                    put("icon", iconB64)
                })
            }
            cachedApps = built
            cachedIncludeSystem = includeSystem
            baseList = built
        }

        val items = baseList.map { base ->
            val pkg = base.optString("pkg")
            val isChecked = pkg in selected
            val clone = JSONObject(base.toString()).put("selected", isChecked)
            Triple(base.optString("label"), isChecked, clone)
        }.sortedWith(compareBy({ !it.second }, { it.first.lowercase() }))

        val arr = JSONArray().apply { items.forEach { put(it.third) } }
        return JSONObject().apply {
            put("mode", mode)
            put("selectedCount", selected.size)
            put("apps", arr)
        }.toString()
    }

    private fun drawableToBase64(drawable: Drawable): String {
        val size = 56
        val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
        } else {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(b)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            b
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 85, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
