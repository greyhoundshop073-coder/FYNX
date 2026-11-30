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
    pending: Boolean
): String = buildString {
    if (pinned) append("Pinned • ")
    if (muted) append("Muted • ")
    val savedDraft = draft?.takeIf { it.isNotBlank() }
    if (savedDraft != null) {
        append("Draft: ").append(savedDraft)
    } else {
        if (pending) append("Pending • ")
        append(lastMessage.ifBlank { "No messages yet" })
    }
}

/** Only outgoing, non-deleted messages without server delivery confirmation are pending. */
internal fun hasPendingOutgoingChatMessage(messages: List<ChatMessage>): Boolean =
    messages.any { it.fromMe && !it.delivered && !it.deleted }
