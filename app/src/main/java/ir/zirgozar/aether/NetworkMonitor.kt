package ir.zirgozar.aether

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

class NetworkMonitor(
    private val context: Context,
    private val onTransportChanged: (transportName: String) -> Unit
) {
    private var cm: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastTransport: String = ""

    fun start() {
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm = manager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                    val transport = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                        else -> return
                    }
                    if (lastTransport.isNotEmpty() && lastTransport != transport) {
                        lastTransport = transport
                        onTransportChanged(transport)
                    } else if (lastTransport.isEmpty()) {
                        lastTransport = transport
                    }
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            manager.registerNetworkCallback(req, cb)
            callback = cb
        } catch (_: Throwable) {}
    }

    fun stop() {
        try {
            val cb = callback
            if (cb != null) cm?.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {}
        callback = null
        cm = null
    }
}
