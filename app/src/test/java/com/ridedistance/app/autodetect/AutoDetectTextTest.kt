package com.ridedistance.app.autodetect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are Malik's real inDrive ride-offer screen (Redmi 10C,
 * 2026-12-15): pickup "Main Blvd Gulberg Liberty Chowk 78d
 * (Gulberg III, Block D1)", drop-off "Chaudhary Muhammad Yousaf Rd
 * 187 A (Gulberg III, Block A 2)", fare PKR80, map bubbles "558 m"
 * (pickup) and "8 min / 2,6 km" (ride).
 */
class AutoDetectTextTest {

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

    // ---- FareParser ----

    // Exact lines from Malik's screenshot, in screen order.
    private val offerLines = listOf(
        "Ride request",
        "4.67",
        "(116)",
        "4 min.",
        "A",
        "Main Blvd Gulberg Liberty Chowk 78d (Gulberg III, Block D1)",
        "B",
        "Chaudhary Muhammad Yousaf Rd 187 A (Gulberg III, Block A 2)",
        "8 min",
        "2,6 km",
        "558 m",
        "Accept for PKR80",
        "Offer your fare",
        "PKR88",
        "PKR96",
        "PKR104",
        "Close"
    )

    @Test
    fun screenshotFareIgnoresCounterOfferChips() {
        assertEquals(80, FareParser.parse(offerLines))
    }

    @Test
    fun screenshotWholeOfferParses() {
        val screen = ScreenDistanceParser.parse(offerLines)
        val fare = FareParser.parse(offerLines)
        assertEquals(558.0, screen.pickupMeters!!, 0.001)
        assertEquals(2600.0, screen.rideMeters!!, 0.001)
        val total = screen.pickupMeters!! + screen.rideMeters!!
        assertEquals(3158.0, total, 0.001)
        assertEquals(80, fare)
        assertEquals(25.3, FareParser.farePerKm(fare, total)!!, 0.05)
    }

    @Test
    fun fareFormatsParse() {
        assertEquals(450, FareParser.parse(listOf("Accept for PKR 450")))
        assertEquals(300, FareParser.parse(listOf("Rs. 300")))
        assertEquals(450, FareParser.parse(listOf("450 PKR")))
        assertEquals(1250, FareParser.parse(listOf("Accept for PKR 1,250")))
    }

    @Test
    fun fareWithoutAcceptLineIsSmallestAmount() {
        // Counter-offer chips sit above the base fare.
        assertEquals(200, FareParser.parse(listOf("PKR220", "PKR200", "PKR240")))
    }

    @Test
    fun noFareOnScreenIsNull() {
        assertNull(FareParser.parse(listOf("Ride request", "2,6 km", "Close")))
        assertNull(FareParser.farePerKm(null, 3158.0))
        assertNull(FareParser.farePerKm(80, null))
        assertNull(FareParser.farePerKm(80, 0.0))
    }

    // ---- OcrDistanceMerge ----
    // Real device screen 2026-12-16: text tree has pickup "~1,2 km"
    // and fare, ride distance only in the map bubble "30 min / 12,9 km".

    @Test
    fun ocrBubbleFillsMissingRide() {
        val text = ScreenDistances(pickupMeters = 1200.0, rideMeters = null)
        val merged = OcrDistanceMerge.mergeLines(
            text, listOf("30 min", "12,9 km", "~1,2 km", "PKR200")
        )
        assertEquals(1200.0, merged.pickupMeters!!, 0.001)
        assertEquals(12900.0, merged.rideMeters!!, 0.001)
    }

    @Test
    fun ocrBubbleVariantsParse() {
        val text = ScreenDistances(pickupMeters = 1200.0, rideMeters = null)
        assertEquals(
            12900.0,
            OcrDistanceMerge.mergeLines(text, listOf("30 min 12,9 km"))
                .rideMeters!!, 0.001
        )
        assertEquals(
            12900.0,
            OcrDistanceMerge.mergeLines(text, listOf("30 min", "12.9 km"))
                .rideMeters!!, 0.001
        )
        assertEquals(
            11700.0,
            OcrDistanceMerge.mergeLines(text, listOf("29 min", "11,7km"))
                .rideMeters!!, 0.001
        )
    }

    @Test
    fun ocrWithoutMinutesOrColourStaysBlank() {
        // "min" misread and no bubble colour: guessing the leftover
        // token put a wrong 3.00 KM on the panel on device, so the
        // ride leg now stays blank instead.
        val text = ScreenDistances(pickupMeters = 1200.0, rideMeters = null)
        val merged = OcrDistanceMerge.mergeLines(
            text, listOf("30 mm", "12,9 km", "1,2 km")
        )
        assertNull(merged.rideMeters)
    }

