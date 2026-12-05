package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxGroupMessageExpiryTest {
    @Test
    fun expiredCachedMessagesAreRemovedEvenWhenPreviouslyAuthorized() {
        val now = System.currentTimeMillis()
        val expired = ChatMessage(text = "expired", fromMe = false, id = "expired-1", timestamp = now - 120_000, delivered = true, expiresAt = now - 1)
        val active = ChatMessage(text = "active", fromMe = false, id = "active-1", timestamp = now - 60_000, delivered = true, expiresAt = now + 60_000)
        val permanent = ChatMessage(text = "permanent", fromMe = false, id = "permanent-1", timestamp = now, delivered = true)
        val result = mergeGroupMessageRefresh(
            existing = listOf(expired, active, permanent),
            latestRemote = emptyList(),
            authorizedMessageIds = setOf("expired-1", "active-1", "permanent-1")
        )
        assertEquals(listOf("active-1", "permanent-1"), result.map { it.id })
    }

    @Test
    fun expiredRemoteMessagesAreNotAddedToHistory() {
        val now = System.currentTimeMillis()
        val expired = ChatMessage(text = "expired", fromMe = false, id = "expired-remote", timestamp = now - 10_000, delivered = true, expiresAt = now - 1)
        val active = ChatMessage(text = "active", fromMe = false, id = "active-remote", timestamp = now, delivered = true, expiresAt = now + 60_000)
        val result = mergeGroupMessageRefresh(emptyList(), listOf(expired, active), emptySet())
        assertEquals(listOf("active-remote"), result.map { it.id })
    }
    @Test
    fun realtimeMessagesPreserveServerExpiryMetadata() {
        val expiresAt = System.currentTimeMillis() + 60_000L
        val realtime = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"realtime-expiring","text":"expires soon","senderUsername":"peer","timestamp":1000,"expiresAt":$expiresAt}"""
        )
        assertEquals(expiresAt, realtime?.expiresAt)
        val chatMessage = realtime?.let {
            FynxGroupRemoteClient.toChatMessage(it, "owner", "https://example.test")
        }
        assertEquals(expiresAt, chatMessage?.expiresAt)
    }

    @Test
    fun realtimeMessagesWithoutExpiryRemainPermanent() {
        val realtime = FynxGroupRemoteClient.fromRealtimeMessage(
            """{"id":"realtime-permanent","text":"keep this","senderUsername":"peer","timestamp":1000}"""
        )
        assertEquals(null, realtime?.expiresAt)
    }

    @Test
    fun refreshRetainsLatestUnsentMessagesAndDropsUnauthorizedCachedHistory() {
        val now = System.currentTimeMillis()
        val pending = ChatMessage(
            text = "Queued while refresh was in flight",
            fromMe = true,
            id = "local-pending-0001",
            timestamp = now,
            delivered = false
        )
        val staleDelivered = ChatMessage(
            text = "No longer authorized",
            fromMe = false,
            id = "old-delivered-0002",
            timestamp = now - 1_000,
            delivered = true
        )
        val remote = ChatMessage(
            text = "Current server message",
            fromMe = false,
            id = "remote-current-0003",
            timestamp = now + 1_000,
            delivered = true
        )

        val refreshed = mergeGroupMessageRefresh(
            existing = listOf(pending, staleDelivered),
            latestRemote = listOf(remote),
            authorizedMessageIds = setOf(remote.id)
        )

        assertEquals(listOf(pending.id, remote.id), refreshed.map { it.id })
    }

}
