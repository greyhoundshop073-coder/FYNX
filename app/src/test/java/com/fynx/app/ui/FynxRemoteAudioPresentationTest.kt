package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxRemoteAudioPresentationTest {
    @Test
    fun formatsVoiceNoteDurationsAsMinutesAndSeconds() {
        assertEquals("0:00", formatFynxAudioTime(0L))
        assertEquals("0:09", formatFynxAudioTime(9_999L))
        assertEquals("1:00", formatFynxAudioTime(60_000L))
        assertEquals("12:34", formatFynxAudioTime(754_000L))
    }

    @Test
    fun formatsLongVoiceNotesWithHoursAndClampsNegativeValues() {
        assertEquals("1:00:00", formatFynxAudioTime(3_600_000L))
        assertEquals("0:00", formatFynxAudioTime(-500L))
    }
}
