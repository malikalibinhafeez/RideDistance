package com.ridedistance.app.autodetect

/**
 * Pure text helpers for auto-detect, kept free of Android types so they
 * are unit-testable on the JVM. inDrive already prints the pickup
 * distance ("558 m"), ride distance ("2,6 km") and fare on the offer
 * screen; these parsers read exactly those numbers and nothing else.
 */
/** Distances read from inDrive's own ride screen, in metres. */
data class ScreenDistances(
    val pickupMeters: Double?,
    val rideMeters: Double?
)

object ScreenDistanceParser {

    // "2,6 km" (decimal comma), "2.6 km", "558 m", "850m". The unit is
    // required, so fares ("PKR80"), ratings ("4.67") and ETAs ("4 min.")
    // never match.
    private val distanceRegex = Regex(
        "(?<![\\d.,])(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b",
        RegexOption.IGNORE_CASE
    )
    private val minutesRegex = Regex("\\bmin\\b", RegexOption.IGNORE_CASE)

    private const val MAX_METERS = 200_000.0

    private data class Candidate(
        val meters: Double,
        val isKm: Boolean,
        val hasMinutesContext: Boolean,
        val minutesSameLine: Boolean,
        // "~1,2 km" on the fare card is ALWAYS the pickup distance,
        // in both the normal and courier layouts (device-verified
        // 2026-12-16). A tilde token is never the ride, no matter
        // what minutes text sits next to it.
        val isTildePickup: Boolean = false
    )

    /**
     * Extracts pickup and ride distances from visible screen [lines] in
     * reading order. The ride distance is the token shown with a travel
     * time ("8 min" / "2,6 km" in adjacent nodes, or on the same line);
     * the pickup distance is the one remaining token ("558 m" by the A
     * pin). Anything ambiguous returns null for that leg instead of
     * guessing — a wrong number is worse than a blank.
     */
    fun parse(lines: List<String>): ScreenDistances {
        val candidates = mutableListOf<Candidate>()
        lines.forEachIndexed { index, line ->
            val minutesHere = minutesRegex.containsMatchIn(line)
            val minutesAdjacent =
                (index > 0 && minutesRegex.containsMatchIn(lines[index - 1])) ||
                    (index < lines.lastIndex && minutesRegex.containsMatchIn(lines[index + 1]))
            for (match in distanceRegex.findAll(line)) {
                val value = match.groupValues[1].replace(',', '.').toDoubleOrNull()
                    ?: continue
                val isKm = match.groupValues[2].equals("km", ignoreCase = true)
                val meters = if (isKm) value * 1000.0 else value
                if (meters <= 0.0 || meters > MAX_METERS) continue
                val before = line.substring(0, match.range.first).trimEnd()
                candidates.add(
                    Candidate(
                        meters = meters,
                        isKm = isKm,
                        hasMinutesContext = minutesHere || minutesAdjacent,
                        minutesSameLine = minutesHere,
                        isTildePickup = before.endsWith('~') ||
                            before.endsWith('\u2248')
                    )
                )
            }
        }
        // The same value can appear twice (map bubble + fare card);
        // merge duplicates, keeping the tilde flag if any copy had it.
        val distinct = candidates.groupBy { it.meters }.values.map { group ->
            group.first().copy(
                hasMinutesContext = group.any { it.hasMinutesContext },
                minutesSameLine = group.any { it.minutesSameLine },
                isTildePickup = group.any { it.isTildePickup }
            )
        }
        if (distinct.isEmpty()) return ScreenDistances(null, null)

        // Tilde token = pickup, unconditionally. Two different tilde
        // values means this is not a single-offer screen (the request
        // list shows many), so neither leg is guessed from them.
        val tildeValues = distinct.filter { it.isTildePickup }
        val tildePickup = tildeValues.singleOrNull()
        val nonTilde = distinct.filter { !it.isTildePickup }

        // Ride leg: minutes-context token among the non-tilde tokens.
        // Same-line minutes ("12 min \u00b7 5.4 km") outrank adjacent-line
        // minutes, and km outranks metres within each tier. Two
        // different values in the winning tier = ambiguous = blank.
        val minutesCandidates = nonTilde.filter { it.hasMinutesContext }
        val ridePool = listOf(
            minutesCandidates.filter { it.minutesSameLine && it.isKm },
            minutesCandidates.filter { it.minutesSameLine },
            minutesCandidates.filter { it.isKm },
            minutesCandidates
        ).firstOrNull { it.isNotEmpty() }.orEmpty()
        val ride = if (ridePool.size == 1) ridePool.single() else null

        val pickup = tildePickup ?: run {
            val remaining = nonTilde.filter { it !== ride }
            when {
                remaining.size == 1 && tildeValues.isEmpty() ->
                    remaining.single()
                ride == null && distinct.size == 1 &&
                    !distinct.single().hasMinutesContext ->
                    distinct.single()
                else -> null
            }
        }

        return ScreenDistances(
            pickupMeters = pickup?.meters,
            rideMeters = ride?.meters
        )
    }
}

