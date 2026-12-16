package com.ridedistance.app

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.overlay.OverlayService
import com.ridedistance.app.ui.AppActions
import com.ridedistance.app.ui.HomeScreen
import com.ridedistance.app.ui.HomeViewModel
import com.ridedistance.app.ui.RideDistanceTheme
import com.ridedistance.app.ui.SettingsScreen
import com.ridedistance.app.utils.PermissionHelper

class MainActivity : ComponentActivity() {
    private val homeViewModel: HomeViewModel by viewModels()

    /**
     * True only while a notification-permission request launched from
     * [startOverlayFlow] is in flight. The overlay is started from the
     * permission callback in that case.
     */
    private var pendingOverlayStart = false

    private val permissionsLauncher: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            homeViewModel.refreshPermissions(this)
            if (pendingOverlayStart) {
                pendingOverlayStart = false
                // Start even if notifications were denied: the overlay
                // itself works without them, only its notification is
                // hidden.
                startOverlayNow()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RideDistanceTheme {
                var showSettings by remember { mutableStateOf(false) }
                if (showSettings) {
                    BackHandler { showSettings = false }
                    SettingsScreen(onBack = { showSettings = false })
                } else {
                    HomeScreen(
                        actions = actions(),
                        onOpenSettings = { showSettings = true }
                    )
                }
            }
        }
        refreshOverlayState()
    }

    override fun onResume() {
        super.onResume()
        homeViewModel.refreshPermissions(this)
        refreshOverlayState()
    }

    private fun actions(): AppActions = AppActions(
        requestOverlayPermission = {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    toast("Open Settings → Apps → Display over other apps and enable RideDistance.")
                }
            } else {
                toast("Overlay permission is already granted.")
            }
        },
        requestNotificationPermission = {
            val permissions = PermissionHelper.NOTIFICATION_PERMISSIONS
            if (permissions.isEmpty()) {
                toast("Notification permission is not required on this Android version.")
            } else {
                pendingOverlayStart = false
                permissionsLauncher.launch(permissions)
            }
        },
        startOverlay = { startOverlayFlow() },
        stopOverlay = {
            OverlayService.stop(this)
            OverlayStatusRepository.setRunning(false)
            toast("Overlay stopped.")
        },
        toast = { toast(it) }
    )

    private fun startOverlayFlow() {
        if (!PermissionHelper.hasOverlayPermission(this)) {
            toast("Overlay permission is required to show the floating button over inDrive.")
            actions().requestOverlayPermission()
            return
        }
        if (!PermissionHelper.hasNotificationPermission(this)) {
            // Request first and return: starting the foreground service
            // while the permission dialog is up races it (and the service
            // notification may be suppressed). The permission callback
            // starts the overlay because this request is the pending action.
            pendingOverlayStart = true
            permissionsLauncher.launch(PermissionHelper.NOTIFICATION_PERMISSIONS)
            return
        }
        startOverlayNow()
    }

    private fun startOverlayNow() {
        // startForegroundService can throw on some OEM builds (MIUI) when
        // background-start restrictions apply; surface that instead of
        // crashing the whole app.
        try {
            OverlayService.start(this)
            toast("Overlay started. Open inDrive — ride numbers appear automatically.")
        } catch (e: Exception) {
            OverlayStatusRepository.setRunning(false)
            OverlayStatusRepository.setMessage(
                "Overlay could not start: ${e.message ?: e.javaClass.simpleName}. " +
                    "On Xiaomi/MIUI also allow 'Display pop-up windows while " +
                    "running in background' for RideDistance."
            )
            toast("Overlay could not start. Check MIUI pop-up permission.")
        }
    }

    private fun refreshOverlayState() {
        val manager = getSystemService(ActivityManager::class.java)
        val running = manager?.getRunningServices(40)?.any {
            it.service.className == OverlayService::class.java.name
        } ?: false
        OverlayStatusRepository.setRunning(running)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
