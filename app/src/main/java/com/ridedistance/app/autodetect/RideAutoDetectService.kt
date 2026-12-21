package com.ridedistance.app.autodetect

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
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
import com.ridedistance.app.data.DetectDiagnostics
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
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

    // Offer currently shown in the panel, and the pending stale-clear
    // when offer markers disappear (rider back on the request list).
    private var publishedOfferKey: String? = null
    private var ocrFailureKey: String? = null
    private var ocrFailureCount = 0
    private var staleClearJob: Job? = null
    private var panelAutoOpen = false
    private var preferredAreas: List<String> = emptyList()
    // Previous offer's numbers, for the stale-value guard in merge.
    private var previousRideMeters: Double? = null
    private var previousPickupMeters: Double? = null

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

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Fetch the OCR model early so the first offer works.
        OcrModuleInstaller.requestInstall(this)
        scope.launch {
            SettingsRepository.panelAutoOpen().collect { panelAutoOpen = it }
        }
        scope.launch {
            SettingsRepository.preferredAreas().collect { preferredAreas = it }
        }
    }

    override fun onInterrupt() {
        // Nothing to interrupt: we never speak or gesture.
    }

    override fun onDestroy() {
        staleClearJob?.cancel()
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

        // Only a single-offer screen may pop/keep the panel. The
        // request list contains fares and "~x km" rows too and used
        // to false-trigger with mixed data. When markers disappear
        // for over a second (offer gone / back to list), clear the
        // stale session and minimise.
        if (!OfferScreenDetector.hasOfferMarkers(lines)) {
            if (publishedOfferKey != null && staleClearJob?.isActive != true) {
                staleClearJob = scope.launch {
                    delay(STALE_CLEAR_MS)
                    publishedOfferKey = null
                    lastKey = null
                    ocrAttemptedKey = null
                    RideSessionRepository.clearRide()
                    OverlayStatusRepository.requestMinimize()
                }
            }
            return
        }
        staleClearJob?.cancel()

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

        // A different offer replaced the one in the panel: clear the
        // old numbers immediately so they never sit next to (or get
        // mixed into) the new offer while OCR runs.
        if (publishedOfferKey != null && publishedOfferKey != offerKey) {
            // Clear only: if the panel is open it stays open and
            // updates in place; if minimised it stays minimised and
            // only the bubble badge changes.
            RideSessionRepository.clearRide()
            publishedOfferKey = null
        }

        val failuresForOffer =
            if (ocrFailureKey == offerKey) ocrFailureCount else 0
        if (OcrSchedulePolicy.shouldSchedule(
                rideMissing = screen.rideMeters == null,
                sdkInt = Build.VERSION.SDK_INT,
                offerKey = offerKey,
                attemptedKey = ocrAttemptedKey,
                failureCountForOffer = failuresForOffer
            )
        ) {
            ocrAttemptedKey = offerKey
            ocrJob?.cancel()
            // Publish what the text tree already gave (fare badge
            // shows immediately), then OCR in the background.
            publish(pickupText, dropoffText, screen, fare)
            publishedOfferKey = offerKey
            DetectDiagnostics.resetForOffer(fare, screen.pickupMeters)
            val prevRide = previousRideMeters
            val prevPickup = previousPickupMeters
            ocrJob = scope.launch {
                // The map bubble is often still animating/rendering
                // when the offer is first detected. Wait, shoot,
                // retry. The overlay hides itself for each shot so
                // the panel/bubble never covers or contaminates it.
                var bubbles: List<OcrBubble>? = null
                var merged = screen
                for (attempt in 0..2) {
                    delay(
                        when (attempt) {
                            0 -> OCR_FIRST_DELAY_MS
                            1 -> OCR_RETRY_DELAY_MS
                            else -> OCR_RETRY2_DELAY_MS
                        }
                    )
                    // Respect the system screenshot interval by
                    // WAITING, never by skipping the offer (the old
                    // detect-time 3s gate + dedupe silently dropped
                    // OCR for whole offers when offers churned).
                    val sinceLast =
                        System.currentTimeMillis() - lastScreenshotAtMs
                    if (sinceLast < SCREENSHOT_MIN_INTERVAL_MS) {
                        delay(SCREENSHOT_MIN_INTERVAL_MS - sinceLast)
                    }
                    if (ocrAttemptedKey != offerKey) return@launch
                    DetectDiagnostics.update {
                        it.copy(
                            stage = "Screenshot attempt ${attempt + 1}",
                            attempts = attempt + 1
                        )
                    }
                    lastScreenshotAtMs = System.currentTimeMillis()
                    bubbles = withTimeoutOrNull(OCR_TIMEOUT_MS) {
                        screenshotOcrBubbles()
                    }
                    if (ocrAttemptedKey != offerKey) return@launch
                    val foundBubbles = bubbles
                    if (foundBubbles != null) {
                        merged = OcrDistanceMerge.merge(
                            screen, foundBubbles, prevRide, prevPickup
                        )
                        DetectDiagnostics.update {
                            it.copy(
                                ocrTokens = describeTokens(foundBubbles),
                                rideMeters = merged.rideMeters,
                                rideSource = if (merged.rideMeters != null)
                                    "OCR bubble" else "none yet",
                                stage = if (merged.rideMeters != null)
                                    "Ride read from bubble"
                                else "OCR ran, no trusted ride token"
                            )
                        }
                        if (merged.rideMeters != null) break
                    }
                }
                if (bubbles == null) {
                    // Screenshot/OCR itself failed (capability,
                    // model, MIUI): record + allow later retries
                    // when the screen updates again, capped.
                    if (ocrFailureKey != offerKey) {
                        ocrFailureKey = offerKey
                        ocrFailureCount = 0
                    }
                    ocrFailureCount++
                    DetectDiagnostics.update {
                        it.copy(
                            stage = "Screenshot/OCR failed " +
                                "(retry $ocrFailureCount/$MAX_OCR_FAILURE_RETRIES)"
                        )
                    }
                    if (ocrFailureCount < MAX_OCR_FAILURE_RETRIES) {
                        ocrAttemptedKey = null
                        lastKey = null
                    }
                    return@launch
                }
                if (merged.rideMeters != null) {
                    lastKey = listOf(
                        normalize(pickupText.orEmpty()),
                        normalize(dropoffText.orEmpty()),
                        fare?.toString().orEmpty(),
                        merged.pickupMeters?.toString().orEmpty(),
                        merged.rideMeters.toString()
                    ).joinToString("|")
                    lastSeenAtMs = System.currentTimeMillis()
                    publish(pickupText, dropoffText, merged, fare)
                    publishedOfferKey = offerKey
                }
            }
            return
        }

        publish(pickupText, dropoffText, screen, fare)
        publishedOfferKey = offerKey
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
        // OCR decimal guard: "7,1 km" read as "71 km" must never
        // reach the panel (device case 2026-12-21).
        val rideMeters = RideDistanceGuard.sanitizeRideMeters(
            screen.pickupMeters, screen.rideMeters, fare
        )
        val complete = screen.pickupMeters != null && rideMeters != null
        RideSessionRepository.setAutoDetected(
            pickupLabel = pickupText,
            dropoffLabel = dropoffText,
            pickupMeters = screen.pickupMeters,
            dropoffMeters = rideMeters,
            farePkr = fare,
            preferredAreaMatch = PreferredAreas.match(dropoffText, preferredAreas),
            message = if (complete) {
                "From inDrive screen."
            } else {
                "From inDrive screen — some numbers not shown yet."
            }
        )
        // No auto-expand by default: the panel opens only when the
        // rider taps the bubble. The session update alone refreshes
        // the bubble badge (and the panel, if open). Riders who
        // enable "Panel auto-open" in Settings get the old behaviour.
        if (panelAutoOpen) OverlayStatusRepository.requestExpand()
        screen.pickupMeters?.let { previousPickupMeters = it }
        rideMeters?.let { previousRideMeters = it }
        if (rideMeters != null) {
            DetectDiagnostics.update {
                it.copy(
                    stage = "Ride read from screen text",
                    farePkr = fare,
                    pickupMeters = screen.pickupMeters,
                    rideMeters = rideMeters,
                    rideSource = "text"
                )
            }
        }
    }

    private fun describeTokens(bubbles: List<OcrBubble>): String {
        val tokens = bubbles.flatMap { bubble ->
            bubble.lines.flatMap { line ->
                Regex("""(?<![\d.,])(\d+(?:[.,]\d+)?)\s*(km|m)\b""", RegexOption.IGNORE_CASE)
                    .findAll(line).map { m ->
                        m.value.replace(" ", "") + "@" + bubble.color.name
                    }
            }
        }.distinct()
        return if (tokens.isEmpty()) "no distance tokens"
        else tokens.joinToString(", ")
    }

    /**
     * One screenshot of the current display, OCR'd on-device into
     * text blocks tagged with their bubble background colour (blue
     * pickup bubble vs yellow-green ride bubble). Null when the
     * screenshot/OCR itself failed (e.g. model not downloaded yet),
     * so the caller can retry on a later screen update; an empty
     * list means OCR ran and found nothing. The bitmap is recycled
     * here and never stored or sent anywhere. Only the top part of
     * the screen is OCR'd: the map and its bubbles live there.
     */
    private suspend fun screenshotOcrBubbles(): List<OcrBubble>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        // Hide our own overlay first: panel/bubble over the map
        // bubble was the common cause of blank/wrong OCR (dimmed
        // lime below colour thresholds + panel numbers read back).
        OverlayStatusRepository.setHiddenForScreenshot(true)
        val bitmap = try {
            delay(OVERLAY_HIDE_SETTLE_MS)
            takeScreenshotBitmap()
        } finally {
            OverlayStatusRepository.setHiddenForScreenshot(false)
        } ?: return null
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
            val first = recognizeBubbles(cropped) ?: return null
            val foundRideBubble = first.any {
                it.color == BubbleColor.YELLOW_GREEN
            }
            if (foundRideBubble) return first
            // Small bubble text is the usual OCR miss; one retry on
            // an upscaled copy before giving up for this offer.
            val scaled = try {
                Bitmap.createScaledBitmap(
                    cropped, cropped.width * 2, cropped.height * 2, true
                )
            } catch (_: Exception) {
                null
            } ?: return first
            try {
                val second = recognizeBubbles(scaled) ?: return first
                return if (second.any {
                        it.color == BubbleColor.YELLOW_GREEN
                    }
                ) {
                    second
                } else {
                    first
                }
            } finally {
                scaled.recycle()
            }
        } finally {
            if (cropped !== bitmap) cropped.recycle()
            bitmap.recycle()
        }
    }

    /**
     * Majority bubble colour inside (and just around) an OCR block's
     * bounding box. The bubble background fills the box behind the
     * text, so sampling a grid and counting blue vs yellow-green
     * pixels separates the two bubbles reliably; map colours behind
     * a stray text block classify as OTHER.
     */
    private fun sampleBubbleColor(bitmap: Bitmap, box: Rect?): BubbleColor {
        if (box == null) return BubbleColor.OTHER
        val padX = (box.width() * 0.15f).toInt().coerceAtLeast(4)
        val padY = (box.height() * 0.25f).toInt().coerceAtLeast(4)
        val left = (box.left - padX).coerceIn(0, bitmap.width - 1)
        val right = (box.right + padX).coerceIn(left + 1, bitmap.width)
        val top = (box.top - padY).coerceIn(0, bitmap.height - 1)
        val bottom = (box.bottom + padY).coerceIn(top + 1, bitmap.height)
        var blue = 0
        var yellowGreen = 0
        var sampled = 0
        val stepX = ((right - left) / 24).coerceAtLeast(1)
        val stepY = ((bottom - top) / 24).coerceAtLeast(1)
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                when (BubbleColorClassifier.classify(
                    android.graphics.Color.red(pixel),
                    android.graphics.Color.green(pixel),
                    android.graphics.Color.blue(pixel)
                )) {
                    BubbleColor.BLUE -> blue++
                    BubbleColor.YELLOW_GREEN -> yellowGreen++
                    BubbleColor.OTHER -> Unit
                }
                sampled++
                x += stepX
            }
            y += stepY
        }
        if (sampled == 0) return BubbleColor.OTHER
        // Require a clear majority of the sampled area, not a few
        // stray map pixels.
        return when {
            blue > yellowGreen && blue * 6 >= sampled -> BubbleColor.BLUE
            yellowGreen > blue && yellowGreen * 6 >= sampled ->
                BubbleColor.YELLOW_GREEN
            else -> BubbleColor.OTHER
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
                            DetectDiagnostics.update {
                                it.copy(
                                    screenshot = if (bitmap != null) "ok"
                                    else "bitmap decode failed"
                                )
                            }
                            if (continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap?.recycle()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            // Was silently swallowed for a day of
                            // device tests; now surfaced in debug.
                            DetectDiagnostics.update {
                                it.copy(
                                    screenshot = "FAILED code $errorCode " +
                                        screenshotErrorName(errorCode)
                                )
                            }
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

    private suspend fun recognizeBubbles(
        bitmap: Bitmap
    ): List<OcrBubble>? = suspendCancellableCoroutine { continuation ->
        try {
            val client = recognizer ?: TextRecognition.getClient(
                TextRecognizerOptions.DEFAULT_OPTIONS
            ).also { recognizer = it }
            client.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    if (continuation.isActive) {
                        // Line-level: whole-block boxes merge the
                        // bubble with map labels, diluting the
                        // colour sample to OTHER.
                        continuation.resume(
                            text.textBlocks.flatMap { block ->
                                val blockMinutes = block.lines.any {
                                    it.text.contains("min", true)
                                }
                                block.lines.map { line ->
                                    OcrBubble(
                                        lines = listOf(line.text),
                                        color = sampleBubbleColor(
                                            bitmap, line.boundingBox
                                        ),
                                        blockHasMinutes = blockMinutes
                                    )
                                }
                            }
                        )
                    }
                }
                .addOnFailureListener { e ->
                    // Includes "model not downloaded yet" on first
                    // use; null lets the caller retry later instead
                    // of marking the offer as OCR-done.
                    DetectDiagnostics.update {
                        it.copy(
                            ocrModel = "OCR error: " +
                                (e.message ?: e.javaClass.simpleName)
                        )
                    }
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }
        } catch (_: Exception) {
            if (continuation.isActive) continuation.resume(null)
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
        private const val SCREENSHOT_MIN_INTERVAL_MS = 1_100L
        private const val OCR_TIMEOUT_MS = 2_500L
        private const val STALE_CLEAR_MS = 1_000L
        private const val MAX_OCR_FAILURE_RETRIES = 3
        private const val OCR_FIRST_DELAY_MS = 900L
        private const val OCR_RETRY_DELAY_MS = 1_200L
        private const val OCR_RETRY2_DELAY_MS = 1_500L
        private const val OVERLAY_HIDE_SETTLE_MS = 180L
        private const val MAP_CROP_FRACTION = 0.65
        private const val DEDUPE_WINDOW_MS = 2 * 60_000L
        private const val MAX_NODES = 400
        private const val MAX_LINES = 120

        fun screenshotErrorName(code: Int): String = when (code) {
            1 -> "(internal error)"
            2 -> "(no accessibility access — toggle service OFF/ON)"
            3 -> "(interval too short)"
            4 -> "(invalid display)"
            5 -> "(invalid window)"
            else -> ""
        }

        /**
         * Whether the RUNNING service instance actually has the
         * screenshot capability. canTakeScreenshot was added in an
         * update; if the bound instance predates it (service never
         * re-enabled), every screenshot fails with code 2 and Ride
         * stays blank while everything else looks fine.
         */
        @android.annotation.SuppressLint("NewApi")
        fun hasScreenshotCapability(context: Context): Boolean? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
            return try {
                val manager = context.getSystemService(
                    AccessibilityManager::class.java
                ) ?: return null
                val info = manager
                    .getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK
                    )
                    .firstOrNull {
                        it.resolveInfo.serviceInfo.packageName ==
                            context.packageName
                    } ?: return null
                (info.capabilities and
                    AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
            } catch (_: Exception) {
                null
            }
        }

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
