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
    @Test fun resolvesGiphyStickerMediaOnlyForValidatedStructuredStickerPayload() {
        val parsed = FynxProductionMessaging.fromJson(
            JSONObject(
                """{"id":"125","senderId":"1","recipientId":"2","text":"","messageType":"sticker","messagePayload":{"provider":"giphy","mediaKind":"sticker","giphyId":"celebrate_123","title":"Celebrate"}}"""
            )
        )
        assertEquals("/api/stickers/media/celebrate_123", parsed.mediaUrl)
        assertEquals("sticker", parsed.messageType)
        assertEquals("https://fynx.app/api/stickers/media/celebrate_123",
            FynxProductionMessaging.toChatMessage(parsed, "2").attachmentUri)
    }

    @Test fun rejectsUntrustedStickerMediaKindWhenResolvingGiphyMedia() {
        val parsed = FynxProductionMessaging.fromJson(
            JSONObject(
                """{"id":"126","senderId":"1","recipientId":"2","text":"","messageType":"sticker","messagePayload":{"provider":"giphy","mediaKind":"gif","giphyId":"celebrate_123"}}"""
            )
        )
        assertEquals(null, parsed.mediaUrl)
        assertEquals(null, FynxProductionMessaging.toChatMessage(parsed, "2").attachmentUri)
    }

}
