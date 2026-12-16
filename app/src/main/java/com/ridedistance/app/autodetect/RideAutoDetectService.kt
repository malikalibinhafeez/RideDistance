package com.ridedistance.app.autodetect

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Auto-detect, the simple way competitor driver-helper apps do it:
 * when an inDrive ride-offer screen appears, read the numbers inDrive
 * already computed and printed on screen — pickup distance ("558 m"),
 * ride distance ("2,6 km") and fare ("Accept for PKR80") — and pop
 * the overlay panel open with Pickup / Ride / Total / Fare / Rs-per-km.
 *
 * No geocoding, no routing, no GPS, no network: the panel fills
 * from screen text alone. (An earlier version geocoded the
 * addresses first; real inDrive addresses often are not in
 * OpenStreetMap, so that was slow and frequently showed nothing,
 * so those flows were removed entirely.)
 *
 * One exception, learned on a real device (2026-12-16): the ride
 * distance is not screen text at all — inDrive only draws it in the
 * Google Maps bubble ("30 min / 12,9 km") on the map canvas, so it
 * never reaches the accessibility tree. When the text tree gives a
 * fare + pickup but no ride distance, this service takes ONE
 * screenshot of the offer screen (Android 11+, before the panel
 * expands over the bubble) and OCRs it on-device with ML Kit's
 * unbundled Latin model to read that bubble. The image is processed
 * in memory, recycled immediately, and never stored or uploaded.
 * Any failure (old Android, model not downloaded yet, screenshot
 * denied) falls back to the partial panel exactly as before.
 *
 * Privacy / scope, deliberately narrow:
 * - The accessibility config restricts events to the inDrive package
 *   only; other apps' windows are never delivered to this service.
 * - It only acts while the floating overlay is running (the rider
 *   started it for this shift). Overlay stopped = nothing is read.
 * - Nothing read here is logged, stored or sent anywhere; the result
 *   lives only in the in-memory ride session.
 * - It never taps, accepts, rejects or otherwise interacts with inDrive.
 */
