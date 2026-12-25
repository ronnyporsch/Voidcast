package de.ronnyporsch.voidcast.platform

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val wifiState = MutableStateFlow(false)
private val networkState = MutableStateFlow(false)

// Follows the default network, which is what requests go over
private val watchNetwork by lazy {
    val connectivity = AppContextHolder.context.getSystemService(ConnectivityManager::class.java)
    val initial = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
    networkState.value = initial != null
    wifiState.value = initial?.isWifi() == true
    connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            networkState.value = true
            wifiState.value = capabilities.isWifi()
        }

        override fun onLost(network: Network) {
            networkState.value = false
            wifiState.value = false
        }
    })
}

actual val isOnWifi: StateFlow<Boolean> by lazy { watchNetwork; wifiState.asStateFlow() }

actual val hasNetwork: StateFlow<Boolean> by lazy { watchNetwork; networkState.asStateFlow() }

private fun NetworkCapabilities.isWifi() =
    hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
