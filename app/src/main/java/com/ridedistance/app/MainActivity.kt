package com.ridedistance.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ridedistance.app.capture.CaptureReviewActivity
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
        const val EXTRA_REQUEST_CAPTURE = "request_capture"
        const val EXTRA_ROUTE = "route"
        private const val KEY_START_AFTER_CAPTURE = "start_after_capture"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_START_AFTER_CAPTURE, startAfterCapture)
    }

    private val homeViewModel: HomeViewModel by viewModels()
    private val mediaProjectionManager: MediaProjectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }
    private val permissionsLauncher: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            homeViewModel.refreshPermissions(this)
            if (results.values.any { !it }) {
                toast("Some permissions were denied. Manual map selection still works.")
            }
        }
    private val captureLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleCaptureResult(result.resultCode, result.data)
        }

    private val routeRequest = MutableStateFlow<String?>(null)
    private var startAfterCapture = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startAfterCapture = savedInstanceState?.getBoolean(KEY_START_AFTER_CAPTURE) ?: false
        setContent {
            RideDistanceTheme {
                MainScreen(
                    actions = actions(),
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
        if (intent?.getBooleanExtra(EXTRA_REQUEST_CAPTURE, false) == true) {
            intent.removeExtra(EXTRA_REQUEST_CAPTURE)
            requestScreenCapture()
        }
        intent?.getStringExtra(EXTRA_ROUTE)?.let { route ->
            intent.removeExtra(EXTRA_ROUTE)
            routeRequest.value = route
        }
    }

    private fun actions(): AppActions = AppActions(
        requestOverlayPermission = {
            if (!PermissionHelper.hasOverlayPermission(this)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    try {
                        startActivity(intent)
                    } catch (_: Exception) {
                        toast("Open Settings → Apps → Display over other apps and enable RideDistance.")
                    }
                } else {
                    toast("Enable display over other apps for RideDistance in system settings.")
                }
            } else {
                toast("Overlay permission is already granted.")
            }
        },
        requestUsageAccess = {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                toast("Enable Usage access for RideDistance so the bubble appears only over inDrive.")
            } catch (_: Exception) {
                toast("Open Settings → Apps → Special access → Usage access → RideDistance.")
            }
        },
        requestLocationPermission = {
            permissionsLauncher.launch(PermissionHelper.LOCATION_PERMISSIONS)
        },
        requestNotificationPermission = {
            val permissions = PermissionHelper.NOTIFICATION_PERMISSIONS
            if (permissions.isEmpty()) toast("Notification permission is not required on this Android version.")
            else permissionsLauncher.launch(permissions)
        },
        startOverlay = { startOverlayFlow() },
        stopOverlay = {
            OverlayService.stop(this)
            toast("Overlay stopped.")
        },
        requestCapture = { requestScreenCapture() },
        openCaptureReview = { startActivity(Intent(this, CaptureReviewActivity::class.java)) },
        toast = { toast(it) }
    )

    private fun startOverlayFlow() {
        if (!PermissionHelper.hasOverlayPermission(this)) {
            toast(ErrorMessages.OVERLAY_DENIED)
            actions().requestOverlayPermission()
            return
        }
        if (!PermissionHelper.hasNotificationPermission(this)) {
            permissionsLauncher.launch(PermissionHelper.NOTIFICATION_PERMISSIONS)
        }
        // Android 14+ only lets the overlay run as a location service when
        // location permission is granted. Without it, the service needs a
        // one-time screen-capture consent to start as a mediaProjection service.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !PermissionHelper.hasLocationPermission(this)
        ) {
            startAfterCapture = true
            toast("Android 14 needs one-time screen access to start the overlay without location permission.")
            requestScreenCapture()
            return
        }
        OverlayService.start(this)
        val message = if (PermissionHelper.hasUsageAccess(this)) {
            "Overlay started. The bubble will appear automatically when inDrive opens."
        } else {
            "Overlay started. Grant Usage access so the bubble appears only over inDrive."
        }
        toast(message)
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
            if (startAfterCapture) {
                // This consent was requested only to satisfy Android 14's
                // mediaProjection foreground-service prerequisite. Do not OCR
                // the app's own screen; ask again on the first capture tap.
                startAfterCapture = false
                toast("Overlay started. Tap the bubble to read inDrive (hold to open the panel).")
            } else {
                OverlayService.deliverCapture(this, resultCode, data)
            }
        } else {
            startAfterCapture = false
            toast(ErrorMessages.CAPTURE_DENIED)
        }
    }

    private fun refreshOverlayState() {
        @Suppress("DEPRECATION")
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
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
    routeRequest: StateFlow<String?>,
    onRouteConsumed: () -> Unit
) {
    val navController: NavHostController = rememberNavController()
    val route by routeRequest.collectAsStateWithLifecycle()

    LaunchedEffect(route) {
        if (!route.isNullOrBlank()) {
            navController.navigate(route!!)
            onRouteConsumed()
        }
    }

    NavHost(navController = navController, startDestination = "home") {
        composable("home") { HomeScreen(navController, actions) }
        composable("settings") { SettingsScreen(navController, actions.toast) }
        composable("map") { MapScreen(navController) }
    }
}
