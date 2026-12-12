package com.dom.kodiremote.kodi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// With a phone connected over Bluetooth, Wear OS turns Wi-Fi off and routes traffic via the phone, which can't reach Kodi.
object WifiNetwork {
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val RELEASE_DELAY_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val releaseRunnable = Runnable { releaseIfUnused() }
    private val wifi = MutableStateFlow<Network?>(null)
    private var connectivityManager: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var users = 0

    suspend fun <T> use(context: Context, block: suspend () -> T): T {
        acquire(context)
        try {
            // If Wi-Fi does not come up, the call still runs on the default network.
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { wifi.filterNotNull().first() }
            return block()
        } finally {
            release()
        }
    }

    fun warmUp(context: Context) {
        acquire(context)
        release()
    }

    @Synchronized
    private fun acquire(context: Context) {
        handler.removeCallbacks(releaseRunnable)
        if (callback == null) {
            val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    synchronized(this@WifiNetwork) {
                        if (callback !== this) return
                        cm.bindProcessToNetwork(network)
                        wifi.value = network
                    }
                }

                override fun onLost(network: Network) {
                    synchronized(this@WifiNetwork) {
                        if (callback !== this || wifi.value != network) return
                        cm.bindProcessToNetwork(null)
                        wifi.value = null
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.requestNetwork(request, cb)
            connectivityManager = cm
            callback = cb
        }
        users++
    }

    @Synchronized
    private fun release() {
        users--
        if (users == 0) handler.postDelayed(releaseRunnable, RELEASE_DELAY_MS)
    }

    @Synchronized
    private fun releaseIfUnused() {
        if (users > 0) return
        val cm = connectivityManager ?: return
        val cb = callback ?: return
        cm.bindProcessToNetwork(null)
        cm.unregisterNetworkCallback(cb)
        callback = null
        wifi.value = null
    }
}
