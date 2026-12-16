package com.ridedistance.app.analytics

import com.ridedistance.app.analytics.InstallCounter.Event
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallCounterTest {

    @Test
    fun `first launch sends first open and daily active`() {
        assertEquals(
            listOf(Event.FIRST_OPEN, Event.DAILY_ACTIVE),
            InstallCounter.eventsDue(
                firstOpenSent = false,
                lastDailyActiveDate = null,
                today = "2026-12-16",
                analyticsEnabled = true
            )
        )
    }

    @Test
    fun `first open is sent only once`() {
        assertEquals(
            listOf(Event.DAILY_ACTIVE),
            InstallCounter.eventsDue(
                firstOpenSent = true,
                lastDailyActiveDate = "2026-12-15",
                today = "2026-12-16",
                analyticsEnabled = true
            )
        )
    }

    @Test
    fun `daily active throttled to once per day`() {
        assertEquals(
            emptyList<Event>(),
            InstallCounter.eventsDue(
                firstOpenSent = true,
                lastDailyActiveDate = "2026-12-16",
                today = "2026-12-16",
                analyticsEnabled = true
            )
        )
    }

    @Test
    fun `kill switch disables all pings`() {
        assertEquals(
            emptyList<Event>(),
            InstallCounter.eventsDue(
                firstOpenSent = false,
                lastDailyActiveDate = null,
                today = "2026-12-16",
                analyticsEnabled = false
            )
        )
    }
}
