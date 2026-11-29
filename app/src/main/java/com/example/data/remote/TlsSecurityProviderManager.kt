package com.example.data.remote

import android.content.Context
import android.util.Log
import com.google.android.gms.security.ProviderInstaller
import org.conscrypt.Conscrypt
import java.security.Security

/**
 * Manages TLS & Security Provider updates for modern TLS 1.2/1.3, Let's Encrypt ISRG Root X1/X2,
 * and contemporary cipher suites on older Android versions (Android 8–10 / Galaxy S8).
 */
object TlsSecurityProviderManager {
    private const val TAG = "TlsSecurityProvider"

    @Volatile
    private var isInstalled = false

    /**
     * Installs modern TLS security providers. Safe to call from any thread or multiple times.
     */
    fun install(context: Context) {
        if (isInstalled) return
        synchronized(this) {
            if (isInstalled) return

            // 1. Install Conscrypt (BoringSSL) as primary provider (position 1)
            // Provides TLS 1.3, TLS 1.2, modern cipher suites, and current Let's Encrypt trust anchors
            try {
                val conscryptProvider = Conscrypt.newProvider()
                Security.insertProviderAt(conscryptProvider, 1)
                Log.i(TAG, "Conscrypt provider successfully inserted at position 1 (BoringSSL TLS 1.2/1.3 active)")
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to insert Conscrypt provider: ${e.message}", e)
            }

            // 2. Install/Update Google Play Services ProviderInstaller if available
            try {
                ProviderInstaller.installIfNeeded(context.applicationContext)
                Log.i(TAG, "GmsCore ProviderInstaller successfully verified/updated")
            } catch (e: Throwable) {
                Log.w(TAG, "ProviderInstaller not available or skipped: ${e.message}")
            }

            isInstalled = true
        }
    }
}
