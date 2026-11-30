package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxChatListPresentationTest {
    @Test
    fun draftPreviewTakesPriorityOverLastMessageAndPendingState() {
        assertEquals(
            "Draft: I will send this later",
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
    fun manualUnreadNeverHidesARealUnreadCount() {
        assertEquals(1, chatListUnreadBadgeCount(0, true))
        assertEquals(4, chatListUnreadBadgeCount(4, true))
        assertEquals(0, chatListUnreadBadgeCount(-2, false))
    }
}
