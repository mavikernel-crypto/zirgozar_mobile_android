package ir.zirgozar.aether

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import org.json.JSONObject

object IspTuner {

    data class IspProfile(
        val ispKey: String,
        val displayName: String,
        val fragmentLength: String,
        val fragmentInterval: String,
        val mtu: Int
    )

    fun detectAndRecommend(context: Context): IspProfile {
        val isWifi = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } catch (_: Throwable) { false }

        if (isWifi) {
            return IspProfile("wifi", "Wi-Fi / Broadband", "40-80", "5-15", 1360)
        }

        val rawOp = try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val netOp = tm?.networkOperatorName?.trim().orEmpty()
            val simOp = tm?.simOperatorName?.trim().orEmpty()
            (if (netOp.isNotBlank()) netOp else simOp).lowercase()
        } catch (_: Throwable) { "" }

        return profileForOperatorName(rawOp)
    }

    fun profileForOperatorName(rawOp: String): IspProfile {
        val op = rawOp.lowercase()
        return when {
            op.contains("mci") || op.contains("hamrah") || op.contains("43211") || op.contains("همراه") ->
                IspProfile("mci", "همراه اول (MCI)", "10-30", "10-20", 1280)
            op.contains("irancell") || op.contains("mtn") || op.contains("43235") || op.contains("ایرانسل") ->
                IspProfile("irancell", "ایرانسل (Irancell)", "20-50", "10-30", 1280)
            op.contains("rightel") || op.contains("43220") || op.contains("رایتل") ->
                IspProfile("rightel", "رایتل (Rightel)", "15-40", "15-25", 1280)
            op.contains("shatel") || op.contains("شاتل") ->
                IspProfile("shatel", "شاتل (Shatel)", "30-60", "8-18", 1320)
            op.contains("tci") || op.contains("mokhaberat") || op.contains("مخابرات") ->
                IspProfile("tci", "مخابرات (TCI)", "12-35", "10-20", 1280)
            else ->
                IspProfile("mobile_default", "دیتای موبایل (Auto)", "15-40", "10-20", 1280)
        }
    }

    fun toJson(profile: IspProfile): String {
        return JSONObject()
            .put("ispKey", profile.ispKey)
            .put("displayName", profile.displayName)
            .put("fragmentLength", profile.fragmentLength)
            .put("fragmentInterval", profile.fragmentInterval)
            .put("mtu", profile.mtu)
            .toString()
    }
}
