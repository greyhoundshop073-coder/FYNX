package com.fynx.app.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FynxProductionMessagingMessagePayloadTest {
    @Test fun readsCamelCasePayloadReturnedByPrivateMessageApi() {
        val parsed = FynxProductionMessaging.fromJson(
            JSONObject(
                """{"id":"123","senderId":"1","recipientId":"2","text":"Document","messagePayload":{"attachmentFileName":"FYNX_Project_Brief.pdf","attachmentMimeType":"application/pdf","attachmentByteSize":153600}}"""
            )
        )
        assertEquals("FYNX_Project_Brief.pdf", parsed.messagePayload["attachmentFileName"])
        assertEquals("application/pdf", parsed.messagePayload["attachmentMimeType"])
        assertEquals("153600", parsed.messagePayload["attachmentByteSize"])
    }

    @Test fun retainsSnakeCasePayloadCompatibility() {
        val parsed = FynxProductionMessaging.fromJson(
            JSONObject(
                """{"id":"124","sender_id":"1","recipient_id":"2","text":"Document","message_payload":{"attachmentFileName":"notes.txt","attachmentMimeType":"text/plain"}}"""
            )
        )
        assertEquals("notes.txt", parsed.messagePayload["attachmentFileName"])
        assertEquals("text/plain", parsed.messagePayload["attachmentMimeType"])
    }
}
