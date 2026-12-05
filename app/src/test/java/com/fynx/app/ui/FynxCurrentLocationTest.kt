package com.fynx.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxCurrentLocationTest {
    @Test
    fun acceptsFreshLocationTimestamp() {
        assertTrue(isFynxLocationTimestampFresh(1_000_000L, 1_060_000L))
    }

    @Test
    fun rejectsLocationOlderThanTwoMinutes() {
        assertFalse(isFynxLocationTimestampFresh(1_000_000L, 1_120_001L))
    }

    @Test
    fun rejectsFutureDatedLocationTimestamp() {
        assertFalse(isFynxLocationTimestampFresh(1_060_001L, 1_060_000L))
    }

    @Test
    fun acceptsTimestampAtMaximumAgeBoundary() {
        assertTrue(isFynxLocationTimestampFresh(1_000_000L, 1_120_000L))
    }

    @Test
    fun rejectsTimestampBeyondMaximumAgeBoundary() {
        assertFalse(isFynxLocationTimestampFresh(1_000_000L, 1_120_001L))
    }
}
