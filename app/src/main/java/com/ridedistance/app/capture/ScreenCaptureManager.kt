package com.ridedistance.app.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer

/**
 * Never starts capture on its own. A MediaProjection instance is supplied only
 * after the user approves the system consent dialog.
 */
class ScreenCaptureManager(private val context: Context) {
    private val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private val captureMutex = Mutex()

    val isAuthorized: Boolean get() = projection != null

    fun createConsentIntent(): Intent = projectionManager.createScreenCaptureIntent()

    fun setProjection(resultCode: Int, data: Intent) {
        release()
        val granted = projectionManager.getMediaProjection(resultCode, data)
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                projection = null
                projectionCallback = null
            }
        }
        granted.registerCallback(callback, Handler(Looper.getMainLooper()))
        projection = granted
        projectionCallback = callback
    }

    fun release() {
        val active = projection
        val callback = projectionCallback
        projection = null
        projectionCallback = null
        if (active != null) {
            try {
                if (callback != null) active.unregisterCallback(callback)
            } catch (_: Exception) {
                // Callback may already be gone.
            }
            try {
                active.stop()
            } catch (_: Exception) {
                // Consent may already have been revoked.
            }
        }
    }

    suspend fun captureOnce(): Bitmap? = captureMutex.withLock {
        captureOnceInternal()
    }

    private suspend fun captureOnceInternal(): Bitmap? = withContext(Dispatchers.IO) {
        val active = projection ?: return@withContext null
        val (width, height) = captureSize()
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val thread = HandlerThread("rd-capture").apply { start() }
        val handler = Handler(thread.looper)
        val imageReady = CompletableDeferred<Bitmap>()
        var virtualDisplay: VirtualDisplay? = null

        reader.setOnImageAvailableListener({ imageReader ->
            val image = imageReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (!imageReady.isCompleted) imageReady.complete(image.copyToBitmap())
            } catch (error: Exception) {
                imageReady.completeExceptionally(error)
            } finally {
                image.close()
            }
        }, handler)

        try {
            virtualDisplay = active.createVirtualDisplay(
                "RideDistanceScreenRead",
                width,
                height,
                context.resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            withTimeout(6_000L) { imageReady.await() }
        } catch (_: TimeoutCancellationException) {
            null
        } catch (_: SecurityException) {
            // Consent was revoked or the foreground service type was not valid.
            projection = null
            null
        } catch (_: Exception) {
            null
        } finally {
            virtualDisplay?.release()
            reader.setOnImageAvailableListener(null, null)
            reader.close()
            thread.quitSafely()
        }
    }

    private fun captureSize(): Pair<Int, Int> {
        @Suppress("DEPRECATION")
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val displayContext = if (defaultDisplay != null) {
                context.createDisplayContext(defaultDisplay)
            } else {
                context
            }
            val wm = displayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val rect = wm.maximumWindowMetrics.bounds
            rect.width() to rect.height()
        } else {
            val metrics = DisplayMetrics()
            if (defaultDisplay != null) {
                @Suppress("DEPRECATION")
                defaultDisplay.getRealMetrics(metrics)
            } else {
                @Suppress("DEPRECATION")
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.defaultDisplay.getRealMetrics(metrics)
            }
            metrics.widthPixels to metrics.heightPixels
        }
        val maxWidth = 1080
        val scale = (maxWidth.toFloat() / bounds.first.coerceAtLeast(1)).coerceAtMost(1f)
        val width = (bounds.first * scale).toInt().coerceAtLeast(1)
        val height = (bounds.second * scale).toInt().coerceAtLeast(1)
        return width to height
    }

    private fun android.media.Image.copyToBitmap(): Bitmap {
        val plane = planes.firstOrNull() ?: error("Empty capture image")
        val buffer: ByteBuffer = plane.buffer
        buffer.rewind()
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride == 4 && rowStride == width * 4 && bytes.size >= width * height * 4) {
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes, 0, width * height * 4))
            return bitmap
        }

        val outBuffer = ByteBuffer.allocate(width * height * 4)
        if (pixelStride == 4) {
            val rowSize = width * 4
            for (row in 0 until height) {
                val start = row * rowStride
                val available = (bytes.size - start).coerceAtLeast(0)
                if (available >= rowSize) {
                    outBuffer.put(bytes, start, rowSize)
                } else {
                    if (available > 0) outBuffer.put(bytes, start, available)
                    val remaining = rowSize - available
                    for (i in 0 until remaining) outBuffer.put(0)
                }
            }
        } else {
            val step = pixelStride.coerceAtLeast(4)
            for (row in 0 until height) {
                val rowStart = row * rowStride
                for (col in 0 until width) {
                    val idx = rowStart + col * step
                    if (idx + 4 <= bytes.size) {
                        outBuffer.put(bytes, idx, 4)
                    } else {
                        outBuffer.put(0).put(0).put(0).put(0)
                    }
                }
            }
        }
        outBuffer.rewind()
        bitmap.copyPixelsFromBuffer(outBuffer)
        return bitmap
    }
}