class RideAutoDetectService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var debounceJob: Job? = null

    // Dedupe: inDrive fires content-changed events constantly (fare
    // countdown, map movement). The key is everything the panel shows
    // (addresses + fare + both distances), so the same offer staying
    // on screen is shown once, while a changed fare or a distance
    // bubble appearing late updates the panel. The same offer seen
    // again after being gone for a while shows again.
    private var lastKey: String? = null
    private var lastSeenAtMs = 0L

    // Screenshot-OCR throttle: at most one attempt per offer (keyed by
    // addresses + fare + pickup), and never more often than every
    // few seconds even if offers churn.
    private var ocrAttemptedKey: String? = null
    private var lastScreenshotAtMs = 0L
    private var ocrJob: Job? = null
    private var recognizer: TextRecognizer? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != INDRIVE_PACKAGE) return
        // Only while the rider has the overlay running; see class doc.
        if (!OverlayStatusRepository.isRunning.value) return

        // Debounce: wait for the window to settle (offer screens animate
        // in and update in bursts) before reading the node tree once.
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            detect()
        }
    }

    override fun onInterrupt() {
        // Nothing to interrupt: we never speak or gesture.
    }

    override fun onDestroy() {
        ocrJob?.cancel()
        scope.cancel()
        recognizer?.close()
        recognizer = null
        super.onDestroy()
    }

    private fun detect() {
        if (!OverlayStatusRepository.isRunning.value) return
        val root = rootInActiveWindow ?: return
        val lines = try {
            collectLines(root)
        } finally {
            recycle(root)
        }
        if (lines.isEmpty()) return

        // Everything comes from the screen text, synchronously: no
        // network, GPS or geocoding between the offer appearing and
        // the panel showing numbers.
        val parsed = RideTextParser.parseLines(lines)
        val pickupText = parsed.pickupGuess
        val dropoffText = parsed.dropoffGuess
        val screen = ScreenDistanceParser.parse(lines)
        val fare = FareParser.parse(lines)

        // Offer-screen signature: a fare plus at least one distance
        // bubble, or an explicitly labelled address pair with both
        // bubbles. Anything else (history, saved places, chat) is
        // left alone instead of popping the panel open.
        val hasDistance = screen.pickupMeters != null || screen.rideMeters != null
        val isOffer = (fare != null && hasDistance) ||
            (parsed.labelledPair && screen.pickupMeters != null && screen.rideMeters != null)
        if (!isOffer) return
        if (pickupText != null && dropoffText != null &&
            normalize(pickupText) == normalize(dropoffText)
        ) {
            return
        }

        val key = listOf(
            normalize(pickupText.orEmpty()),
            normalize(dropoffText.orEmpty()),
            fare?.toString().orEmpty(),
            screen.pickupMeters?.toString().orEmpty(),
            screen.rideMeters?.toString().orEmpty()
        ).joinToString("|")
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastSeenAtMs < DEDUPE_WINDOW_MS) {
            lastSeenAtMs = now
            return
        }
        lastKey = key
        lastSeenAtMs = now

        // Ride distance missing from the text tree (the normal case:
        // it only exists in the map bubble) -> one screenshot + OCR
        // attempt BEFORE expanding, so the panel does not cover the
        // bubble. The panel then opens with the merged numbers, or
        // with the partial numbers if OCR fails/times out.
        val offerKey = listOf(
            normalize(pickupText.orEmpty()),
            normalize(dropoffText.orEmpty()),
            fare?.toString().orEmpty(),
            screen.pickupMeters?.toString().orEmpty()
        ).joinToString("|")
        if (screen.rideMeters == null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            offerKey != ocrAttemptedKey &&
            now - lastScreenshotAtMs >= SCREENSHOT_MIN_INTERVAL_MS
        ) {
            ocrAttemptedKey = offerKey
            lastScreenshotAtMs = now
            ocrJob?.cancel()
            ocrJob = scope.launch {
                val ocrLines = withTimeoutOrNull(OCR_TIMEOUT_MS) {
                    screenshotOcrLines()
                }.orEmpty()
                // A newer offer may have replaced this one meanwhile;
                // never overwrite it with stale numbers.
                if (ocrAttemptedKey != offerKey) return@launch
                val merged = OcrDistanceMerge.merge(screen, ocrLines)
                if (merged.rideMeters != null) {
                    // Final key includes the ride leg so the same offer
                    // staying on screen does not re-trigger anything.
                    lastKey = listOf(
                        normalize(pickupText.orEmpty()),
                        normalize(dropoffText.orEmpty()),
                        fare?.toString().orEmpty(),
                        merged.pickupMeters?.toString().orEmpty(),
                        merged.rideMeters.toString()
                    ).joinToString("|")
                    lastSeenAtMs = System.currentTimeMillis()
                }
                publish(pickupText, dropoffText, merged, fare)
            }
            return
        }

        publish(pickupText, dropoffText, screen, fare)
    }

    private fun publish(
        pickupText: String?,
        dropoffText: String?,
        screen: ScreenDistances,
        fare: Int?
    ) {
        if (!OverlayStatusRepository.isRunning.value) return
        // Show whatever was found. A missing leg stays blank with a
        // short note rather than a guessed number.
        val complete = screen.pickupMeters != null && screen.rideMeters != null
        RideSessionRepository.setAutoDetected(
            pickupLabel = pickupText,
            dropoffLabel = dropoffText,
            pickupMeters = screen.pickupMeters,
            dropoffMeters = screen.rideMeters,
            farePkr = fare,
            message = if (complete) {
                "From inDrive screen."
            } else {
                "From inDrive screen — some numbers not shown yet."
            }
        )
        OverlayStatusRepository.requestExpand()
    }

    /**
     * One screenshot of the current display, OCR'd on-device.
     * Returns the recognised lines, or empty on any failure. The
     * bitmap is recycled here and never stored or sent anywhere.
     * Only the top part of the screen is OCR'd: the map (and its
     * distance bubble) lives there, the fare card below is already
     * covered by the text tree.
     */
    private suspend fun screenshotOcrLines(): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val bitmap = takeScreenshotBitmap() ?: return emptyList()
        val cropped = try {
            val height = (bitmap.height * MAP_CROP_FRACTION).toInt()
                .coerceIn(1, bitmap.height)
            if (height < bitmap.height) {
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, height)
            } else {
                bitmap
            }
        } catch (_: Exception) {
            bitmap
        }
        try {
            return recognizeLines(cropped)
        } finally {
            if (cropped !== bitmap) cropped.recycle()
            bitmap.recycle()
        }
    }

    private suspend fun takeScreenshotBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { continuation ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    androidx.core.content.ContextCompat.getMainExecutor(this),
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val buffer = result.hardwareBuffer
                            val bitmap = try {
                                Bitmap.wrapHardwareBuffer(
                                    buffer,
                                    result.colorSpace
                                )?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (_: Exception) {
                                null
                            } finally {
                                buffer.close()
                            }
                            if (continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap?.recycle()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    }
                )
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private suspend fun recognizeLines(bitmap: Bitmap): List<String> =
        suspendCancellableCoroutine { continuation ->
            try {
                val client = recognizer ?: TextRecognition.getClient(
                    TextRecognizerOptions.DEFAULT_OPTIONS
                ).also { recognizer = it }
                client.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { text ->
                        if (continuation.isActive) {
                            continuation.resume(
                                text.textBlocks.flatMap { block ->
                                    block.lines.map { it.text }
                                }
                            )
                        }
                    }
                    .addOnFailureListener {
                        // Includes "model not downloaded yet" on first
                        // use; the partial panel shows as before and a
                        // later offer retries once Play has the model.
                        if (continuation.isActive) {
                            continuation.resume(emptyList())
                        }
                    }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(emptyList())
            }
        }

    /**
     * Visible text + content descriptions in reading order (top, then
     * left). Multi-line node text is split into lines; consecutive
     * duplicates (parent and child carrying the same text) collapse.
     */
    private fun collectLines(root: AccessibilityNodeInfo): List<String> {
        data class Entry(val top: Int, val left: Int, val text: String)

        val entries = mutableListOf<Entry>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        val bounds = Rect()
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val node = stack.removeLast()
            visited++
            try {
                if (node.isVisibleToUser) {
                    node.getBoundsInScreen(bounds)
                    val texts = listOfNotNull(
                        node.text?.toString(),
                        node.contentDescription?.toString()
                    ).distinct()
                    for (raw in texts) {
                        for (line in raw.split('\n')) {
                            val clean = line.replace('\u00A0', ' ').trim()
                            if (clean.isNotEmpty()) {
                                entries.add(Entry(bounds.top, bounds.left, clean))
                            }
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { stack.addLast(it) }
                }
            } finally {
                if (node !== root) recycle(node)
            }
        }
        // Drain anything left over when the node cap was hit.
        while (stack.isNotEmpty()) {
            val leftover = stack.removeLast()
            if (leftover !== root) recycle(leftover)
        }

        val sorted = entries.sortedWith(compareBy({ it.top }, { it.left }))
        val lines = mutableListOf<String>()
        for (entry in sorted) {
            if (lines.lastOrNull() != entry.text) lines.add(entry.text)
        }
        return lines.take(MAX_LINES)
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        // recycle() is a no-op on API 33+ and required hygiene below it.
        try {
            node.recycle()
        } catch (_: Exception) {
            // Already recycled / stale node: nothing to clean up.
        }
    }

    private fun normalize(text: String): String =
        text.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

    companion object {
        const val INDRIVE_PACKAGE = "sinet.startup.inDriver"

        private const val DEBOUNCE_MS = 250L
        private const val SCREENSHOT_MIN_INTERVAL_MS = 3_000L
        private const val OCR_TIMEOUT_MS = 1_500L
        private const val MAP_CROP_FRACTION = 0.65
        private const val DEDUPE_WINDOW_MS = 2 * 60_000L
        private const val MAX_NODES = 400
        private const val MAX_LINES = 120

        /** Whether the rider has enabled this service in Android Settings. */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = ComponentName(context, RideAutoDetectService::class.java)
            val flat = component.flattenToString()
            val short = component.flattenToShortString()
            return enabled.split(':').any { entry ->
                entry.equals(flat, ignoreCase = true) ||
                    entry.equals(short, ignoreCase = true)
            }
        }
    }
}
