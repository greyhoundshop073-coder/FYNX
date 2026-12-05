package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FynxRemoteAudioPresentationTest {
    @Test
    fun accountCacheDirectoriesAreStableAndIsolated() {
        assertEquals(fynxAccountCacheSegment("account-one"), fynxAccountCacheSegment("account-one"))
        assertNotEquals(fynxAccountCacheSegment("account-one"), fynxAccountCacheSegment("account_two"))
        assertEquals(64, fynxAccountCacheSegment("account-one").length)
    }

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