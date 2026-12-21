package com.ridedistance.app.autodetect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreferredAreasTest {

    @Test
    fun `matches drop-off area case-insensitively`() {
        assertEquals(
            "Johar Town",
            PreferredAreas.match(
                "Block H3, JOHAR TOWN, Lahore",
                listOf("Wapda Town", "Johar Town")
            )
        )
    }

    @Test
    fun `matches with punctuation and extra spaces`() {
        assertEquals(
            "Johar Town",
            PreferredAreas.match("Johar-Town,  Lahore", listOf("Johar  Town"))
        )
    }

    @Test
    fun `two or more areas all work, first match wins`() {
        val areas = listOf("Johar Town", "Wapda Town", "Valencia", "Bahria Town")
        assertEquals("Valencia", PreferredAreas.match("Valencia Town, Lahore", areas))
        assertEquals("Bahria Town", PreferredAreas.match("Sector C, Bahria Town", areas))
        assertNull(PreferredAreas.match("Gulberg III, Lahore", areas))
    }

    @Test
    fun `whole words only, no partial matches`() {
        assertNull(PreferredAreas.match("Township, Lahore", listOf("Town")))
        assertNull(PreferredAreas.match("Dharampura, Lahore", listOf("DHA")))
        assertEquals("DHA", PreferredAreas.match("Phase 5, DHA, Lahore", listOf("DHA")))
    }

    @Test
    fun `empty inputs never match`() {
        assertNull(PreferredAreas.match(null, listOf("Johar Town")))
        assertNull(PreferredAreas.match("Johar Town", emptyList()))
        assertNull(PreferredAreas.match("", listOf("Johar Town")))
    }

    @Test
    fun `sanitize trims and dedupes`() {
        assertEquals(
            listOf("Johar Town", "Wapda Town"),
            PreferredAreas.sanitize(
                listOf(" Johar Town ", "", "johar town", "Wapda Town")
            )
        )
    }
}

class RideDistanceGuardTest {

    @Test
    fun `device case 7 comma 1 read as 71 km is corrected`() {
        // 2026-12-21: pickup 1.5 km, fare PKR 136, OCR ride 71 km
        // (real 7,1 km), total shown 72.5, Rs/km 1.9.
        val corrected = RideDistanceGuard.sanitizeRideMeters(
            pickupMeters = 1500.0,
            rideMeters = 71_000.0,
            farePkr = 136
        )
        assertEquals(7100.0, corrected!!, 0.001)
    }

    @Test
    fun `genuine long ride with plausible fare is untouched`() {
        // 71 km ride, PKR 1500 fare = about 20 Rs/km: real.
        assertEquals(
            71_000.0,
            RideDistanceGuard.sanitizeRideMeters(1500.0, 71_000.0, 1500)!!,
            0.001
        )
    }

    @Test
    fun `normal ride untouched`() {
        assertEquals(
            2800.0,
            RideDistanceGuard.sanitizeRideMeters(1200.0, 2800.0, 92)!!,
            0.001
        )
    }

    @Test
    fun `implausible even after correction is blanked not shown wrong`() {
        // Fare so low that even ride/10 is absurd: blank the ride.
        assertNull(
            RideDistanceGuard.sanitizeRideMeters(1500.0, 71_000.0, 20)
        )
    }

    @Test
    fun `missing fare or ride passes through`() {
        assertEquals(
            71_000.0,
            RideDistanceGuard.sanitizeRideMeters(1500.0, 71_000.0, null)!!,
            0.001
        )
        assertNull(RideDistanceGuard.sanitizeRideMeters(1500.0, null, 136))
    }
}
