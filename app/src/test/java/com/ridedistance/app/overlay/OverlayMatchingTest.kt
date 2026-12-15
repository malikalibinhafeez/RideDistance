package com.ridedistance.app.overlay

import com.ridedistance.app.data.model.Place
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayMatchingTest {
    @Test
    fun matchesClearAddressResult() {
        val place = Place(
            name = "Liberty Market",
            address = "Gulberg III, Lahore, Punjab, Pakistan",
            latitude = 31.5123,
            longitude = 74.3412
        )
        assertTrue(OverlayService.matchesQuery("Liberty Market, Gulberg", place))
    }

    @Test
    fun matchesSingleDistinctiveToken() {
        val place = Place(
            name = "Askari X",
            address = "Lahore, Punjab, Pakistan",
            latitude = 31.54,
            longitude = 74.41
        )
        assertTrue(OverlayService.matchesQuery("Askari 10", place))
    }

    @Test
    fun rejectsCityOnlyFallbackForMultiWordQuery() {
        val cityOnly = Place(
            name = "Lahore",
            address = "Punjab, Pakistan",
            latitude = 31.5204,
            longitude = 74.3587
        )
        assertFalse(OverlayService.matchesQuery("Unknown Colony, Lahore", cityOnly))
    }

    @Test
    fun rejectsQueriesContainingOnlyGenericWords() {
        val place = Place(
            name = "Main Boulevard",
            address = "Gulberg, Lahore",
            latitude = 31.51,
            longitude = 74.35
        )
        assertFalse(OverlayService.matchesQuery("Near Main Road Street", place))
    }
}
