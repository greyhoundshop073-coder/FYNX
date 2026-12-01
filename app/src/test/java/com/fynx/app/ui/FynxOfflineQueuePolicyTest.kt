package com.fynx.app.ui

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FynxOfflineQueuePolicyTest {
    @Test
    fun onlyTypedNetworkFailuresAreEligibleForOfflineRetry() {
        assertTrue(FynxProductionMessaging.canQueueOffline(UnknownHostException("Unable to resolve host")))
        assertTrue(FynxProductionMessaging.canQueueOffline(ConnectException("Connection refused")))
        assertTrue(FynxProductionMessaging.canQueueOffline(SocketTimeoutException("Read timed out")))
        assertFalse(FynxProductionMessaging.canQueueOffline(IllegalArgumentException("A recipient is required.")))
        assertFalse(FynxProductionMessaging.canQueueOffline(IllegalStateException("HTTP 401 unauthorized")))
        assertFalse(FynxProductionMessaging.canQueueOffline(IllegalStateException("HTTP 403 forbidden")))
        assertFalse(FynxProductionMessaging.canQueueOffline(IOException("connection text inside a validation response")))
    }

    @Test
    fun nestedDnsFailuresRemainRetryableButUnclassifiedIoAndValidationFailuresDoNot() {
        assertTrue(FynxProductionMessaging.canQueueOffline(
            IOException("request failed", UnknownHostException("Unable to resolve host"))
        ))
        assertFalse(FynxProductionMessaging.canQueueOffline(IOException("connection text inside a validation response")))
    }

    @Test
    fun networkUnavailableClassifierRecognizesTypedSocketAndDnsFailures() {
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(UnknownHostException("DNS")))
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(ConnectException("connection refused")))
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(NoRouteToHostException("no route")))
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(SocketException("socket closed")))
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(SocketTimeoutException("timed out")))
        assertTrue(FynxBackendClient.isNetworkUnavailableFailure(InterruptedIOException("interrupted")))
        assertFalse(FynxBackendClient.isNetworkUnavailableFailure(IllegalArgumentException("HTTP 422 validation")))
    }

    @Test
    fun failedDeliveryStateSurvivesAStalePendingComposeSnapshot() {
        val local = ChatMessage(text = "retry me", fromMe = true, id = "offline-failed-123",
            messagePayload = mapOf("deliveryState" to "failed"))
        val stale = local.copy(messagePayload = emptyMap())
        val reconciled = reconcilePendingOutboxMessages(listOf(stale), listOf(local), emptyMap())
        assertEquals("failed", reconciled.messages.single().messagePayload["deliveryState"])
        val explicitRetry = local.copy(messagePayload = mapOf("deliveryState" to "pending"))
        val reset = reconcilePendingOutboxMessages(listOf(explicitRetry), listOf(local), emptyMap())
        assertEquals("pending", reset.messages.single().messagePayload["deliveryState"])
    }

    @Test
    fun onlyBackendRetryStatusCodesAreEligibleForOutbox() {
        listOf(408, 425, 429, 500, 502, 503, 504).forEach {
            assertTrue("HTTP $it should be retryable", FynxBackendClient.isOfflineQueueableHttpStatus(it))
        }
        listOf(400, 401, 403, 404, 422, 501).forEach {
            assertFalse("HTTP $it must not enter the offline outbox", FynxBackendClient.isOfflineQueueableHttpStatus(it))
        }
    }
    private fun remoteMessage(id: String, senderId: String) =
        FynxProductionMessaging.RemoteMessage(
            id = id,
            senderId = senderId,
            recipientId = "peer",
            text = "hello",
            timestamp = 1_700_000_000_000L,
            delivered = false,
            read = false,
            edited = false,
            deleted = false,
            replyToId = null
        )

    @Test
    fun offlinePendingMessageRemainsOutgoingWhenSenderIdLookupWasUnavailable() {
        val converted = FynxProductionMessaging.toChatMessage(
            remoteMessage(id = "offline-pending-123", senderId = ""),
            currentUserId = "current-user-id"
        )
        assertTrue(converted.fromMe)
        assertFalse(converted.delivered)
        assertFalse(converted.read)
    }

    @Test
    fun acceptedAndIncomingMessagesKeepServerAuthoritativeDirection() {
        val accepted = FynxProductionMessaging.toChatMessage(
            remoteMessage(id = "server-123", senderId = "current-user-id"),
            currentUserId = "current-user-id"
        )
        val incoming = FynxProductionMessaging.toChatMessage(
            remoteMessage(id = "server-456", senderId = "other-user-id"),
            currentUserId = "current-user-id"
        )
        assertTrue(accepted.fromMe)
        assertFalse(incoming.fromMe)
    }

}
