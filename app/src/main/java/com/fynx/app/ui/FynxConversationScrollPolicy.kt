package com.fynx.app.ui

/**
 * The kind of list mutation that caused a message-list recomposition.
 *
 * These values deliberately distinguish new messages from history pagination,
 * acknowledgement reconciliation and search results. Those operations must not all
 * trigger the same scroll effect.
 */
enum class FynxConversationListMutation {
    INITIAL_LOAD,
    INCOMING_MESSAGE,
    OUTGOING_MESSAGE,
    ACKNOWLEDGEMENT_RECONCILIATION,
    OLDER_HISTORY_PAGE,
    SEARCH_RESULTS,
    LOCAL_UPDATE
}

enum class FynxConversationScrollAction {
    FOLLOW_LATEST,
    PRESERVE_READING_POSITION,
    SHOW_SEARCH_RESULTS
}

data class FynxConversationScrollDecision(
    val action: FynxConversationScrollAction,
    val unreadMessageDelta: Int = 0,
    val clearUnreadCount: Boolean = false
)

/**
 * Pure policy for deciding how an active conversation should react to list changes.
 *
 * Callers determine [isNearBottom] from the active LazyListState and pass the mutation
 * they actually performed. This prevents search/history loads and server acknowledgements
 * from being mistaken for a genuinely new live message.
 */
fun decideFynxConversationScroll(
    mutation: FynxConversationListMutation,
    isNearBottom: Boolean,
    hasRestoredReadingPosition: Boolean,
    isSearchActive: Boolean
): FynxConversationScrollDecision {
    if (mutation == FynxConversationListMutation.SEARCH_RESULTS || isSearchActive) {
        return FynxConversationScrollDecision(
            action = FynxConversationScrollAction.SHOW_SEARCH_RESULTS,
            unreadMessageDelta = if (isSearchActive && mutation == FynxConversationListMutation.INCOMING_MESSAGE) 1 else 0
        )
    }

    return when (mutation) {
        FynxConversationListMutation.INITIAL_LOAD -> {
            if (hasRestoredReadingPosition) {
                FynxConversationScrollDecision(FynxConversationScrollAction.PRESERVE_READING_POSITION)
            } else {
                FynxConversationScrollDecision(
                    action = FynxConversationScrollAction.FOLLOW_LATEST,
                    clearUnreadCount = true
                )
            }
        }

        FynxConversationListMutation.INCOMING_MESSAGE -> {
            if (isNearBottom) {
                FynxConversationScrollDecision(
                    action = FynxConversationScrollAction.FOLLOW_LATEST,
                    clearUnreadCount = true
                )
            } else {
                FynxConversationScrollDecision(
                    action = FynxConversationScrollAction.PRESERVE_READING_POSITION,
                    unreadMessageDelta = 1
                )
            }
        }

        FynxConversationListMutation.OUTGOING_MESSAGE -> {
            FynxConversationScrollDecision(
                action = FynxConversationScrollAction.FOLLOW_LATEST,
                clearUnreadCount = true
            )
        }

        FynxConversationListMutation.ACKNOWLEDGEMENT_RECONCILIATION,
        FynxConversationListMutation.OLDER_HISTORY_PAGE,
        FynxConversationListMutation.LOCAL_UPDATE -> {
            FynxConversationScrollDecision(
                action = FynxConversationScrollAction.PRESERVE_READING_POSITION
            )
        }

        FynxConversationListMutation.SEARCH_RESULTS -> {
            FynxConversationScrollDecision(
                action = FynxConversationScrollAction.SHOW_SEARCH_RESULTS
            )
        }
    }
}


/** Keep unread arrivals visible while the reader is inside an active search. */
fun shouldClearFynxUnreadCount(isNearBottom: Boolean, isSearchActive: Boolean): Boolean =
    isNearBottom && !isSearchActive