/**
 * Fare read from inDrive's offer screen, in whole rupees.
 *
 * The screen shows several amounts: the fare itself on the accept
 * button ("Accept for PKR80") and higher counter-offer chips
 * ("PKR88", "PKR96", "PKR104"). The accept amount wins; without an
 * accept line, the smallest amount is the base fare because the chips
 * are always offers above it. This is the number the rider actually
 * gets for accepting as-is, which is what Rs/km must be based on.
 */
object FareParser {

    // "PKR80", "PKR 450", "Rs. 300", "450 PKR", "PKR 1,250".
    private val amountRegex = Regex(
        "(?:pkr|rs\\.?)\\s*([\\d,]+)|([\\d,]+)\\s*(?:pkr|rs\\.?)\\b",
        RegexOption.IGNORE_CASE
    )

    private const val MAX_FARE_PKR = 1_000_000

    fun parse(lines: List<String>): Int? {
        // Prefer the accept button's amount: it is unambiguous even
        // with counter-offer chips elsewhere on screen.
        for (line in lines) {
            if (line.contains("accept", ignoreCase = true)) {
                amountsIn(line).firstOrNull()?.let { return it }
            }
        }
        val all = lines.flatMap { amountsIn(it) }
        return all.minOrNull()
    }

    private fun amountsIn(line: String): List<Int> =
        amountRegex.findAll(line).mapNotNull { match ->
            val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
            raw.replace(",", "").toIntOrNull()
                ?.takeIf { it in 1..MAX_FARE_PKR }
        }.toList()

    /** Rupees per total kilometre, or null without a fare/total. */
    fun farePerKm(farePkr: Int?, totalMeters: Double?): Double? {
        if (farePkr == null || totalMeters == null || totalMeters <= 0.0) return null
        return farePkr / (totalMeters / 1000.0)
    }
}

/**
 * Which inDrive screen is showing. The panel must only pop on a
 * single-offer screen; the request LIST also contains fares and
 * "~x km" pickup tokens (one per row) and used to false-trigger the
 * panel with mixed data (device-verified 2026-12-16). Courier offers
 * use a different card layout but still show "Accept for" and
 * "Skip offer", so they trigger correctly.
 */
object OfferScreenDetector {

    fun hasOfferMarkers(lines: List<String>): Boolean = lines.any { line ->
        val lower = line.lowercase()
        lower.contains("accept for") ||
            lower.contains("skip offer") ||
            lower.trim() == "ride request"
    }

    /** Request-list screen: bottom tab present, no offer markers. */
    fun isRequestList(lines: List<String>): Boolean =
        !hasOfferMarkers(lines) && lines.any { line ->
            line.trim().equals("ride requests", ignoreCase = true)
        }
}

/** Background colour family of an inDrive map bubble. */
enum class BubbleColor { BLUE, YELLOW_GREEN, OTHER }

/**
 * Pure RGB classification of bubble backgrounds, sampled from the
 * screenshot bitmap around an OCR text block. On the real screen the
 * pickup bubble is blue ("2 min / 451 m", white text) and the ride
 * bubble is yellow-green ("12 min / 2,6 km", black text). Colour is
 * what tells the two bubbles apart when both contain min + distance.
 */
