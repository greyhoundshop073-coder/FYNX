package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxChatListPresentationTest {
    @Test
    fun draftPreviewTakesPriorityOverLastMessageAndPendingState() {
        assertEquals(
            "Pending • Draft: I will send this later",
            chatListPreviewText(
                lastMessage = "Previous message",
                draft = "I will send this later",
                pinned = false,
                muted = false,
                pending = true
            )
        )
    }

    @Test
    fun pinnedMutedAndPendingStatesRemainVisibleWithoutDraft() {
        assertEquals(
            "Pinned • Muted • Pending • Hello",
            chatListPreviewText(
                lastMessage = "Hello",
                draft = null,
                pinned = true,
                muted = true,
                pending = true
            )
        )
    }

    @Test
    fun blankDraftFallsBackToLatestMessage() {
        assertEquals(
            "No messages yet",
            chatListPreviewText(
                lastMessage = "",
                draft = "  \n ",
                pinned = false,
                muted = false,
                pending = false
            )
        )
    }

    @Test
    fun onlyUndeliveredOutgoingMessagesShowPending() {
        assertTrue(
            hasPendingOutgoingChatMessage(
                listOf(ChatMessage(text = "queued", fromMe = true, delivered = false))
            )
        )
        assertFalse(
            hasPendingOutgoingChatMessage(
                listOf(ChatMessage(text = "incoming", fromMe = false, delivered = false))
            )
        )
        assertFalse(
            hasPendingOutgoingChatMessage(
                listOf(ChatMessage(text = "delivered", fromMe = true, delivered = true))
            )
        )
        assertFalse(
            hasPendingOutgoingChatMessage(
                listOf(ChatMessage(text = "deleted", fromMe = true, delivered = false, deleted = true))
            )
        )
    }

    @Test
    fun explicitOutgoingFailureIsNotMisclassifiedAsPending() {
        val failed = ChatMessage(
            text = "send failed",
            fromMe = true,
            delivered = false,
            messagePayload = mapOf("deliveryState" to "failed")
        )
        assertTrue(hasFailedOutgoingChatMessage(listOf(failed)))
        assertFalse(hasPendingOutgoingChatMessage(listOf(failed)))

        val incoming = failed.copy(fromMe = false)
        assertFalse(hasFailedOutgoingChatMessage(listOf(incoming)))

        val serverAccepted = failed.copy(messagePayload = mapOf("deliveryState" to "sent"))
        assertFalse(hasPendingOutgoingChatMessage(listOf(serverAccepted)))
    }

    @Test
    fun transientRetryStatesRemainPendingUntilExplicitTerminalFailure() {
        listOf("queued", "retrying", "pending", "sending").forEach { state ->
            val retryable = ChatMessage(
                text = "still retryable",
                fromMe = true,
                delivered = false,
                messagePayload = mapOf("deliveryState" to state)
            )
            assertTrue("$state must remain Pending", hasPendingOutgoingChatMessage(listOf(retryable)))
            assertFalse("$state must not be Failed", hasFailedOutgoingChatMessage(listOf(retryable)))
        }

        val terminalFailure = ChatMessage(
            text = "terminal failure",
            fromMe = true,
            delivered = false,
            messagePayload = mapOf("deliveryState" to "FAILED")
        )
        assertTrue(hasFailedOutgoingChatMessage(listOf(terminalFailure)))
        assertFalse(hasPendingOutgoingChatMessage(listOf(terminalFailure)))
    }

    @Test
    fun failedPendingAndDraftIndicatorsCanAllRemainVisible() {
        assertEquals(
            "Failed • Pending • Draft: follow-up",
            chatListPreviewText(
                lastMessage = "Previous message",
                draft = "follow-up",
                pinned = false,
                muted = false,
                pending = true,
                failed = true
            )
        )
    }

    @Test
    fun unreadMenuDistinguishesServerUnreadAndLocalReminderActions() {
        assertEquals(
            ChatListUnreadMenuAction.MARK_READ,
            chatListUnreadMenuAction(serverUnreadCount = 2, manuallyUnread = true)
        )
        assertEquals(
            ChatListUnreadMenuAction.CLEAR_LOCAL_REMINDER,
            chatListUnreadMenuAction(serverUnreadCount = 0, manuallyUnread = true)
        )
        assertEquals(
            ChatListUnreadMenuAction.MARK_UNREAD,
            chatListUnreadMenuAction(serverUnreadCount = 0, manuallyUnread = false)
        )
        assertEquals(
            "Clear unread reminder",
            chatListUnreadMenuLabel(ChatListUnreadMenuAction.CLEAR_LOCAL_REMINDER)
        )
    }

    @Test
    fun manualUnreadNeverHidesARealUnreadCount() {
        assertEquals(1, chatListUnreadBadgeCount(0, true))
        assertEquals(4, chatListUnreadBadgeCount(4, true))
        assertEquals(0, chatListUnreadBadgeCount(-2, false))
    }
}
