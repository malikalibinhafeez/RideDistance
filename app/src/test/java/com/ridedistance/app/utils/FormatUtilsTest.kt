package com.ridedistance.app.utils

import com.ridedistance.app.data.model.DistanceFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatUtilsTest {
    @Test
    fun formatsInvalidAndNullAsDash() {
        assertEquals("—", FormatUtils.formatDistance(null, DistanceFormat.KM))
        assertEquals("—", FormatUtils.formatDistance(Double.NaN, DistanceFormat.KM))
        assertEquals("—", FormatUtils.formatDistance(Double.POSITIVE_INFINITY, DistanceFormat.METERS))
    }

    @Test
    fun formatsSubKilometerAsMetersEvenInKmMode() {
        assertEquals("0 meters", FormatUtils.formatDistance(0.0, DistanceFormat.KM))
        assertEquals("850 meters", FormatUtils.formatDistance(850.4, DistanceFormat.KM))
    }

    @Test
    fun formatsKilometersAndMetersRespectingSetting() {
        assertEquals("2.45 KM", FormatUtils.formatDistance(2450.0, DistanceFormat.KM))
        assertEquals("2450 meters", FormatUtils.formatDistance(2450.0, DistanceFormat.METERS))
    }
}
