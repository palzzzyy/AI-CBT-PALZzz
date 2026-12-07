package com.wabot.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * Memaksa seluruh lalu lintas aplikasi (termasuk kode Rust) lewat jaringan yang
 * BENAR-BENAR punya internet. Jika WiFi tersambung tapi tidak ada internet,
 * permintaan AI otomatis dialihkan ke data seluler.
 */
object NetBinder {
    private val owners = HashSet<String>()
    private var cb: ConnectivityManager.NetworkCallback? = null

    @Synchronized
    fun start(c: Context, owner: String) {
        owners.add(owner)
        if (cb != null) return
        val cm = c.applicationContext.getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { cm.bindProcessToNetwork(network) }
            override fun onLost(network: Network) { cm.bindProcessToNetwork(null) }
        }
        cb = callback
        cm.registerNetworkCallback(req, callback)
    }

    @Synchronized
    fun stop(c: Context, owner: String) {
        owners.remove(owner)
        if (owners.isNotEmpty()) return
        val callback = cb ?: return
        val cm = c.applicationContext.getSystemService(ConnectivityManager::class.java)
        try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
        cm.bindProcessToNetwork(null)
        cb = null
    }
}
