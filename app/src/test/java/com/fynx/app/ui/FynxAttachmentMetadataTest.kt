package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FynxAttachmentMetadataTest {
    @Test fun payloadCarriesFilenameMimeAndKnownSize() {
        val metadata = FynxAttachmentMetadata("contract.pdf", "application/pdf", 2048L)
        assertEquals(
            mapOf(
                "attachmentFileName" to "contract.pdf",
                "attachmentMimeType" to "application/pdf",
                "attachmentByteSize" to "2048"
            ),
            metadata.toMessagePayload()
        )
    }

    @Test fun unknownOrNonPositiveSizeIsNotSerialized() {
        val payload = FynxAttachmentMetadata("notes.txt", "text/plain", 0L).toMessagePayload()
        assertFalse(payload.containsKey("attachmentByteSize"))
        assertEquals("notes.txt", payload["attachmentFileName"])
    }
}
