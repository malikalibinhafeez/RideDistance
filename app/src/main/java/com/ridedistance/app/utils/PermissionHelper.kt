package com.ridedistance.app.utils

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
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

    fun hasOverlayPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(context)
        }
        // Android 5.x grants SYSTEM_ALERT_WINDOW at install time and has no
        // per-app overlay screen, so check the app-op directly.
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return true
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            "android:system_alert_window",
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Usage access lets the app notice that inDrive came to the foreground.
     * It is only used to show/hide the bubble; no usage history is stored.
     */
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Matches both the inDrive rider and driver apps (legacy inDriver and current inDrive packages). */
    fun isInDrivePackage(packageName: String?): Boolean =
        packageName?.contains("indrive", ignoreCase = true) == true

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
