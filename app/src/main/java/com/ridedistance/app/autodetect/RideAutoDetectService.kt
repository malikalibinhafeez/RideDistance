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
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.maps.GeocodingManager
import com.ridedistance.app.routing.CalculationCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Auto-detect: when an inDrive ride-offer screen appears, read the pickup
 * and drop-off addresses from the window's text and calculate
 * rider -> pickup, pickup -> drop-off and the total automatically, so
 * the overlay panel pops open with the three distances. No tapping
 * Capture, no screenshot, no OCR.
 *
 * Privacy / scope, deliberately narrow:
 * - The accessibility config restricts events to the inDrive package
 *   only; other apps' windows are never delivered to this service.
 * - It only acts while the floating overlay is running (the rider
 *   started it for this shift). Overlay stopped = nothing is read.
 * - Addresses are never logged or stored. They go to the same
 *   geocoding/routing services the manual flow uses, and the result
 *   lives in the in-memory ride session like every other calculation.
 * - It never taps, accepts, rejects or otherwise interacts with inDrive.
 */
class RideAutoDetectService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var debounceJob: Job? = null
    private var detectJob: Job? = null

    // Dedupe: inDrive fires content-changed events constantly (fare
    // countdown, map movement). The key is the two addresses only, so
    // changing fare/ETA text never re-triggers a calculation. A ride
    // that stays on screen keeps refreshing lastSeenAtMs, so it is
    // calculated once; the same addresses offered again after being
    // gone for a while calculate again.
    private var lastKey: String? = null
    private var lastSeenAtMs = 0L
    private var lastAttemptKey: String? = null
    private var lastAttemptAtMs = 0L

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

        val parsed = OCRManager.parseLines(lines)
        val pickupText = parsed.pickupGuess ?: return
        val dropoffText = parsed.dropoffGuess ?: return
        if (normalize(pickupText) == normalize(dropoffText)) return

        // Unlabelled pairs (two bare addresses) need extra evidence this
        // is really a ride-offer screen and not, say, ride history or a
        // list of saved places: a fare must be visible on the same
        // screen. Labelled pairs are explicit enough on their own.
        if (!parsed.labelledPair && !hasFareSignal(lines)) return

        val key = normalize(pickupText) + "|" + normalize(dropoffText)
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastSeenAtMs < DEDUPE_WINDOW_MS) {
            lastSeenAtMs = now
            return
        }
        // Failed attempts (address not found, network) retry at most
        // every ATTEMPT_THROTTLE_MS so a stuck screen cannot spam the
        // geocoding service.
        if (key == lastAttemptKey && now - lastAttemptAtMs < ATTEMPT_THROTTLE_MS) return
        lastAttemptKey = key
        lastAttemptAtMs = now

        // A newer ride wins over an older auto-detect still resolving.
        detectJob?.cancel()
        detectJob = scope.launch {
            resolveAndCalculate(key, pickupText, dropoffText)
        }
    }

    private suspend fun resolveAndCalculate(key: String, pickupText: String, dropoffText: String) {
        // Bias geocoding toward the rider when we have a fresh fix, so
        // same-named places resolve in the rider's city. The pickup
        // distance itself is computed by CalculationCoordinator with
        // its own fresh fix and staleness rules; without a fix it still
        // calculates pickup -> drop-off and says why the pickup leg is
        // missing instead of inventing a number.
        val rider = RideSessionRepository.session.value.rider
        val near = if (rider != null && AppLocationManager.isFresh(rider)) {
            Coordinate(rider.latitude, rider.longitude)
        } else {
            null
        }
        val pickup = try {
            GeocodingManager.search(pickupText, limit = 5, near = near).firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val dropoff = try {
            GeocodingManager.search(dropoffText, limit = 5, near = near).firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (!OverlayStatusRepository.isRunning.value) return
        if (pickup == null || dropoff == null) {
            // Tell the rider instead of failing silently, but do not
            // clear an existing result: setMessage keeps distances.
            RideSessionRepository.setMessage(
                "Auto-detect saw a ride but could not match its addresses. " +
                    "Use Capture or Manual Edit."
            )
            OverlayStatusRepository.requestExpand()
            return
        }

        lastKey = key
        lastSeenAtMs = System.currentTimeMillis()
        RideSessionRepository.setPickup(pickup)
        RideSessionRepository.setDropoff(dropoff)
        RideSessionRepository.setMessage("Auto-detected ride from inDrive.")
        OverlayStatusRepository.requestExpand()
        // Same path as CaptureReview confirm. If a manual calculation is
        // still running, the coordinator queues this as newest-wins and
        // the generation guard discards the older result.
        CalculationCoordinator.calculate(applicationContext)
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

    private fun hasFareSignal(lines: List<String>): Boolean =
        lines.any { FARE_REGEX.containsMatchIn(it) }

    private fun normalize(text: String): String =
        text.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

    companion object {
        const val INDRIVE_PACKAGE = "sinet.startup.inDriver"

        private const val DEBOUNCE_MS = 600L
        private const val DEDUPE_WINDOW_MS = 2 * 60_000L
        private const val ATTEMPT_THROTTLE_MS = 15_000L
        private const val MAX_NODES = 400
        private const val MAX_LINES = 120

        // "PKR 450", "Rs. 300", "450 PKR" — a fare on screen is the
        // strongest sign this is a ride offer, not history/settings.
        private val FARE_REGEX = Regex(
            "\\b(?:pkr|rs\\.?)\\s*\\d|\\d+\\s*(?:pkr|rs\\.?)\\b",
            RegexOption.IGNORE_CASE
        )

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
