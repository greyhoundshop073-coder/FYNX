package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxConversationPresentationTest {

    @Test
    fun deliveryStatesHaveDistinctHonestAccessibilityLabels() {
        assertEquals(
            listOf("Pending", "Sending", "Sent", "Delivered", "Read", "Failed to send"),
            FynxMessageDeliveryState.values().map { it.accessibilityLabel }
        )
        assertEquals(
            FynxMessageDeliveryState.values().size,
            FynxMessageDeliveryState.values().map { it.accessibilityLabel }.toSet().size
        )
    }

    @Test
    fun incomingMessagesDoNotShowOutgoingDeliveryTicks() {
        assertEquals(null, message(timestamp = 1L, username = "@peer").fynxDeliveryState())
    }

    @Test
    fun offlineOutboxMessageRemainsPending() {
        val pending = message(timestamp = 1L, fromMe = true, username = null).copy(id = "offline-1")
        assertEquals(FynxMessageDeliveryState.PENDING, pending.fynxDeliveryState())
    }

    @Test
    fun localPendingUploadRemainsPending() {
        val pending = message(timestamp = 1L, fromMe = true, username = null).copy(
            messagePayload = mapOf("pendingLocalUpload" to "true")
        )
        assertEquals(FynxMessageDeliveryState.PENDING, pending.fynxDeliveryState())
    }

    @Test
    fun explicitSendingAndFailureStatesAreNotReportedAsSent() {
        val base = message(timestamp = 1L, fromMe = true, username = null)
        assertEquals(
            FynxMessageDeliveryState.SENDING,
            base.copy(messagePayload = mapOf("deliveryState" to "sending")).fynxDeliveryState()
        )
        assertEquals(
            FynxMessageDeliveryState.FAILED,
            base.copy(messagePayload = mapOf("deliveryState" to "failed")).fynxDeliveryState()
        )
    }

    @Test
    fun serverAcceptedMessagesRequireExplicitSentEvidence() {
        val base = message(timestamp = 1L, fromMe = true, username = null)
        assertEquals(FynxMessageDeliveryState.READ, base.copy(read = true).fynxDeliveryState())
        assertEquals(FynxMessageDeliveryState.DELIVERED, base.copy(delivered = true).fynxDeliveryState())
        assertEquals(FynxMessageDeliveryState.PENDING, base.fynxDeliveryState())
        assertEquals(
            FynxMessageDeliveryState.SENT,
            base.copy(messagePayload = mapOf("deliveryState" to "sent")).fynxDeliveryState()
        )
        assertEquals(
            FynxMessageDeliveryState.READ,
            base.copy(readBy = listOf("group-member"), messagePayload = mapOf("deliveryState" to "sent")).fynxDeliveryState()
        )
        assertEquals(FynxMessageDeliveryState.PENDING, base.copy(id = "offline-queued").fynxDeliveryState())
        assertEquals(
            FynxMessageDeliveryState.PENDING,
            base.copy(messagePayload = mapOf("pendingLocalUpload" to "true")).fynxDeliveryState()
        )
    }

    @Test
    fun serverAcknowledgementUsesReceiptFlagsAndClearsLocalOutboxState() {
        val remote = FynxProductionMessaging.RemoteMessage(
            id = "server-delivered-1",
            senderId = "local-user",
            senderUsername = "owner",
            recipientId = "peer-id",
            recipientUsername = "peer",
            text = "",
            timestamp = 1L,
            delivered = true,
            read = false,
            edited = false,
            deleted = false,
            replyToId = null,
            messageType = "location",
            messagePayload = mapOf("latitude" to "6.5244", "longitude" to "3.3792", "deliveryState" to "pending")
        )
        val delivered = FynxProductionMessaging.toChatMessage(remote, "local-user")
        assertTrue(delivered.delivered)
        assertFalse(delivered.messagePayload.containsKey("deliveryState"))
        assertEquals(FynxMessageDeliveryState.DELIVERED, delivered.fynxDeliveryState())

        val sent = FynxProductionMessaging.toChatMessage(remote.copy(
            id = "server-sent-1",
            delivered = false,
            messagePayload = mapOf("latitude" to "6.5244", "longitude" to "3.3792")
        ), "local-user")
        assertEquals("sent", sent.messagePayload["deliveryState"])
        assertEquals(FynxMessageDeliveryState.SENT, sent.fynxDeliveryState())

        val read = FynxProductionMessaging.toChatMessage(remote.copy(read = true), "local-user")
        assertFalse(read.messagePayload.containsKey("deliveryState"))
        assertEquals(FynxMessageDeliveryState.READ, read.fynxDeliveryState())
    }

    @Test
    fun serverEchoReconcilesOneMatchingPendingMessage() {
        val pending = message(timestamp = 10_000L, fromMe = true, username = null).copy(id = "local-1", delivered = false)
        val echo = pending.copy(id = "server-1", timestamp = 10_800L, delivered = true)
        assertEquals("local-1", findFynxAcknowledgedPendingMessageId(listOf(pending), echo, setOf("server-1")))
    }

    @Test
    fun ambiguousPendingDuplicatesAreNotReconciled() {
        val one = message(timestamp = 10_000L, fromMe = true, username = null).copy(id = "local-1", delivered = false)
        val two = one.copy(id = "local-2", timestamp = 10_100L)
        val echo = one.copy(id = "server-1", timestamp = 10_200L, delivered = true)
        assertEquals(null, findFynxAcknowledgedPendingMessageId(listOf(one, two), echo, setOf("server-1")))
    }

    @Test
    fun explicitReceiptStateCanRepresentBackendConfirmedDelivery() {
        val base = message(timestamp = 1L, fromMe = true, username = null)
        assertEquals(
            FynxMessageDeliveryState.DELIVERED,
            base.copy(messagePayload = mapOf("deliveryState" to "delivered")).fynxDeliveryState()
        )
    }

    @Test
    fun sameAdjacentSenderWithinWindowCanShareHeaderAndAvatar() {
        val previous = message(timestamp = 10_000L, username = "@Alice")
        val current = message(timestamp = 11_000L, username = "alice")

        assertFalse(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun differentSendersAlwaysStartANewSenderGroup() {
        val previous = message(timestamp = 10_000L, username = "@alice")
        val current = message(timestamp = 11_000L, username = "@bob")

        assertTrue(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun consecutiveMessagesFromCurrentUserShareSenderGroup() {
        val previous = message(timestamp = 10_000L, fromMe = true, username = null)
        val current = message(timestamp = 11_000L, fromMe = true, username = null)

        assertFalse(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun messagesOutsideGroupingWindowStartANewSenderGroup() {
        val previous = message(timestamp = 10_000L, username = "@alice")
        val current = message(timestamp = 10_000L + 5 * 60 * 1000L + 1L, username = "@alice")

        assertTrue(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun reversedTimestampsFailOpenAndShowSenderIdentity() {
        val previous = message(timestamp = 12_000L, username = "@alice")
        val current = message(timestamp = 11_000L, username = "@alice")

        assertTrue(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun missingSenderIdentityDoesNotAccidentallyMergeDifferentPeople() {
        val previous = message(timestamp = 10_000L, username = null, name = null)
        val current = message(timestamp = 11_000L, username = null, name = null)

        assertTrue(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun displayNameAloneIsNotTreatedAsStableSenderIdentity() {
        val previous = message(timestamp = 10_000L, username = null, name = "Alex")
        val current = message(timestamp = 11_000L, username = null, name = "Alex")

        assertTrue(shouldShowGroupSenderHeader(previous, current))
    }

    @Test
    fun groupingWindowCanBeDisabledSafely() {
        val previous = message(timestamp = 10_000L, username = "@alice")
        val current = message(timestamp = 10_000L, username = "@alice")

        assertTrue(shouldShowGroupSenderHeader(previous, current, groupingWindowMillis = -1L))
    }

    private fun message(
        timestamp: Long,
        fromMe: Boolean = false,
        username: String?,
        name: String? = "Alice"
    ) = ChatMessage(
        text = "message",
        fromMe = fromMe,
        id = "message-" + timestamp + "-" + (username ?: "anonymous") + "-" + fromMe,
        timestamp = timestamp,
        senderUsername = username,
        senderName = name
    )
}
