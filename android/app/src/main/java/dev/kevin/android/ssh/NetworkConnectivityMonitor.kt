package dev.kevin.android.ssh

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

object NetworkConnectivityMonitor {
    private val TRACKED_TRANSPORTS = intArrayOf(
        NetworkCapabilities.TRANSPORT_WIFI,
        NetworkCapabilities.TRANSPORT_CELLULAR,
        NetworkCapabilities.TRANSPORT_VPN,
        NetworkCapabilities.TRANSPORT_ETHERNET,
    )

    fun observeNetworkAvailability(context: Context): Flow<Boolean> = callbackFlow {
        val appContext = context.applicationContext ?: context
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            close()
            return@callbackFlow
        }

        fun hasInternet(caps: NetworkCapabilities?): Boolean =
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

        fun isAnyNetworkConnected(): Boolean {
            val active = cm.activeNetwork ?: return false
            return hasInternet(cm.getNetworkCapabilities(active))
        }

        fun transportMask(caps: NetworkCapabilities): Int {
            var mask = 0
            for (i in TRACKED_TRANSPORTS.indices) {
                if (caps.hasTransport(TRACKED_TRANSPORTS[i])) {
                    mask = mask or (1 shl i)
                }
            }
            return mask
        }

        var lastNetworkHandle: Long? = null
        var lastTransportMask: Int? = null

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val handle = network.networkHandle
                val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                lastNetworkHandle = handle
                lastTransportMask = caps?.let(::transportMask)
                trySend(true)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                if (!hasInternet(networkCapabilities)) return
                val handle = network.networkHandle
                val mask = transportMask(networkCapabilities)
                if (handle != lastNetworkHandle || mask != lastTransportMask) {
                    lastNetworkHandle = handle
                    lastTransportMask = mask
                    trySend(true)
                }
            }

            override fun onLost(network: Network) {
                if (network.networkHandle == lastNetworkHandle) {
                    lastNetworkHandle = null
                    lastTransportMask = null
                }
                trySend(isAnyNetworkConnected())
            }

            override fun onUnavailable() {
                lastNetworkHandle = null
                lastTransportMask = null
                trySend(false)
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val registered = runCatching {
            cm.registerNetworkCallback(request, callback)
            true
        }.getOrDefault(false)

        if (!registered) {
            close()
            return@callbackFlow
        }

        awaitClose {
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }
}
