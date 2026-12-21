package com.ridedistance.app.autodetect

/**
 * Rider's preferred areas ("Apna Area"): when a ride's drop-off
 * address contains one of the area names the rider saved in
 * Settings, the bubble/panel mark it so he can spot rides going
 * his way at a glance. Pure text matching on the address inDrive
 * already shows — no GPS, no geocoding (Lahore addresses mostly
 * fail geocoding, verified 2026-12-16), and it never taps or
 * accepts anything; it only labels.
 */
object PreferredAreas {

    /**
     * Lowercase, punctuation to spaces, collapsed whitespace, so
     * "Johar-Town," and "johar  town" compare equal.
     */
    fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    /** Clean a user-entered list: trim, drop blanks, dedupe. */
    fun sanitize(areas: List<String>): List<String> {
        val seen = mutableSetOf<String>()
        return areas.map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .filter { seen.add(normalize(it)) }
    }

    /**
     * The first saved area contained in [dropoffLabel] as whole
     * words, or null. Whole-word matching stops "DHA" matching
     * inside another word and "Town" matching "Township" unless
     * the rider actually saved that name.
     */
    fun match(dropoffLabel: String?, areas: List<String>): String? {
        if (dropoffLabel.isNullOrBlank() || areas.isEmpty()) return null
        val haystack = " ${normalize(dropoffLabel)} "
        return sanitize(areas).firstOrNull { area ->
            val needle = normalize(area)
            needle.isNotEmpty() && haystack.contains(" $needle ")
        }
    }
}

/**
 * OCR decimal guard. The map bubble prints "7,1 km"; OCR sometimes
 * drops the comma and reads "71 km" (seen on device 2026-12-21:
 * pickup 1.5 km, fare PKR 136, ride shown 71 km, total 72.5,
 * Rs/km 1.9). A fare that works out to an absurdly low Rs/km with
 * a very long ride is almost certainly that dropped decimal:
 * dividing the ride by 10 must land in a plausible Rs/km band to
 * be accepted as the correction. If neither value is plausible,
 * the ride is blanked rather than shown wrong — a blank is
 * honest, a wrong number costs the rider money.
 */
object RideDistanceGuard {

    // Below this Rs/km no real inDrive bike ride exists; fares
    // have a floor and even long rides stay well above it.
    private const val ABSURD_PER_KM = 5.0
    private const val PLAUSIBLE_MIN_PER_KM = 8.0
    private const val PLAUSIBLE_MAX_PER_KM = 120.0
    // Only suspect a dropped decimal on a long ride; a short ride
    // cannot be a decimal-shifted value worth correcting.
    private const val MIN_SUSPECT_RIDE_METERS = 20_000.0

    fun sanitizeRideMeters(
        pickupMeters: Double?,
        rideMeters: Double?,
        farePkr: Int?
    ): Double? {
        if (rideMeters == null || farePkr == null || farePkr <= 0) {
            return rideMeters
        }
        val pickup = pickupMeters ?: 0.0
        val perKm = farePkr / ((pickup + rideMeters) / 1000.0)
        if (perKm >= ABSURD_PER_KM || rideMeters < MIN_SUSPECT_RIDE_METERS) {
            return rideMeters
        }
        val corrected = rideMeters / 10.0
        val correctedPerKm = farePkr / ((pickup + corrected) / 1000.0)
        return if (correctedPerKm in PLAUSIBLE_MIN_PER_KM..PLAUSIBLE_MAX_PER_KM) {
            corrected
        } else {
            null
        }
    }
}