    @Test
    fun ocrNeverOverridesTextOrGuesses() {
        val complete = ScreenDistances(pickupMeters = 1200.0, rideMeters = 12900.0)
        assertEquals(
            12900.0,
            OcrDistanceMerge.mergeLines(complete, listOf("30 min", "9,9 km"))
                .rideMeters!!, 0.001
        )
        val partial = ScreenDistances(pickupMeters = 1200.0, rideMeters = null)
        // OCR found only the pickup value again: no ride invented.
        assertNull(
            OcrDistanceMerge.mergeLines(partial, listOf("1,2 km")).rideMeters
        )
        // Two unknown tokens: ambiguous, stays blank.
        assertNull(
            OcrDistanceMerge.mergeLines(
                partial, listOf("12,9 km", "4,5 km", "1,2 km")
            ).rideMeters
        )
        // Empty OCR (model not ready / screenshot denied): unchanged.
        assertNull(OcrDistanceMerge.mergeLines(partial, emptyList()).rideMeters)
    }

    // ---- Device screenshots 2026-12-16 (run #33) ----

    @Test
    fun courierTildePickupIsNeverRide() {
        // Courier layout: "~1,1 km" right of "PKR374, Cash", ETA
        // "3 min." nearby. Pickup was misassigned as Ride 1.10.
        val lines = listOf(
            "Skip offer", "HBL | Habib Bank Limited - Bilal Ganj",
            "Bonita by Rubina", "PKR374, Cash", "~1,1 km", "Courier",
            "3 min.", "Accept for PKR374", "PKR412", "PKR449"
        )
        val result = ScreenDistanceParser.parse(lines)
        assertEquals(1100.0, result.pickupMeters!!, 0.001)
        assertNull(result.rideMeters)
        assertEquals(374, FareParser.parse(lines))
        assertTrue(OfferScreenDetector.hasOfferMarkers(lines))
    }

    @Test
    fun normalTildePickupParses() {
        val lines = listOf(
            "Ride request", "~451 m", "PKR95", "Abdali Rd (St Nagar)",
            "Accept for PKR95"
        )
        val result = ScreenDistanceParser.parse(lines)
        assertEquals(451.0, result.pickupMeters!!, 0.001)
        assertNull(result.rideMeters)
    }

    @Test
    fun requestListDoesNotTrigger() {
        val lines = listOf(
            "Offline", "~961 m", "PKR181", "~1,1 km", "PKR87",
            "Usmania St 59 (St Nagar)", "~1,3 km", "PKR210",
            "Ride requests", "Demand", "Performance", "Wallet"
        )
        assertFalse(OfferScreenDetector.hasOfferMarkers(lines))
        assertTrue(OfferScreenDetector.isRequestList(lines))
        // Many tilde values: no single pickup guessed.
        assertNull(ScreenDistanceParser.parse(lines).pickupMeters)
    }

    @Test
    fun bubbleColoursClassify() {
        // Sampled from Malik's screenshots.
        assertEquals(
            BubbleColor.BLUE,
            BubbleColorClassifier.classify(0x2E, 0x7C, 0xF6)
        )
        assertEquals(
            BubbleColor.YELLOW_GREEN,
            BubbleColorClassifier.classify(0xD8, 0xE0, 0x21)
        )
        assertEquals(
            BubbleColor.OTHER,
            BubbleColorClassifier.classify(0x20, 0x20, 0x20)
        )
        assertEquals(
            BubbleColor.OTHER,
            BubbleColorClassifier.classify(0xF5, 0xF5, 0xF5)
        )
    }

    @Test
    fun yellowGreenBubbleIsRideBlueIsPickup() {
        val text = ScreenDistances(pickupMeters = 451.0, rideMeters = null)
        val merged = OcrDistanceMerge.merge(
            text,
            listOf(
                OcrBubble(listOf("2 min", "451 m"), BubbleColor.BLUE),
                OcrBubble(listOf("12 min", "2,6 km"), BubbleColor.YELLOW_GREEN)
            )
        )
        assertEquals(451.0, merged.pickupMeters!!, 0.001)
        assertEquals(2600.0, merged.rideMeters!!, 0.001)
    }

    @Test
    fun courierYellowGreenBubbleFillsRide() {
        val text = ScreenDistances(pickupMeters = 1100.0, rideMeters = null)
        val merged = OcrDistanceMerge.merge(
            text,
            listOf(
                OcrBubble(listOf("5 min.", "1,1 km"), BubbleColor.BLUE),
                OcrBubble(listOf("35 min", "23,0 km"), BubbleColor.YELLOW_GREEN)
            )
        )
        assertEquals(1100.0, merged.pickupMeters!!, 0.001)
        assertEquals(23000.0, merged.rideMeters!!, 0.001)
    }

    @Test
    fun ambiguousYellowGreenStaysBlank() {
        val text = ScreenDistances(pickupMeters = 1600.0, rideMeters = null)
        val merged = OcrDistanceMerge.merge(
            text,
            listOf(
                OcrBubble(listOf("43 min", "21,5 km"), BubbleColor.YELLOW_GREEN),
                OcrBubble(listOf("3,0 km"), BubbleColor.YELLOW_GREEN)
            )
        )
        assertNull(merged.rideMeters)
    }

