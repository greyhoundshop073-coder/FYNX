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
