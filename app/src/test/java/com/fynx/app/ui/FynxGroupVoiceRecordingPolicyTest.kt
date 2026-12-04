package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxGroupVoiceRecordingPolicyTest {
    @Test fun excludesCompletedAndCurrentPauseFromDuration() {
        assertEquals(8_000L, groupVoiceRecordingDurationMs(1_000L, 15_000L, 2_000L, 11_000L))
    }

    @Test fun capsDurationAtTwoMinutes() {
        assertEquals(MAX_GROUP_VOICE_DURATION_MS, groupVoiceRecordingDurationMs(1_000L, 200_000L, 0L, 0L))
    }

    @Test fun clampsClockRollbackAndMissingStartToZero() {
        assertEquals(0L, groupVoiceRecordingDurationMs(10_000L, 9_000L, 0L, 0L))
        assertEquals(0L, groupVoiceRecordingDurationMs(0L, 20_000L, 0L, 0L))
    }

    @Test fun restoresInterruptedVoiceAsRetryableWhenItsDurableFileExists() {
        val restored = recoverGroupVoiceRetryPayload(mapOf("temporaryVoiceFile" to "true"), true)
        assertEquals("failed", restored["deliveryState"])
        assertEquals(null, restored["localFileMissing"])
    }

    @Test fun marksInterruptedVoiceUnavailableWhenItsFileWasLost() {
        val restored = recoverGroupVoiceRetryPayload(mapOf("temporaryVoiceFile" to "true"), false)
        assertEquals("failed", restored["deliveryState"])
        assertEquals("true", restored["localFileMissing"])
    }

    @Test fun leavesOrdinaryMessagePayloadUntouched() {
        val payload = mapOf("kind" to "note")
        assertEquals(payload, recoverGroupVoiceRetryPayload(payload, false))
    }

    @Test fun restoresStagedGroupAttachmentAsRetryableWhenFileExists() {
        val restored = recoverGroupAttachmentRetryPayload(
            mapOf("stagedAttachmentFile" to "true", "attachmentFileName" to "plan.pdf"),
            true
        )
        assertEquals("failed", restored["deliveryState"])
        assertEquals(null, restored["localFileMissing"])
        assertEquals("plan.pdf", restored["attachmentFileName"])
    }

    @Test fun marksStagedGroupAttachmentUnavailableWhenFileWasLost() {
        val restored = recoverGroupAttachmentRetryPayload(mapOf("stagedAttachmentFile" to "true"), false)
        assertEquals("failed", restored["deliveryState"])
        assertEquals("true", restored["localFileMissing"])
    }

    @Test fun doesNotChangeNonStagedGroupAttachmentPayload() {
        val payload = mapOf("attachmentFileName" to "plan.pdf")
        assertEquals(payload, recoverGroupAttachmentRetryPayload(payload, false))
    }
}