object BubbleColorClassifier {

    fun classify(red: Int, green: Int, blue: Int): BubbleColor = when {
        // Blue bubble, e.g. approx #2E7CF6.
        blue > 120 && blue > red + 40 && blue > green + 20 ->
            BubbleColor.BLUE
        // Yellow-green bubble, e.g. approx #D8E021. Thresholds are
        // deliberately loose: the bubble is small, anti-aliased and
        // JPEG/map-shaded, and the previous strict cut (r,g > 140,
        // diffs > 60) rejected real bubbles on device.
        red > 90 && green > 110 && blue < 170 &&
            red - blue > 30 && green - blue > 40 && green >= red - 30 ->
            BubbleColor.YELLOW_GREEN
        else -> BubbleColor.OTHER
    }
}

/** One OCR text block from the offer screenshot, with its bubble colour. */
data class OcrBubble(
    val lines: List<String>,
    val color: BubbleColor = BubbleColor.OTHER,
    // True when the OCR block this line came from also contained a
    // "<N> min" line (bubble lines are colour-sampled individually
    // because whole-block boxes merge with map labels).
    val blockHasMinutes: Boolean = false
)

/**
 * Merges distances from the accessibility text tree with the map
 * bubbles OCR'd from a screenshot of the same offer screen.
 *
 * Why OCR at all: on the real inDrive screen the pickup distance
 * ("~1,2 km") is a text node, but the ride distance only exists in
 * the Google Maps bubble ("30 min / 12,9 km") drawn on the map
 * canvas — it never appears in the accessibility tree (verified on
 * device 2026-12-16). Geocoding the addresses instead was tested
 * and fails on most real inDrive addresses.
 *
 * Trust rules, tightened after a wrong ride value reached the panel
 * on device (3.00 KM shown for a 21,5 km ride): the ride leg is
 * taken ONLY from a yellow-green bubble block, or from a single
 * non-blue block containing both minutes and a distance. Blue
 * bubble = pickup bubble, never ride. Tilde tokens = pickup, never
 * ride. Anything ambiguous stays blank — a blank is honest, a
 * wrong number costs the rider money.
 */
object OcrDistanceMerge {

    private val distanceRegex = Regex(
        "(?<![\\d.,])(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b",
        RegexOption.IGNORE_CASE
    )
    private val minutesRegex = Regex("\\bmin\\b", RegexOption.IGNORE_CASE)

    private const val MIN_RIDE_METERS = 100.0
    private const val MAX_RIDE_METERS = 200_000.0

    private data class Token(
        val meters: Double,
        val color: BubbleColor,
        val blockHasMinutes: Boolean,
        val isTildePickup: Boolean
    )

