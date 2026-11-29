package com.example.domain

import android.app.ActivityManager
import android.content.Context
import android.os.Build

object DeviceHardwareHelper {
    /**
     * Determines if the current device is considered an older or lower-spec device:
     * - Android 10 or older (SDK <= 29, e.g. Android 9 on Samsung Galaxy S8)
     * - OR Total RAM <= 4.5 GB (4.5 * 1024 * 1024 * 1024 bytes)
     */
    fun isOlderOrLowSpecDevice(context: Context): Boolean {
        if (Build.VERSION.SDK_INT <= 29) return true
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            // 4.5 GB = 4,831,838,208 bytes
            memInfo.totalMem in 1L..(4.5 * 1024 * 1024 * 1024).toLong()
        } catch (_: Exception) {
            false
        }
    }
}
