package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Robust network connectivity check that works across all Android versions (including Android 9/API 28).
 * Never returns false negatives that would block live OSRM routing.
 */
object NetworkConnectivityHelper {
    fun isOnline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork
            if (network != null) {
                val caps = cm.getNetworkCapabilities(network)
                if (caps != null && (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    return true
                }
            }
            @Suppress("DEPRECATION")
            val netInfo = cm.activeNetworkInfo
            @Suppress("DEPRECATION")
            if (netInfo != null && netInfo.isConnected) {
                return true
            }
            // If activeNetwork is non-null even without capabilities, default to true so OkHttp can attempt connection
            network != null
        } catch (_: Exception) {
            true // When in doubt, assume online so OkHttp can attempt connection rather than silently failing
        }
    }
}
