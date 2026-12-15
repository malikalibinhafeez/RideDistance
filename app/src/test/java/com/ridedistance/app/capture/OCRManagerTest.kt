package com.ridedistance.app.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class OCRManagerTest {
    @Test
    fun parsesInlineFromToRoute() {
        val result = OCRManager.parseRecognizedLines(
            listOf("From Liberty Market, Gulberg to DHA Phase 5, Lahore")
        )
        assertEquals("Liberty Market, Gulberg", result.pickupGuess)
        assertEquals("DHA Phase 5, Lahore", result.dropoffGuess)
        assertEquals("Check the detected addresses before calculating.", result.confidenceNote)
    }

    @Test
    fun parsesMultilineLabelsEvenWithDuplicateLines() {
        val result = OCRManager.parseRecognizedLines(
            listOf(
                "Pickup",
                "Block A, Model Town",
                "Drop-off",
                "Block A, Johar Town",
                "Pickup"
            )
        )
        assertEquals("Block A, Model Town", result.pickupGuess)
        assertEquals("Block A, Johar Town", result.dropoffGuess)
    }

    @Test
    fun ignoresShortToInsideWordsLikeTownship() {
        val result = OCRManager.parseRecognizedLines(
            listOf(
                "Township Sector B1",
                "Faisal Town Lahore"
            )
        )
        assertNull(result.pickupGuess)
        assertNull(result.dropoffGuess)
        assertEquals("Location not detected. Please select manually.", result.confidenceNote)
    }

    @Test
    fun filtersUiNoiseFromAddressCandidates() {
        val result = OCRManager.parseRecognizedLines(
            listOf(
                "PKR 350 (15 min)",
                "Rs. 280",
                "12 min away",
                "Accept ride",
                "Gulberg III, Lahore"
            )
        )
        assertFalse(result.candidates.any { it.contains("PKR") || it.contains("Rs.") || it.contains("12 min") })
    }
}
