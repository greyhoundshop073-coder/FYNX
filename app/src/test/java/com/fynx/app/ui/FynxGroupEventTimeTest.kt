package com.fynx.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class FynxGroupEventTimeTest {
    @Test
    fun serializesSelectedLocalDateAndTimeAsTheCorrectUtcInstant() {
        val localDate = LocalDate.of(2026, 11, 30)
        val localTime = LocalTime.of(19, 30)
        val zone = ZoneId.of("Africa/Lagos")

        val instant = Instant.parse(groupEventInstant(localDate, localTime, zone))

        assertEquals(Instant.parse("2026-11-30T18:30:00Z"), instant)
        assertEquals(LocalDateTime.of(localDate, localTime), instant.atZone(zone).toLocalDateTime())
    }

    @Test
    fun usesTheEventDateOffsetWhenTheEventFallsAcrossDaylightSavingTime() {
        val zone = ZoneId.of("America/New_York")

        val beforeDst = Instant.parse(
            groupEventInstant(
                LocalDate.of(2026, 2, 9),
                LocalTime.of(10, 45),
                zone
            )
        )
        val afterDst = Instant.parse(
            groupEventInstant(
                LocalDate.of(2026, 3, 9),
                LocalTime.of(10, 45),
                zone
            )
        )

        assertEquals(Instant.parse("2026-02-09T15:45:00Z"), beforeDst)
        assertEquals(Instant.parse("2026-03-09T14:45:00Z"), afterDst)
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsLocalTimesThatDoNotExistDuringTheSpringClockChange() {
        groupEventInstant(
            LocalDate.of(2026, 3, 8),
            LocalTime.of(2, 30),
            ZoneId.of("America/New_York")
        )
    }

    @Test
    fun choosesTheEarlierOffsetForAnAmbiguousFallBackTime() {
        val instant = Instant.parse(
            groupEventInstant(
                LocalDate.of(2026, 11, 1),
                LocalTime.of(1, 30),
                ZoneId.of("America/New_York")
            )
        )

        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), instant)
    }

}
