package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FynxGroupStructuredMessageTest {
    @Test
    fun mapsLocationPayloadFromRealtimeAndHistoryMessageShape() {
        val remote = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"location-12345678","text":"Location","senderUsername":"alice","timestamp":1700000000000,"messageType":"location","messagePayload":{"latitude":"6.5244","longitude":"3.3792"}}"""
        ) ?: error("location message did not parse")

        val message = FynxGroupRemoteClient.toChatMessage(remote, "bob", "https://fynx.app")
        assertEquals("location", message.messageType)
        assertEquals("6.5244", message.messagePayload["latitude"])
        assertEquals("3.3792", message.messagePayload["longitude"])
        assertEquals("Location", message.text)
    }

    @Test
    fun mapsContactPayloadWithoutLeakingExtraServerFields() {
        val remote = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"contact-12345678","text":"Shared contact","senderUsername":"alice","timestamp":1700000000000,"messageType":"contact","messagePayload":{"displayName":"Ada","phone":"+2348000000000","username":"ada","secret":"ignored"}}"""
        ) ?: error("contact message did not parse")

        val message = FynxGroupRemoteClient.toChatMessage(remote, "bob", "https://fynx.app")
        assertEquals("contact", message.messageType)
        assertEquals("Ada", message.messagePayload["displayName"])
        assertEquals("+2348000000000", message.messagePayload["phone"])
        assertEquals("ada", message.messagePayload["username"])
        assertNull(message.messagePayload["secret"])
    }

    @Test
    fun mapsGiphyStickerPayloadFromRealtimeAndHistoryMessageShape() {
        val remote = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"sticker-12345678","text":"Sticker","senderUsername":"alice","timestamp":1700000000000,"messageType":"sticker","messagePayload":{"provider":"giphy","mediaKind":"sticker","giphyId":"celebrate_123","title":"Celebrate","secret":"ignored"}}"""
        ) ?: error("GIPHY sticker message did not parse")

        val message = FynxGroupRemoteClient.toChatMessage(remote, "bob", "https://fynx.app")
        assertEquals("sticker", message.messageType)
        assertEquals("giphy", message.messagePayload["provider"])
        assertEquals("sticker", message.messagePayload["mediaKind"])
        assertEquals("celebrate_123", message.messagePayload["giphyId"])
        assertEquals("Celebrate", message.messagePayload["title"])
        assertNull(message.messagePayload["secret"])
    }

    @Test
    fun groupVideoNotesUseNoTextCaptionSoTheCircleRemainsMediaOnly() {
        assertEquals("", fynxGroupAttachmentMessageText("video_note"))
        assertEquals("Video", fynxGroupAttachmentMessageText("video"))
    }

    @Test
    fun groupAttachmentLabelsRemainCorrectForOtherMedia() {
        assertEquals("Photo", fynxGroupAttachmentMessageText("image"))
        assertEquals("Voice message", fynxGroupAttachmentMessageText("audio"))
        assertEquals("File", fynxGroupAttachmentMessageText("document"))
    }

    @Test
    fun oldGroupMessagesRemainOrdinaryTextMessages() {
        val remote = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"plain-12345678","text":"Hello","senderUsername":"alice","timestamp":1700000000000}"""
        ) ?: error("legacy message did not parse")

        assertEquals("text", remote.messageType)
        assertEquals(emptyMap<String, String>(), remote.messagePayload)
    }
}
