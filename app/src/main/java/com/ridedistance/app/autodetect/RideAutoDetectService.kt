package com.ridedistance.app.autodetect

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.ridedistance.app.capture.OCRManager
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Auto-detect, the simple way competitor driver-helper apps do it:
 * when an inDrive ride-offer screen appears, read the numbers inDrive
 * already computed and printed on screen — pickup distance ("558 m"),
 * ride distance ("2,6 km") and fare ("Accept for PKR80") — and pop
 * the overlay panel open with Pickup / Ride / Total / Fare / Rs-per-km.
 *
 * No geocoding, no routing, no GPS, no network, no screenshot/OCR:
 * the panel fills instantly from screen text alone. (An earlier
 * version geocoded the addresses first; real inDrive addresses often
 * are not in OpenStreetMap, so that was slow and frequently showed
 * nothing. Manual Capture/Map flows still geocode, from Home.)
 *
 * Privacy / scope, deliberately narrow:
 * - The accessibility config restricts events to the inDrive package
 *   only; other apps' windows are never delivered to this service.
 * - It only acts while the floating overlay is running (the rider
 *   started it for this shift). Overlay stopped = nothing is read.
 * - Nothing read here is logged, stored or sent anywhere; the result
 *   lives in the in-memory ride session like every other calculation.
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != INDRIVE_PACKAGE) return
        // Only while the rider has the overlay running; see class doc.
        if (!OverlayStatusRepository.isRunning.value) return
        if (RideSessionRepository.session.value.demoMode) return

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
        scope.cancel()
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
        val parsed = OCRManager.parseLines(lines)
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

        // Show whatever was found, immediately. A missing leg stays
        // blank with a short note; when its bubble appears on a later
        // screen update the key changes and the panel refreshes.
        val complete = screen.pickupMeters != null && screen.rideMeters != null
        RideSessionRepository.setAutoDetected(
            pickup = null,
            dropoff = null,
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
