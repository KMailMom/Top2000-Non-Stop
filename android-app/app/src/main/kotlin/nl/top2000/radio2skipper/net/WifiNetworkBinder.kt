package nl.top2000.radio2skipper.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

/**
 * Forces local LAN speaker connections (Sonos, Chromecast, DLNA/WiFi-speakers)
 * to route explicitly over the active Wi-Fi [Network] instead of cellular 4G/5G.
 *
 * On Samsung / Android devices with "Intelligent Wi-Fi" or Doze/screen-off power saving,
 * Android may route `URL.openConnection()` or `Socket()` over mobile data (`10.x.x.x`),
 * causing `failed to connect to /192.168.x.x (port 1400) from /10.x.x.x`.
 * Binding to the Wi-Fi [Network] fixes this without needing any extra Android permissions.
 */
object WifiNetworkBinder {
    private const val TAG = "WifiNetworkBinder"

    @Volatile
    private var trackedWifiNetwork: Network? = null

    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    fun startTracking(context: Context) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        if (activeCallback != null) return

        // Seed immediately from currently active networks
        trackedWifiNetwork = queryWifiNetwork(cm)

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trackedWifiNetwork = network
                Log.d(TAG, "Wi-Fi netwerk actief: $network")
            }

            override fun onLost(network: Network) {
                if (trackedWifiNetwork == network) {
                    trackedWifiNetwork = queryWifiNetwork(cm)
                    Log.d(TAG, "Wi-Fi netwerk verloren: $network")
                }
            }
        }

        runCatching {
            cm.registerNetworkCallback(request, callback)
            activeCallback = callback
        }.onFailure { e ->
            Log.w(TAG, "registerNetworkCallback waarschuwing: ${e.message}")
        }
    }

    fun stopTracking(context: Context) {
        val cb = activeCallback ?: return
        activeCallback = null
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(cb) }
    }

    fun findWifiNetwork(context: Context): Network? {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return trackedWifiNetwork

        // Verify tracked network is still a valid Wi-Fi network
        trackedWifiNetwork?.let { net ->
            val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return net
            }
        }
        return queryWifiNetwork(cm).also { trackedWifiNetwork = it }
    }

    @Suppress("DEPRECATION")
    private fun queryWifiNetwork(cm: ConnectivityManager): Network? {
        val networks = runCatching { cm.allNetworks }.getOrNull() ?: return null
        var fallbackWifi: Network? = null
        for (net in networks) {
            val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                    return net
                }
                if (fallbackWifi == null) fallbackWifi = net
            }
        }
        return fallbackWifi
    }

    fun openWifiHttpConnection(context: Context, url: URL): HttpURLConnection {
        val wifiNet = findWifiNetwork(context)
        if (wifiNet != null) {
            val bound = runCatching { wifiNet.openConnection(url) as? HttpURLConnection }.getOrNull()
            if (bound != null) return bound
        }
        return url.openConnection() as HttpURLConnection
    }

    fun createWifiSocket(context: Context): Socket {
        val wifiNet = findWifiNetwork(context)
        if (wifiNet != null) {
            val bound = runCatching { wifiNet.socketFactory.createSocket() }.getOrNull()
            if (bound != null) return bound
        }
        return Socket()
    }
}
