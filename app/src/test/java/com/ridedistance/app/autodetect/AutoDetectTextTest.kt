package com.ridedistance.app.autodetect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are Malik's real inDrive ride-offer screen (Redmi 10C,
 * 2026-12-15): pickup "Main Blvd Gulberg Liberty Chowk 78d
 * (Gulberg III, Block D1)", drop-off "Chaudhary Muhammad Yousaf Rd
 * 187 A (Gulberg III, Block A 2)", fare PKR80, map bubbles "558 m"
 * (pickup) and "8 min / 2,6 km" (ride). Nominatim returns nothing for
 * either full address; "Main Boulevard Gulberg Liberty Chowk"
 * resolves, and the drop-off road is not in OSM under that name.
 */
class AutoDetectTextTest {

    // ---- AddressQueryVariants ----

    @Test
    fun pickupVariantsReachTheResolvableQuery() {
        val variants = AddressQueryVariants.generate(
            "Main Blvd Gulberg Liberty Chowk 78d (Gulberg III, Block D1)"
        )
        assertEquals(
            "Main Blvd Gulberg Liberty Chowk 78d (Gulberg III, Block D1)",
            variants.first()
        )
        assertTrue(
            "expected cleaned variant in $variants",
            variants.contains("Main Boulevard Gulberg Liberty Chowk")
        )
        assertTrue(variants.size <= 5)
    }

    @Test
    fun dropoffVariantsExpandRoadAndDropHouseNumber() {
        val variants = AddressQueryVariants.generate(
            "Chaudhary Muhammad Yousaf Rd 187 A (Gulberg III, Block A 2)"
        )
        assertTrue(
            "expected cleaned variant in $variants",
            variants.contains("Chaudhary Muhammad Yousaf Road")
        )
        // Block-only parenthetical must never be queried on its own:
        // it matches random shops in the area.
        assertTrue(variants.none { it.contains("Block") && !it.contains("Chaudhary") })
        assertTrue(variants.size <= 5)
    }

    @Test
    fun variantsAreDedupedAndShortenProgressively() {
        val variants = AddressQueryVariants.generate("Liberty Market Gulberg Lahore")
        assertEquals(variants.distinctBy { it.lowercase() }.size, variants.size)
        assertTrue(variants.contains("Liberty Market Gulberg"))
        assertTrue(variants.none { it.split(" ").size < 3 && it != variants.first() })
    }

    @Test
    fun blankAddressHasNoVariants() {
        assertTrue(AddressQueryVariants.generate("   ").isEmpty())
    }

    // ---- ScreenDistanceParser ----

    private val screenshotLines = listOf(
        "Ride request",
        "558 m",
        "8 min",
        "2,6 km",
        "4.67",
        "(116)",
        "4 min.",
        "Main Blvd Gulberg Liberty Chowk 78d",
        "(Gulberg III, Block D1)",
        "Chaudhary Muhammad Yousaf Rd 187 A",
        "(Gulberg III, Block A 2)",
        "Accept for PKR80",
        "Offer your fare",
        "PKR88",
        "PKR96",
        "PKR104",
        "Close"
    )

    @Test
    fun screenshotDistancesParse() {
        val result = ScreenDistanceParser.parse(screenshotLines)
        assertEquals(558.0, result.pickupMeters!!, 0.001)
        assertEquals(2600.0, result.rideMeters!!, 0.001)
    }

    @Test
    fun decimalPointAndSameLineMinutesParse() {
        val result = ScreenDistanceParser.parse(
            listOf("1.2 km away", "12 min · 5.4 km", "Accept for PKR300")
        )
        assertEquals(1200.0, result.pickupMeters!!, 0.001)
        assertEquals(5400.0, result.rideMeters!!, 0.001)
    }

    @Test
    fun metresPickupAndKmRideWithoutMinutesIsAmbiguous() {
        // No travel-time context: cannot tell which token is the ride,
        // so neither leg is guessed.
        val result = ScreenDistanceParser.parse(listOf("850 m", "3,1 km"))
        assertNull(result.rideMeters)
        assertNull(result.pickupMeters)
    }

    @Test
    fun fareRatingAndEtaAreNotDistances() {
        val result = ScreenDistanceParser.parse(
            listOf("Accept for PKR80", "4.67", "4 min.", "Offer your fare")
        )
        assertNull(result.pickupMeters)
        assertNull(result.rideMeters)
    }

    @Test
    fun implausibleDistancesIgnored() {
        val result = ScreenDistanceParser.parse(listOf("0 km", "450 km", "9 min"))
        assertNull(result.pickupMeters)
        assertNull(result.rideMeters)
    }

    @Test
    fun duplicateBubbleTextCountsOnce() {
        val result = ScreenDistanceParser.parse(
            listOf("8 min", "2,6 km", "2,6 km", "558 m")
        )
        assertEquals(558.0, result.pickupMeters!!, 0.001)
        assertEquals(2600.0, result.rideMeters!!, 0.001)
    }
}
