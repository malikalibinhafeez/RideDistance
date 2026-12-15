package com.ridedistance.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.ridedistance.app.MainActivity
import com.ridedistance.app.R
import com.ridedistance.app.capture.CaptureConsentActivity
import com.ridedistance.app.capture.OCRManager
import com.ridedistance.app.capture.ScreenCaptureManager
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.DistanceFormat
import com.ridedistance.app.data.model.OcrResult
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.maps.GeocodingManager
import com.ridedistance.app.routing.CalculationCoordinator
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "com.ridedistance.app.overlay.START"
        const val ACTION_STOP = "com.ridedistance.app.overlay.STOP"
        const val ACTION_EXPAND = "com.ridedistance.app.overlay.EXPAND"
        const val ACTION_CAPTURE = "com.ridedistance.app.overlay.CAPTURE"
        const val ACTION_REQUEST_CAPTURE = "com.ridedistance.app.overlay.REQUEST_CAPTURE"
        const val ACTION_CALCULATE = "com.ridedistance.app.overlay.CALCULATE"
        const val ACTION_MANUAL = "com.ridedistance.app.overlay.MANUAL"
        const val ACTION_MAP = "com.ridedistance.app.overlay.MAP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_CAPTURE_DATA = "capture_data"

        private const val OVERLAY_CHANNEL = "overlay_channel"
        private const val CAPTURE_CHANNEL = "capture_channel"
        private const val NOTIFICATION_ID = 1001
        private const val CAPTURE_NOTIFICATION_ID = 1002
        private const val PREFS_POSITION = "overlay_position"

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }

        fun expand(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_EXPAND)
            ContextCompat.startForegroundService(context, intent)
        }

        fun deliverCapture(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_CAPTURE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_CAPTURE_DATA, data)
            ContextCompat.startForegroundService(context, intent)
        }

        internal fun matchesQuery(query: String, place: Place): Boolean {
            val ignored = setOf("near", "main", "road", "street", "the", "and", "with")
            val tokens = query.lowercase(Locale.US)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 3 && it !in ignored }
                .take(4)
            if (tokens.isEmpty()) return false
            val haystack = "${place.name} ${place.address}".lowercase(Locale.US)
            val required = if (tokens.size >= 2) 2 else 1
            return tokens.count { haystack.contains(it) } >= required
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var captureManager: ScreenCaptureManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val expanded = mutableStateOf(false)
    private var overlayView: OverlayViewHost? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var captureInProgress = false
    private var dragRemainderX = 0f
    private var dragRemainderY = 0f
    private var foregroundWatcher: Job? = null
    private var usageQueryEnd = 0L
    private var lastForegroundPackage: String? = null
    private var overlayVisible = true

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        @Suppress("DEPRECATION")
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        captureManager = ScreenCaptureManager(applicationContext)
        if (!startAsForeground()) {
            stopSelf()
            return
        }
        OverlayStatusRepository.setRunning(true)
        addOverlayView()
        startInDriveWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CAPTURE -> {
                if (captureInProgress) {
                    OverlayStatusRepository.setMessage("A screen read is already in progress. Please wait.")
                    return START_NOT_STICKY
                }
                val command = intent ?: return START_NOT_STICKY
                val resultCode = command.getIntExtra(EXTRA_RESULT_CODE, -1)
                val data = IntentCompat.getParcelableExtra(command, EXTRA_CAPTURE_DATA, Intent::class.java)
                if (resultCode == -1 || data == null) {
                    requestCaptureConsent()
                } else {
                    try {
                        // Android 14 requires the mediaProjection foreground type
                        // to be active before getMediaProjection() is called.
                        upgradeForegroundType(includeProjection = true)
                        captureManager.setProjection(resultCode, data)
                        OverlayStatusRepository.setCaptureAuthorized(true)
                        processCapture()
                    } catch (e: SecurityException) {
                        OverlayStatusRepository.setCaptureAuthorized(false)
                        RideSessionRepository.setError(
                            "Android blocked screen capture because the foreground service type was invalid. " +
                                "Restart the overlay and try again."
                        )
                    }
                }
            }
            ACTION_REQUEST_CAPTURE -> requestCaptureConsent()
            ACTION_EXPAND -> {
                expanded.value = true
                overlayVisible = true
                overlayView?.visibility = View.VISIBLE
                refreshOverlayLayout()
            }
            ACTION_CALCULATE -> CalculationCoordinator.calculate(this)
            ACTION_MANUAL, ACTION_MAP -> openApp("map")
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        clampPosition()
        val view = overlayView
        val params = layoutParams
        if (view != null && params != null) {
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
                // View was removed during the configuration change.
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        foregroundWatcher?.cancel()
        foregroundWatcher = null
        releaseOverlay()
        captureManager.release()
        OverlayStatusRepository.setRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val overlay = NotificationChannel(
            OVERLAY_CHANNEL,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = getString(R.string.overlay_channel_description) }
        val capture = NotificationChannel(
            CAPTURE_CHANNEL,
            getString(R.string.capture_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply { description = getString(R.string.capture_channel_description) }
        manager.createNotificationChannel(overlay)
        manager.createNotificationChannel(capture)
    }

    private fun overlayNotification(): Notification = NotificationCompat.Builder(this, OVERLAY_CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_notify)
        .setContentTitle(getString(R.string.overlay_notification_title))
        .setContentText(getString(R.string.overlay_notification_text))
        .setContentIntent(appPendingIntent("home"))
        .setOngoing(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()

    private fun startAsForeground(): Boolean {
        return try {
            upgradeForegroundType(includeProjection = false)
            true
        } catch (e: Exception) {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, overlayNotification(), 0)
                true
            } catch (fallback: Exception) {
                OverlayStatusRepository.setMessage(
                    "Foreground service could not start. Check notification permission and battery settings."
                )
                false
            }
        }
    }

    private fun upgradeForegroundType(includeProjection: Boolean) {
        val hasLocation = PermissionHelper.hasLocationPermission(this)
        val type = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> 0
            includeProjection && hasLocation ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            includeProjection -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            hasLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, overlayNotification(), type)
    }

    private fun addOverlayView() {
        if (overlayView != null) return
        val view = OverlayViewHost(this)
        view.setOverlayContent {
            val session by RideSessionRepository.session.collectAsState()
            val format by SettingsRepository.distanceFormat().collectAsState(DistanceFormat.KM)
            val alpha by SettingsRepository.overlayAlpha().collectAsState(0.94f)
            val bubbleSize by SettingsRepository.bubbleSizeDp().collectAsState(56f)
            OverlayUi(
                expanded = expanded.value,
                session = session,
                format = format,
                alpha = alpha,
                bubbleSizeDp = bubbleSize,
                onAction = { handleAction(it) },
                onDrag = { dx, dy -> moveOverlay(dx, dy) }
            )
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        val prefs = getSharedPreferences(PREFS_POSITION, Context.MODE_PRIVATE)
        params.x = prefs.getInt("x", 24)
        params.y = prefs.getInt("y", 180)

        try {
            windowManager.addView(view, params)
            overlayView = view
            layoutParams = params
            clampPosition()
        } catch (e: Exception) {
            OverlayStatusRepository.setMessage("Overlay could not be displayed: ${e.message}")
            OverlayStatusRepository.setRunning(false)
            stopSelf()
        }
    }

    private fun moveOverlay(dx: Float, dy: Float) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        dragRemainderX += dx
        dragRemainderY += dy
        val stepX = dragRemainderX.roundToInt()
        val stepY = dragRemainderY.roundToInt()
        if (stepX == 0 && stepY == 0) return
        dragRemainderX -= stepX
        dragRemainderY -= stepY
        params.x += stepX
        params.y += stepY
        clampPosition()
        try {
            windowManager.updateViewLayout(view, params)
            getSharedPreferences(PREFS_POSITION, Context.MODE_PRIVATE).edit()
                .putInt("x", params.x).putInt("y", params.y).apply()
        } catch (_: Exception) {
            // View was removed during rotation; next clamp restores it.
        }
    }

    private fun clampPosition() {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds
        } else {
            @Suppress("DEPRECATION")
            android.graphics.Rect().apply {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getMetrics(metrics)
                set(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
        }
        val density = resources.displayMetrics.density
        // The Compose window may not have remeasured yet right after expanding,
        // so use a conservative size to keep the whole panel on screen.
        val estimatedWidth = if (expanded.value) (320f * density).toInt() else (72f * density).toInt()
        val estimatedHeight = if (expanded.value) (420f * density).toInt() else (72f * density).toInt()
        val width = maxOf(view.width, estimatedWidth)
        val height = maxOf(view.height, estimatedHeight)
        params.x = params.x.coerceIn(0, (bounds.width() - width).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (bounds.height() - height).coerceAtLeast(0))
    }

    private fun refreshOverlayLayout() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        view.postDelayed({
            if (overlayView !== view) return@postDelayed
            clampPosition()
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
                // View is being removed.
            }
        }, 60L)
    }

    /**
     * Shows the bubble only while inDrive is the foreground app. This uses the
     * one-time "Usage access" permission; no screen content or history is read.
     */
    private fun startInDriveWatcher() {
        foregroundWatcher = serviceScope.launch {
            while (isActive) {
                val intervalMs = refreshForegroundVisibility()
                delay(intervalMs)
            }
        }
    }

    private suspend fun refreshForegroundVisibility(): Long {
        if (!PermissionHelper.hasUsageAccess(this@OverlayService)) {
            // Without usage access the bubble stays available over all
            // apps; re-check so granting it later works without restart.
            setOverlayVisible(true)
            return 3000L
        }
        val foreground = withContext(Dispatchers.IO) { currentForegroundPackage() }
        val inDrive = foreground == null || PermissionHelper.isInDrivePackage(foreground)
        setOverlayVisible(inDrive)
        return 1500L
    }

    private fun currentForegroundPackage(): String? {
        val manager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return lastForegroundPackage
        val now = System.currentTimeMillis()
        val from = if (usageQueryEnd == 0L) now - 10_000L else usageQueryEnd
        val events = manager.queryEvents(from, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val resumed = event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
            val pkg = event.packageName
            // Ignore SystemUI so permission dialogs, notification shade, or volume
            // panels do not hide the overlay while the rider stays in inDrive.
            if (resumed && !pkg.isNullOrBlank() && pkg != "com.android.systemui") {
                lastForegroundPackage = pkg
            }
        }
        usageQueryEnd = now
        return lastForegroundPackage
    }

    private fun setOverlayVisible(visible: Boolean) {
        if (captureInProgress) return
        val view = overlayView ?: return
        if (overlayVisible == visible) return
        overlayVisible = visible
        if (!visible) {
            expanded.value = false
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            refreshOverlayLayout()
        }
    }

    private fun handleAction(action: OverlayAction) {
        when (action) {
            OverlayAction.TOGGLE -> {
                expanded.value = !expanded.value
                refreshOverlayLayout()
            }
            OverlayAction.MINIMIZE -> {
                expanded.value = false
                refreshOverlayLayout()
            }
            OverlayAction.CLOSE -> stopSelf()
            OverlayAction.CAPTURE -> {
                when {
                    captureInProgress ->
                        OverlayStatusRepository.setMessage("A screen read is already in progress. Please wait.")
                    !captureManager.isAuthorized -> requestCaptureConsent()
                    else -> processCapture()
                }
            }
            OverlayAction.CALCULATE -> CalculationCoordinator.calculate(this)
            OverlayAction.MANUAL, OverlayAction.MAP -> openApp("map")
        }
    }

    private fun processCapture() {
        if (captureInProgress) {
            OverlayStatusRepository.setMessage("A screen read is already in progress. Please wait.")
            return
        }
        captureInProgress = true
        NotificationManagerCompat.from(this).cancel(CAPTURE_NOTIFICATION_ID)
        serviceScope.launch {
            val overlay = overlayView
            try {
                if (!SettingsRepository.isOcrEnabled()) {
                    captureManager.release()
                    OverlayStatusRepository.setCaptureAuthorized(false)
                    try {
                        upgradeForegroundType(includeProjection = false)
                    } catch (_: Exception) {
                        // Keep the current foreground type if Android refuses a downgrade.
                    }
                    RideSessionRepository.setError(ErrorMessages.OCR_DISABLED)
                    return@launch
                }
                RideSessionRepository.update { copy(message = "Reading this screen on your device…", error = null) }
                // Do not let our own panel cover the pickup/drop-off text that
                // we are about to read.
                overlay?.visibility = View.GONE
                delay(180L)
                val bitmap = captureManager.captureOnce()
                // Android 14 allows exactly one virtual display per consent.
                // Release the projection immediately after the bitmap is read.
                captureManager.release()
                OverlayStatusRepository.setCaptureAuthorized(false)
                try {
                    upgradeForegroundType(includeProjection = false)
                } catch (_: Exception) {
                    // Keep the current foreground type if Android refuses a downgrade.
                }
                if (bitmap == null) {
                    RideSessionRepository.setError(ErrorMessages.OCR_FAILED)
                    return@launch
                }
                try {
                    val result = OCRManager.recognize(bitmap)
                    RideSessionRepository.setOcr(result)
                    RideSessionRepository.setMessage(result.confidenceNote)
                    if (!tryAutoCalculate(result)) {
                        openCaptureReview()
                    }
                } catch (e: Exception) {
                    RideSessionRepository.setError(ErrorMessages.OCR_FAILED + " " + (e.message ?: ""))
                } finally {
                    bitmap.recycle()
                }
            } finally {
                // Re-evaluate foreground app after consent/capture so returning to
                // inDrive shows the bubble or calculated panel immediately.
                captureInProgress = false
                refreshForegroundVisibility()
                overlay?.visibility = if (overlayVisible) View.VISIBLE else View.GONE
            }
        }
    }

    /**
     * If OCR found both addresses and each one resolves to a single confident
     * match, calculate immediately and keep the rider in inDrive. Ambiguous or
     * missing matches fall back to the review screen, so locations are never
     * invented or guessed silently.
     */
    private suspend fun tryAutoCalculate(result: OcrResult): Boolean {
        if (!SettingsRepository.isAutoCalculateEnabled()) return false
        val pickupQuery = result.pickupGuess?.trim().orEmpty()
        val dropoffQuery = result.dropoffGuess?.trim().orEmpty()
        if (pickupQuery.length < 3 || dropoffQuery.length < 3) return false

        RideSessionRepository.setMessage("Finding the detected pickup and drop-off…")
        return try {
            val pickupResults = withContext(Dispatchers.IO) {
                GeocodingManager.search(pickupQuery, limit = 3)
            }
            val dropoffResults = withContext(Dispatchers.IO) {
                GeocodingManager.search(dropoffQuery, limit = 3)
            }
            val pickup = pickupResults.singleOrNull()?.takeIf { matchesQuery(pickupQuery, it) }
            val dropoff = dropoffResults.singleOrNull()?.takeIf { matchesQuery(dropoffQuery, it) }
            if (pickup == null || dropoff == null) {
                RideSessionRepository.setMessage(
                    "Detected addresses need a quick check. Confirm them on the next screen."
                )
                false
            } else {
                RideSessionRepository.setPickup(pickup)
                RideSessionRepository.setDropoff(dropoff)
                RideSessionRepository.setMessage("Calculating road distance…")
                overlayVisible = true
                expanded.value = true
                refreshOverlayLayout()
                CalculationCoordinator.calculate(this)
                true
            }
        } catch (_: Exception) {
            RideSessionRepository.setMessage(
                "Could not confirm the detected addresses. Check them on the next screen."
            )
            false
        }
    }

    private fun requestCaptureConsent() {
        val intent = Intent(this, CaptureConsentActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            startActivity(intent)
            val msg = "Authorize the one-time screen capture in the dialog."
            OverlayStatusRepository.setMessage(msg)
            RideSessionRepository.setMessage(msg)
            return
        } catch (_: Exception) {
            // Background activity launch blocked on this device; fall back to notification.
        }

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pendingIntent = PendingIntent.getActivity(this, 2, intent, flags)
        val notification = NotificationCompat.Builder(this, CAPTURE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        if (PermissionHelper.hasNotificationPermission(this)) {
            try {
                NotificationManagerCompat.from(this).notify(CAPTURE_NOTIFICATION_ID, notification)
                val msg = "Tap the notification to authorize a one-time screen capture."
                OverlayStatusRepository.setMessage(msg)
                RideSessionRepository.setMessage(msg)
                return
            } catch (_: SecurityException) {
                // Handled below.
            }
        }
        val fallbackMsg = "Allow notifications or display-over-other-apps to authorize screen capture."
        OverlayStatusRepository.setMessage(fallbackMsg)
        RideSessionRepository.setError(fallbackMsg)
    }

    private fun openCaptureReview() {
        val intent = Intent(this, com.ridedistance.app.capture.CaptureReviewActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            notifyCaptureReview(intent)
        }
    }

    private fun notifyCaptureReview(intent: Intent) {
        if (!PermissionHelper.hasNotificationPermission(this)) {
            OverlayStatusRepository.setMessage("Screen read finished. Open RideDistance to confirm locations.")
            return
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pendingIntent = PendingIntent.getActivity(this, 4, intent, flags)
        val notification = NotificationCompat.Builder(this, CAPTURE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle("Screen read ready")
            .setContentText("Tap to confirm pickup and drop-off.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(this).notify(CAPTURE_NOTIFICATION_ID + 1, notification)
        } catch (_: SecurityException) {
            OverlayStatusRepository.setMessage("Screen read finished. Open RideDistance to confirm locations.")
        }
    }

    private fun openApp(route: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            OverlayStatusRepository.setMessage("Open RideDistance from your launcher to use this feature.")
        }
    }

    private fun appPendingIntent(route: String): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(this, 3, intent, flags)
    }

    private fun releaseOverlay() {
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // Already removed by the system.
            }
            view.destroy()
        }
        overlayView = null
        layoutParams = null
        expanded.value = false
    }
}
