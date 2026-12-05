package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxRemoteMediaPresentationTest {
    @Test
    fun clampsVideoSeekPositionsToThePlayableDuration() {
        assertEquals(0, clampFynxMediaSeekPosition(-10, 90_000))
        assertEquals(45_000, clampFynxMediaSeekPosition(45_000, 90_000))
        assertEquals(90_000, clampFynxMediaSeekPosition(120_000, 90_000))
    }

    @Test
    fun zeroOrNegativeDurationCannotProduceAnInvalidSeekPosition() {
        assertEquals(0, clampFynxMediaSeekPosition(1_000, 0))
        assertEquals(0, clampFynxMediaSeekPosition(1_000, -1))
    }
}
