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
        val minutesSameLine: Boolean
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
                candidates.add(
                    Candidate(
                        meters = meters,
                        isKm = isKm,
                        hasMinutesContext = minutesHere || minutesAdjacent,
                        minutesSameLine = minutesHere
                    )
                )
            }
        }
        // The same bubble text can appear in two nodes; identical values
        // are one distance, not two.
        val distinct = candidates.distinctBy { it.meters }
        if (distinct.isEmpty()) return ScreenDistances(null, null)

        // Ride leg: minutes-context token. Same-line minutes ("12 min
        // · 5.4 km") outrank adjacent-line minutes (the pickup bubble
        // can sit next to an ETA line), and km outranks metres within
        // each tier (the "558 m" pickup bubble is adjacent to the
        // ride's "8 min" on the real screen). Two different values in
        // the winning tier means we cannot tell which is the ride.
        val minutesCandidates = distinct.filter { it.hasMinutesContext }
        val ridePool = listOf(
            minutesCandidates.filter { it.minutesSameLine && it.isKm },
            minutesCandidates.filter { it.minutesSameLine },
            minutesCandidates.filter { it.isKm },
            minutesCandidates
        ).firstOrNull { it.isNotEmpty() }.orEmpty()
        val ride = if (ridePool.size == 1) ridePool.single() else null

        val remaining = distinct.filter { it !== ride }
        val pickup = when {
            remaining.size == 1 -> remaining.single()
            // A lone token with no minutes context is the pickup bubble;
            // a lone minutes token was already claimed as the ride above.
            ride == null && distinct.size == 1 && !distinct.single().hasMinutesContext ->
                distinct.single()
            else -> null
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
