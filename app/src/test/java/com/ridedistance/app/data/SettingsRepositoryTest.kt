package com.ridedistance.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsRepositoryTest {
    @Test
    fun validatesAndNormalizesHttpsUrls() {
        assertEquals(
            "https://router.project-osrm.org/",
            SettingsRepository.validateAndNormalizeHttpsUrl("router.project-osrm.org")
        )
        assertEquals(
            "https://example.com/osrm/",
            SettingsRepository.validateAndNormalizeHttpsUrl("  https://example.com/osrm ")
        )
    }

    @Test
    fun rejectsCleartextHttpAndMalformedUrls() {
        assertNull(SettingsRepository.validateAndNormalizeHttpsUrl("http://192.168.1.5:5000"))
        assertNull(SettingsRepository.validateAndNormalizeHttpsUrl(""))
        assertNull(SettingsRepository.validateAndNormalizeHttpsUrl("not a valid url ://"))
    }
}