    fun merge(
        text: ScreenDistances,
        bubbles: List<OcrBubble>,
        previousRideMeters: Double? = null,
        previousPickupMeters: Double? = null
    ): ScreenDistances {
        if (text.rideMeters != null) return text
        val tokens = bubbles.flatMap { bubble ->
            val blockMinutes = bubble.blockHasMinutes ||
                bubble.lines.any { minutesRegex.containsMatchIn(it) }
            bubble.lines.flatMap { line ->
                distanceRegex.findAll(line).mapNotNull { match ->
                    val value = match.groupValues[1].replace(',', '.')
                        .toDoubleOrNull() ?: return@mapNotNull null
                    val meters = if (match.groupValues[2]
                            .equals("km", ignoreCase = true)
                    ) value * 1000.0 else value
                    if (meters !in MIN_RIDE_METERS..MAX_RIDE_METERS) {
                        return@mapNotNull null
                    }
                    val before = line.substring(0, match.range.first)
                        .trimEnd()
                    Token(
                        meters = meters,
                        color = bubble.color,
                        blockHasMinutes = blockMinutes,
                        isTildePickup = before.endsWith('~') ||
                            before.endsWith('\u2248')
                    )
                }
            }
        }

        // Pickup: text value wins; else a tilde token or the blue
        // bubble's token, when unambiguous.
        val pickup = text.pickupMeters ?: run {
            val tilde = tokens.filter { it.isTildePickup }
                .map { it.meters }.distinct()
            val blue = tokens.filter {
                it.color == BubbleColor.BLUE && !it.isTildePickup
            }.map { it.meters }.distinct()
            when {
                tilde.size == 1 -> tilde.single()
                blue.size == 1 -> blue.single()
                else -> null
            }
        }

        fun List<Token>.distinctValues(): List<Double> =
            map { it.meters }.distinct().filter { value ->
                pickup == null || kotlin.math.abs(value - pickup) > 1.0
            }

        val eligible = tokens.filter { !it.isTildePickup }
        // Tier 1: yellow-green bubble (the ride bubble's colour).
        val yellowGreen = eligible
            .filter { it.color == BubbleColor.YELLOW_GREEN }
            .distinctValues()
        // Tier 2: colour inconclusive but the block itself pairs
        // minutes with the distance, and it is not the blue pickup
        // bubble. Only trusted when it is the single such value.
        val minutesBlocks = eligible
            .filter { it.color == BubbleColor.OTHER && it.blockHasMinutes }
            .distinctValues()
        // Stale guard: a value identical to the PREVIOUS offer's
        // ride/pickup is only trusted from the colour-confirmed
        // yellow-green bubble. Wrong values on device (3.00, 1.60)
        // matched other offers' numbers — OCR reading the panel's
        // own previous numbers / stray tokens.
        fun isStale(value: Double): Boolean =
            (previousRideMeters != null &&
                kotlin.math.abs(value - previousRideMeters) <= 1.0) ||
                (previousPickupMeters != null &&
                    kotlin.math.abs(value - previousPickupMeters) <= 1.0)
        val ride = when {
            yellowGreen.size == 1 -> yellowGreen.single()
            yellowGreen.isEmpty() && minutesBlocks.size == 1 &&
                !isStale(minutesBlocks.single()) ->
                minutesBlocks.single()
            else -> null
        }
        return ScreenDistances(pickupMeters = pickup, rideMeters = ride)
    }

    /** Lines-only convenience: one colour-unknown block. */
    fun mergeLines(text: ScreenDistances, ocrLines: List<String>): ScreenDistances =
        merge(text, listOf(OcrBubble(ocrLines)))
}

/**
 * Mini label on the floating bubble when a ride is detected. The
 * panel never auto-opens (Malik's explicit UX choice): detection
 * runs silently, the bubble badge shows the headline number, and
 * the rider taps the bubble when he wants the full panel.
 */
object BubbleBadge {

    fun label(farePkr: Int?, totalMeters: Double?): String? {
        val perKm = FareParser.farePerKm(farePkr, totalMeters)
        return when {
            perKm != null ->
                String.format(java.util.Locale.US, "%.0f", perKm)
            farePkr != null -> "PKR $farePkr"
            else -> null
        }
    }
}

/** Colour cue for Rs/km: is this ride worth taking at a glance? */
enum class RsKmCue { GOOD, NEUTRAL, LOW }

object RsKmCueClassifier {
    const val GOOD_THRESHOLD = 35.0
    const val LOW_THRESHOLD = 25.0

    fun classify(perKm: Double?): RsKmCue = when {
        perKm == null -> RsKmCue.NEUTRAL
        perKm >= GOOD_THRESHOLD -> RsKmCue.GOOD
        perKm < LOW_THRESHOLD -> RsKmCue.LOW
        else -> RsKmCue.NEUTRAL
    }
}

/**
 * When a screenshot-OCR attempt must be scheduled. The previous
 * gate ("only if 3s since last screenshot, checked at detect time,
 * after the dedupe key was already stored") silently skipped OCR
 * for whole offers whenever offers churned quickly — and dedupe
 * then blocked every later event for that offer. Scheduling must
 * never be skipped for timing; the job itself waits out the
 * system screenshot interval.
 */
object OcrSchedulePolicy {
    fun shouldSchedule(
        rideMissing: Boolean,
        sdkInt: Int,
        offerKey: String,
        attemptedKey: String?,
        failureCountForOffer: Int
    ): Boolean =
        rideMissing && sdkInt >= 30 &&
            (offerKey != attemptedKey || failureCountForOffer in 1..2)
}
