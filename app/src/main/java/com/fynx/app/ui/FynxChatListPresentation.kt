package com.fynx.app.ui

/**
 * Pure presentation rules for the private Chat directory.
 * The server unread count remains authoritative; a manual unread marker is
 * only a local reminder and must never be presented as a server read receipt.
 */
internal fun chatListUnreadBadgeCount(serverUnreadCount: Int, manuallyUnread: Boolean): Int =
    maxOf(serverUnreadCount.coerceAtLeast(0), if (manuallyUnread) 1 else 0)

internal fun chatListPreviewText(
    lastMessage: String,
    draft: String?,
    pinned: Boolean,
    muted: Boolean,
    pending: Boolean,
    failed: Boolean = false
): String = buildString {
    if (pinned) append("Pinned • ")
    if (muted) append("Muted • ")
    if (failed) append("Failed • ")
    if (pending) append("Pending • ")
    val savedDraft = draft?.takeIf { it.isNotBlank() }
    if (savedDraft != null) {
        append("Draft: ").append(savedDraft)
    } else {
        append(lastMessage.ifBlank { "No messages yet" })
    }
}

/** Only explicit terminal failure metadata is shown as Failed in the Chat directory. */
internal fun hasFailedOutgoingChatMessage(messages: List<ChatMessage>): Boolean =
    messages.any {
        it.fromMe && !it.deleted &&
            it.messagePayload["deliveryState"].equals("failed", ignoreCase = true)
    }

/** Only outgoing, non-deleted messages without server delivery confirmation are pending. */
internal fun hasPendingOutgoingChatMessage(messages: List<ChatMessage>): Boolean =
    messages.any {
        it.fromMe && !it.delivered && !it.deleted &&
            !it.messagePayload["deliveryState"].equals("failed", ignoreCase = true)
    }

internal data class ChatListIndicatorSnapshot(
    val drafts: Map<String, String>,
    val pendingRecipients: Set<String>,
    val failedRecipients: Set<String>,
    val manuallyUnreadRecipients: Set<String>
)

internal enum class ChatListUnreadMenuAction {
    MARK_READ,
    CLEAR_LOCAL_REMINDER,
    MARK_UNREAD
}

internal fun chatListUnreadMenuAction(
    serverUnreadCount: Int,
    manuallyUnread: Boolean
): ChatListUnreadMenuAction = when {
    serverUnreadCount > 0 -> ChatListUnreadMenuAction.MARK_READ
    manuallyUnread -> ChatListUnreadMenuAction.CLEAR_LOCAL_REMINDER
    else -> ChatListUnreadMenuAction.MARK_UNREAD
}

internal fun chatListUnreadMenuLabel(action: ChatListUnreadMenuAction): String = when (action) {
    ChatListUnreadMenuAction.MARK_READ -> "Mark as read"
    ChatListUnreadMenuAction.CLEAR_LOCAL_REMINDER -> "Clear unread reminder"
    ChatListUnreadMenuAction.MARK_UNREAD -> "Mark unread on this device"
}
