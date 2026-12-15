package com.ridedistance.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.overlay.OverlayService
import com.ridedistance.app.ui.AppActions
import com.ridedistance.app.ui.HomeScreen
import com.ridedistance.app.ui.HomeViewModel
import com.ridedistance.app.ui.MapScreen
import com.ridedistance.app.ui.RideDistanceTheme
import com.ridedistance.app.ui.SettingsScreen
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ROUTE = "route"

        // MainActivity is exported (launcher), so intent extras are
        // untrusted: only these known destinations may be navigated to.
        private val ALLOWED_ROUTES = setOf("home", "settings", "map")
    }

    private val homeViewModel: HomeViewModel by viewModels()
    private val mediaProjectionManager: MediaProjectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }
    /**
     * True only while a notification-permission request launched from
     * [startOverlayFlow] is in flight. The overlay is started from the
     * permission callback in that case, and never for unrelated permission
     * requests (location / standalone notification grant).
     */
    private var pendingOverlayStart = false

    private val permissionsLauncher: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            homeViewModel.refreshPermissions(this)
            if (results.values.any { !it }) {
                toast("Some permissions were denied. Manual map selection still works.")
            }
            if (pendingOverlayStart) {
                pendingOverlayStart = false
                // Start even if notifications were denied: the overlay
                // itself works without them, only its notification is
                // hidden. This matches the previous start-anyway behaviour,
                // just sequenced after the permission dialog.
                startOverlayNow()
            }
        }
    private val captureLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleCaptureResult(result.resultCode, result.data)
        }

    private val routeRequest = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RideDistanceTheme {
                MainScreen(
                    actions = actions(),
                    homeViewModel = homeViewModel,
                    routeRequest = routeRequest.asStateFlow(),
                    onRouteConsumed = { routeRequest.value = null }
                )
            }
        }
        handleIntent(intent)
        refreshOverlayState()
    }

    override fun onResume() {
        super.onResume()
        homeViewModel.refreshPermissions(this)
        refreshOverlayState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        // No capture extra is honoured here: any app could otherwise pop the
        // MediaProjection consent dialog. Capture starts only from in-app UI
        // or the overlay. Route extras are whitelisted before navigation.
        intent?.getStringExtra(EXTRA_ROUTE)?.let { route ->
            intent.removeExtra(EXTRA_ROUTE)
            if (route in ALLOWED_ROUTES) {
                routeRequest.value = route
            }
        }
    }

    private fun actions(): AppActions = AppActions(
        requestOverlayPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    toast("Open Settings → Apps → Display over other apps and enable RideDistance.")
                }
            } else {
                toast("Overlay permission is already granted.")
            }
        },
        requestLocationPermission = {
            pendingOverlayStart = false
            permissionsLauncher.launch(PermissionHelper.LOCATION_PERMISSIONS)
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
            OverlayStatusRepository.setCaptureAuthorized(false)
            toast("Overlay stopped.")
        },
        requestCapture = { requestScreenCapture() },
        openCaptureReview = { routeRequest.value = "home" },
        toast = { toast(it) }
    )

    private fun startOverlayFlow() {
        if (!PermissionHelper.hasOverlayPermission(this)) {
            toast(ErrorMessages.OVERLAY_DENIED)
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
        // The idle overlay runs as a location/specialUse foreground service,
        // so no screen-capture consent is needed just to start it. Consent is
        // requested only when the rider taps Capture.
        // startForegroundService can throw on some OEM builds (MIUI) when
        // background-start restrictions apply; surface that instead of
        // crashing the whole app.
        try {
            OverlayService.start(this)
            toast("Overlay started. Open inDrive and tap the floating button.")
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

    private fun requestScreenCapture() {
        try {
            captureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
        } catch (_: Exception) {
            toast("Screen capture consent could not be requested on this device.")
        }
    }

    private fun handleCaptureResult(resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            OverlayService.start(this)
            OverlayService.deliverCapture(this, resultCode, data)
        } else {
            toast(ErrorMessages.CAPTURE_DENIED)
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

@Composable
private fun MainScreen(
    actions: AppActions,
    homeViewModel: HomeViewModel,
    routeRequest: StateFlow<String?>,
    onRouteConsumed: () -> Unit
) {
    val navController: NavHostController = rememberNavController()
    val route by routeRequest.collectAsStateWithLifecycle()

    LaunchedEffect(route) {
        // Local copy: `route` is a delegated property, so Kotlin cannot
        // smart-cast it to String for navigate().
        val target = route
        if (!target.isNullOrBlank()) {
            if (target in setOf("home", "settings", "map")) {
                navController.navigate(target)
            }
            onRouteConsumed()
        }
    }

    NavHost(navController = navController, startDestination = "home") {
        composable("home") { HomeScreen(navController, actions) }
        composable("settings") { SettingsScreen(navController, actions.toast) }
        composable("map") { MapScreen(navController, actions) }
    }
}
