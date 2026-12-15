package com.ridedistance.app.utils

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object PermissionHelper {
    val LOCATION_PERMISSIONS = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    val NOTIFICATION_PERMISSIONS: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }

    fun hasOverlayPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun hasFineLocation(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasCoarseLocation(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasLocationPermission(context: Context): Boolean = hasFineLocation(context) || hasCoarseLocation(context)

    fun hasNotificationPermission(context: Context): Boolean =
        NOTIFICATION_PERMISSIONS.isEmpty() || NOTIFICATION_PERMISSIONS.all { granted(context, it) }

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val MIUI_TIPS = """
Xiaomi / MIUI background tips (optional):
• Open Settings → Apps → Manage apps → RideDistance → Autostart: ON.
• Battery saver → select “No restrictions” for RideDistance.
• Recent apps → hold RideDistance card → Lock.
• Allow “Display over other apps” and “Location” while using the app.
RideDistance never tries to bypass these system limits.
    """.trimIndent()
}
