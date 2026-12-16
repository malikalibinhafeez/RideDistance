package com.ridedistance.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ridedistance.app.MainActivity
import com.ridedistance.app.R
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.autodetect.OcrModuleInstaller
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.DistanceFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "com.ridedistance.app.overlay.START"
        const val ACTION_STOP = "com.ridedistance.app.overlay.STOP"

        private const val OVERLAY_CHANNEL = "overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val PREFS_POSITION = "overlay_position"

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }


    }

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val expanded = mutableStateOf(false)
    private var overlayView: OverlayViewHost? = null
    private var foregroundStarted = false
    private var layoutParams: WindowManager.LayoutParams? = null
    // Authoritative overlay position as floats; layoutParams.x/y are the
    // rounded ints derived from these. Accumulating drag deltas here (not
    // via per-event toInt() on params) keeps sub-pixel motion.
    private var overlayX = 24f
    private var overlayY = 180f

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        windowManager = getSystemService(WindowManager::class.java)
        if (!startAsForeground()) {
            stopSelf()
            return
        }
        foregroundStarted = true
        OverlayStatusRepository.setRunning(true)
        // Ask Play to fetch the OCR model now, at shift start, so
        // the first offer's map bubble can be read immediately.
        OcrModuleInstaller.requestInstall(this)
        addOverlayView()
        // The panel never auto-opens: auto-detect updates the
        // session (bubble badge) silently and the rider taps the
        // bubble to expand. Only minimise is requested externally,
        // when the offer screen goes away.
        serviceScope.launch {
            var first = true
            OverlayStatusRepository.expandRequests.collect {
                if (first) {
                    first = false
                } else {
                    expanded.value = true
                    refreshOverlayLayout()
                }
            }
        }
        serviceScope.launch {
            OverlayStatusRepository.hiddenForScreenshot.collect { hidden ->
                overlayView?.visibility =
                    if (hidden) android.view.View.GONE
                    else android.view.View.VISIBLE
            }
        }
        serviceScope.launch {
            var first = true
            OverlayStatusRepository.minimizeRequests.collect {
                if (first) {
                    first = false
                } else {
                    expanded.value = false
                    refreshOverlayLayout()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // ACTION_START (and any restart): if the bubble is missing
                // (e.g. an earlier addView failed), try to show it again
                // instead of leaving a foreground service with no overlay.
                if (foregroundStarted && overlayView == null) addOverlayView()
            }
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
        releaseOverlay()
        OverlayStatusRepository.setHiddenForScreenshot(false)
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
        manager.createNotificationChannel(overlay)
    }

    private fun overlayNotification(): Notification = NotificationCompat.Builder(this, OVERLAY_CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_notify)
        .setContentTitle(getString(R.string.overlay_notification_title))
        .setContentText(getString(R.string.overlay_notification_text))
        .setContentIntent(appPendingIntent())
        .setOngoing(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()

    private fun startAsForeground(): Boolean {
        return try {
            // Idle floating overlay: specialUse is the only type that
            // covers it. Passing type 0 on Android 14+ would claim every
            // manifest type, so always pass the explicit type there.
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, overlayNotification(), type)
            true
        } catch (e: Exception) {
            OverlayStatusRepository.setMessage(
                "Foreground service could not start. Check notification permission and battery settings."
            )
            false
        }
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
                onDrag = { dx, dy -> moveOverlay(dx, dy) },
                onDragEnd = { persistOverlayPosition() }
            )
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        val prefs = getSharedPreferences(PREFS_POSITION, Context.MODE_PRIVATE)
        overlayX = prefs.getInt("x", 24).toFloat()
        overlayY = prefs.getInt("y", 180).toFloat()
        params.x = overlayX.roundToInt()
        params.y = overlayY.roundToInt()

        try {
            windowManager.addView(view, params)
            overlayView = view
            layoutParams = params
            clampPosition()
        } catch (e: Exception) {
            // Do not leave a zombie foreground service (notification, no
            // bubble) that Start cannot recover: tear the view down and stop.
            try {
                view.destroy()
            } catch (_: Exception) {
                // View host may already be partially destroyed.
            }
            OverlayStatusRepository.setMessage("Overlay could not be displayed: ${e.message}")
            OverlayStatusRepository.setHiddenForScreenshot(false)
        OverlayStatusRepository.setRunning(false)
            stopSelf()
        }
    }

    private fun moveOverlay(dx: Float, dy: Float) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        // Accumulate in float; clampPosition() rounds into params.x/y.
        // No SharedPreferences write here: persisting on every move event
        // is wasteful — persistOverlayPosition() runs once on drag end.
        overlayX += dx
        overlayY += dy
        clampPosition()
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
            // View was removed during rotation; next clamp restores it.
        }
    }

    private fun persistOverlayPosition() {
        val params = layoutParams ?: return
        getSharedPreferences(PREFS_POSITION, Context.MODE_PRIVATE).edit()
            .putInt("x", params.x).putInt("y", params.y).apply()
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
        val estimatedWidth = if (expanded.value) (288f * density).toInt() else (88f * density).toInt()
        val estimatedHeight = if (expanded.value) (380f * density).toInt() else (104f * density).toInt()
        val width = maxOf(view.width, estimatedWidth)
        val height = maxOf(view.height, estimatedHeight)
        // Clamp the float position (so a drag past the edge does not build
        // up hidden overshoot) and derive the int layout params from it.
        overlayX = overlayX.coerceIn(0f, (bounds.width() - width).coerceAtLeast(0).toFloat())
        overlayY = overlayY.coerceIn(0f, (bounds.height() - height).coerceAtLeast(0).toFloat())
        params.x = overlayX.roundToInt()
        params.y = overlayY.roundToInt()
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
        }
    }

    private fun appPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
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

