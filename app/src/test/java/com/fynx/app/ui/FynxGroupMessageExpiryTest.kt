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
}