    @Test
    fun courierAddressesParse() {
        val parsed = RideTextParser.parseLines(
            listOf(
                "Skip offer", "HBL | Habib Bank Limited - Bilal Ganj",
                "Bonita by Rubina", "PKR374, Cash", "~1,1 km",
                "Courier", "Accept for PKR374"
            )
        )
        assertEquals(
            "HBL | Habib Bank Limited - Bilal Ganj", parsed.pickupGuess
        )
        assertEquals("Bonita by Rubina", parsed.dropoffGuess)
    }

    @Test
    fun bubbleBadgeLabel() {
        assertEquals("55", BubbleBadge.label(252, 4600.0))
        assertEquals("PKR 252", BubbleBadge.label(252, null))
        assertNull(BubbleBadge.label(null, 4600.0))
        assertNull(BubbleBadge.label(null, null))
    }

    @Test
    fun rsKmCueThresholds() {
        assertEquals(RsKmCue.GOOD, RsKmCueClassifier.classify(35.0))
        assertEquals(RsKmCue.GOOD, RsKmCueClassifier.classify(54.8))
        assertEquals(RsKmCue.NEUTRAL, RsKmCueClassifier.classify(34.9))
        assertEquals(RsKmCue.NEUTRAL, RsKmCueClassifier.classify(25.0))
        assertEquals(RsKmCue.LOW, RsKmCueClassifier.classify(24.9))
        assertEquals(RsKmCue.NEUTRAL, RsKmCueClassifier.classify(null))
    }

    @Test
    fun staleOcrValueRejectedUnlessColourConfirmed() {
        val text = ScreenDistances(pickupMeters = 2500.0, rideMeters = null)
        // Waheed case: OCR "1,6 km" = previous offer's pickup, colour
        // unknown -> must stay blank, not become the ride.
        val stale = OcrDistanceMerge.merge(
            text,
            listOf(OcrBubble(listOf("19 min", "1,6 km"))),
            previousRideMeters = 3000.0,
            previousPickupMeters = 1600.0
        )
        assertNull(stale.rideMeters)
        // Same value from the yellow-green bubble is trusted.
        val confirmed = OcrDistanceMerge.merge(
            text,
            listOf(
                OcrBubble(
                    listOf("1,6 km"), BubbleColor.YELLOW_GREEN,
                    blockHasMinutes = true
                )
            ),
            previousRideMeters = 3000.0,
            previousPickupMeters = 1600.0
        )
        assertEquals(1600.0, confirmed.rideMeters!!, 0.001)
    }

    @Test
    fun lineLevelBubbleWithBlockMinutes() {
        val merged = OcrDistanceMerge.merge(
            ScreenDistances(pickupMeters = 1200.0, rideMeters = null),
            listOf(
                OcrBubble(
                    listOf("12,9 km"), BubbleColor.YELLOW_GREEN,
                    blockHasMinutes = true
                ),
                OcrBubble(
                    listOf("1,2 km"), BubbleColor.BLUE,
                    blockHasMinutes = true
                )
            )
        )
        assertEquals(12900.0, merged.rideMeters!!, 0.001)
        assertEquals(1200.0, merged.pickupMeters!!, 0.001)
    }

    @Test
    fun dimmedLimeStillClassifiesYellowGreen() {
        // Bubble under translucent panel / map shading.
        assertEquals(
            BubbleColor.YELLOW_GREEN,
            BubbleColorClassifier.classify(120, 145, 45)
        )
        assertEquals(
            BubbleColor.YELLOW_GREEN,
            BubbleColorClassifier.classify(198, 230, 33)
        )
        assertEquals(
            BubbleColor.BLUE,
            BubbleColorClassifier.classify(46, 124, 246)
        )
    }

    @Test
    fun ocrSchedulingNeverSkippedForTiming() {
        // New offer always schedules, whatever the timing.
        assertTrue(
            OcrSchedulePolicy.shouldSchedule(true, 33, "offerB", "offerA", 0)
        )
        // Same offer, already attempted, no failures: no re-schedule.
        assertFalse(
            OcrSchedulePolicy.shouldSchedule(true, 33, "offerA", "offerA", 0)
        )
        // Same offer after a screenshot/model failure: retry allowed.
        assertTrue(
            OcrSchedulePolicy.shouldSchedule(true, 33, "offerA", "offerA", 1)
        )
        // Ride already known or old Android: never.
        assertFalse(
            OcrSchedulePolicy.shouldSchedule(false, 33, "offerB", null, 0)
        )
        assertFalse(
            OcrSchedulePolicy.shouldSchedule(true, 29, "offerB", null, 0)
        )
    }
}
