package com.ridedistance.app.routing

import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.maps.GeocodingManager.toPlace
import com.ridedistance.app.maps.NominatimPlace
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RoutingAndGeocodingTest {
    @Test
    fun mergeRoutePointsPreservesOverlappingRoadSegments() {
        val a = Coordinate(31.50, 74.30)
        val b = Coordinate(31.51, 74.31)
        val c = Coordinate(31.52, 74.32)

        val merged = CalculationCoordinator.mergeRoutePoints(
            first = listOf(a, b),
            second = listOf(b, a, c)
        )
        assertEquals(listOf(a, b, a, c), merged)
    }

    @Test(expected = RoutingManager.RoutingException::class)
    fun validateRejectsOutOfRangeLatitude() {
        RoutingManager.validate(Coordinate(91.0, 74.3))
    }

    @Test(expected = RoutingManager.RoutingException::class)
    fun validateRejectsNaNCoordinate() {
        RoutingManager.validate(Coordinate(Double.NaN, 74.3))
    }

    @Test
    fun nominatimPlaceValidatesCoordinatesAndSplitsDisplayName() {
        val valid = NominatimPlace(
            placeId = "123",
            displayName = "Liberty Market, Gulberg III, Lahore",
            lat = "31.5123",
            lon = "74.3412"
        ).toPlace()
        assertNotNull(valid)
        assertEquals("Liberty Market", valid?.name)
        assertEquals("Gulberg III, Lahore", valid?.address)

        val invalid = NominatimPlace(
            placeId = "456",
            displayName = "Nowhere",
            lat = "120.0",
            lon = "74.0"
        ).toPlace()
        assertNull(invalid)
    }

    @Test
    fun routeThroughShortCircuitsIdenticalPointsToZero() = runBlocking {
        val p = Coordinate(31.5123, 74.3412)
        val result = RoutingManager.routeThrough(listOf(p, p, p))
        assertEquals(2, result.legs.size)
        assertEquals(0.0, result.legs[0].distanceMeters, 0.0)
        assertEquals(0.0, result.legs[1].distanceMeters, 0.0)
        assertEquals(listOf(p), result.points)
    }

    @Test(expected = IllegalArgumentException::class)
    fun routeThroughRequiresAtLeastTwoPoints(): Unit = runBlocking {
        RoutingManager.routeThrough(listOf(Coordinate(31.5, 74.3)))
    }
}
