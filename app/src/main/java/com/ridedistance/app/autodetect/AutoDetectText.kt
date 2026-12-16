package com.ridedistance.app.autodetect

import java.util.Locale

/**
 * Pure text helpers for auto-detect, kept free of Android types so they
 * are unit-testable on the JVM.
 *
 * Why they exist: real inDrive addresses such as
 * "Main Blvd Gulberg Liberty Chowk 78d (Gulberg III, Block D1)" return
 * nothing from Nominatim as-is, while the cleaned
 * "Main Boulevard Gulberg Liberty Chowk" resolves immediately. And some
 * drop-off roads are not in OpenStreetMap under the name inDrive uses
 * at all, so geocoding alone will keep failing on real ride screens —
 * inDrive's own on-screen distances ("2,6 km", "558 m") are the
 * fallback for those.
 */
object AddressQueryVariants {

    private const val MAX_VARIANTS = 5
    private const val MIN_TOKENS = 3

    private val abbreviations = mapOf(
        "blvd" to "Boulevard",
        "rd" to "Road",
        "st" to "Street",
        "ave" to "Avenue",
        "ln" to "Lane"
    )

    // House-number-ish tokens Nominatim chokes on: "78d", "187", "12/3".
    private val houseToken = Regex("^\\d+(?:[-/]\\d+)?[a-zA-Z]?$")
    private val parenthetical = Regex("\\(([^)]*)\\)")

    // A parenthetical is only worth querying on its own when it names a
    // road/place itself; "(Gulberg III, Block D1)" alone matches random
    // shops in the area, which is worse than no result.
    private val placeKeywords = listOf(
        "road", "street", "boulevard", "avenue", "chowk", "market", "lane"
    )

    /**
     * Ordered fallback queries for [address], most specific first:
     * original, parenthetical removed, abbreviations expanded with
     * house numbers dropped, then progressively shorter prefixes of
     * that (down to [MIN_TOKENS] tokens). Capped at [MAX_VARIANTS] so
     * one ride screen cannot spam the geocoder; callers stop at the
     * first variant that resolves.
     */
    fun generate(address: String): List<String> {
        val original = address.replace(Regex("\\s+"), " ").trim().trim(',')
        if (original.isEmpty()) return emptyList()

        val variants = mutableListOf<String>()
        fun add(candidate: String) {
            val clean = candidate.replace(Regex("\\s+"), " ").trim().trim(',')
            if (clean.length >= 3 &&
                variants.none { it.equals(clean, ignoreCase = true) }
            ) {
                variants.add(clean)
            }
        }

        add(original)

        val parenContents = parenthetical.findAll(original).map { it.groupValues[1] }.toList()
        val withoutParen = parenthetical.replace(original, " ")
        add(withoutParen)

        val cleanedTokens = cleanTokens(withoutParen)
        if (cleanedTokens.isNotEmpty()) {
            add(cleanedTokens.joinToString(" "))
            // Progressively drop trailing tokens, but never below a
            // still-meaningful query.
            var end = cleanedTokens.size - 1
            while (end >= MIN_TOKENS && variants.size < MAX_VARIANTS) {
                add(cleanedTokens.take(end).joinToString(" "))
                end--
            }
        }

        // Last resort within the cap: a parenthetical that names a road
        // or place itself, e.g. "(Main Boulevard, Gulberg)".
        if (variants.size < MAX_VARIANTS) {
            for (content in parenContents) {
                val lower = content.lowercase(Locale.US)
                if (placeKeywords.any { lower.contains(it) }) {
                    add(cleanTokens(content).joinToString(" "))
                    break
                }
            }
        }

        return variants.take(MAX_VARIANTS)
    }

    /**
     * Expands street abbreviations and drops house-number tokens,
     * including a standalone single letter right after a dropped number
     * ("187 A" is a house number, not part of the road name).
     */
    private fun cleanTokens(text: String): List<String> {
        val rawTokens = text.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        var previousWasHouseNumber = false
        for (token in rawTokens) {
            val bare = token.trim('.', ',')
            when {
                houseToken.matches(bare) -> previousWasHouseNumber = true
                previousWasHouseNumber && bare.length == 1 && bare[0].isLetter() -> {
                    previousWasHouseNumber = false
                }
                else -> {
                    previousWasHouseNumber = false
                    result.add(abbreviations[bare.lowercase(Locale.US)] ?: token)
                }
            }
        }
        return result
    }
}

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
