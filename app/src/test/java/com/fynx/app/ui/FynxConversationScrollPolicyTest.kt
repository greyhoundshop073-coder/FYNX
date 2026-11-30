package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxConversationScrollPolicyTest {

    @Test
    fun firstLoadWithoutRestoredPositionStartsAtLatest() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.INITIAL_LOAD,
            isNearBottom = false,
            hasRestoredReadingPosition = false,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.FOLLOW_LATEST, decision.action)
        assertTrue(decision.clearUnreadCount)
    }

    @Test
    fun firstLoadWithRestoredPositionDoesNotDestroyReaderAnchor() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.INITIAL_LOAD,
            isNearBottom = false,
            hasRestoredReadingPosition = true,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.PRESERVE_READING_POSITION, decision.action)
        assertFalse(decision.clearUnreadCount)
    }

    @Test
    fun incomingMessageAtBottomFollowsLatestAndClearsUnreadCount() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.INCOMING_MESSAGE,
            isNearBottom = true,
            hasRestoredReadingPosition = false,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.FOLLOW_LATEST, decision.action)
        assertTrue(decision.clearUnreadCount)
        assertEquals(0, decision.unreadMessageDelta)
    }

    @Test
    fun incomingMessageWhileReadingHistoryPreservesPositionAndIncrementsUnread() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.INCOMING_MESSAGE,
            isNearBottom = false,
            hasRestoredReadingPosition = true,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.PRESERVE_READING_POSITION, decision.action)
        assertEquals(1, decision.unreadMessageDelta)
        assertFalse(decision.clearUnreadCount)
    }

    @Test
    fun sendingOwnMessageFollowsLatest() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.OUTGOING_MESSAGE,
            isNearBottom = false,
            hasRestoredReadingPosition = true,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.FOLLOW_LATEST, decision.action)
        assertTrue(decision.clearUnreadCount)
    }

    @Test
    fun acknowledgementDoesNotCauseScrollJump() {
        assertPreservesPosition(FynxConversationListMutation.ACKNOWLEDGEMENT_RECONCILIATION)
    }

    @Test
    fun olderHistoryPageDoesNotCauseScrollJump() {
        assertPreservesPosition(FynxConversationListMutation.OLDER_HISTORY_PAGE)
    }

    @Test
    fun localMessageUpdateDoesNotCauseScrollJump() {
        assertPreservesPosition(FynxConversationListMutation.LOCAL_UPDATE)
    }

    @Test
    fun searchResultsAreHandledAsTheirOwnScrollMode() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.SEARCH_RESULTS,
            isNearBottom = true,
            hasRestoredReadingPosition = false,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.SHOW_SEARCH_RESULTS, decision.action)
    }

    @Test
    fun liveMessagesDoNotPullTheReaderAwayFromActiveSearch() {
        val decision = decideFynxConversationScroll(
            FynxConversationListMutation.INCOMING_MESSAGE,
            isNearBottom = true,
            hasRestoredReadingPosition = false,
            isSearchActive = true
        )

        assertEquals(FynxConversationScrollAction.SHOW_SEARCH_RESULTS, decision.action)
        assertEquals(1, decision.unreadMessageDelta)
    }

    @Test
    fun unreadCountIsPreservedWhileSearchIsActiveEvenAtLatestSearchResult() {
        assertFalse(shouldClearFynxUnreadCount(isNearBottom = true, isSearchActive = true))
    }

    @Test
    fun unreadCountClearsWhenReaderReturnsToLatestOutsideSearch() {
        assertTrue(shouldClearFynxUnreadCount(isNearBottom = true, isSearchActive = false))
    }

    @Test
    fun unreadCountDoesNotClearWhenReaderIsAwayFromLatest() {
        assertFalse(shouldClearFynxUnreadCount(isNearBottom = false, isSearchActive = false))
    }

    private fun assertPreservesPosition(mutation: FynxConversationListMutation) {
        val decision = decideFynxConversationScroll(
            mutation,
            isNearBottom = false,
            hasRestoredReadingPosition = true,
            isSearchActive = false
        )

        assertEquals(FynxConversationScrollAction.PRESERVE_READING_POSITION, decision.action)
        assertEquals(0, decision.unreadMessageDelta)
        assertFalse(decision.clearUnreadCount)
    }
}
