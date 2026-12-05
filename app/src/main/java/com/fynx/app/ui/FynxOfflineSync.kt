package com.fynx.app.ui

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Durable outbox synchronizer. It is deliberately isolated from the existing
 * chat UI so the transport can be upgraded without replacing the conversation
 * surface. Each item is removed only after the server accepts it.
 */
object FynxOfflineSync {
    private val drainMutex = Mutex()
    private val mutableUploadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val uploadProgress = mutableUploadProgress.asStateFlow()

    private fun conversationStoreKey(context: Context, item: FynxOfflineOutbox.Item): String {
        val recipient = item.recipient.trim().removePrefix("@")
        val candidates = listOf(item.recipient, "@$recipient")
        return candidates.firstOrNull { candidate ->
            FynxChatStore.load(context, candidate).any { it.id == item.id }
        } ?: "@$recipient"
    }

    /**
     * Explicitly re-queues terminally failed messages for one conversation.
     * Automatic reconnect never retries permanent failures; the user must ask
     * to retry, and only the active account's matching recipient is changed.
     */
    suspend fun retryFailedForRecipient(context: Context, recipient: String): Int =
        withContext(Dispatchers.IO) {
            val accountKey = FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() }
                ?: return@withContext 0
            val normalizedRecipient = recipient.trim().removePrefix("@").lowercase()
            if (normalizedRecipient.isBlank()) return@withContext 0

            var retried = 0
            FynxOfflineOutbox.load(context).forEach { item ->
                if (FynxAuthStore.accountStorageKey(context) != accountKey) return@forEach
                val itemRecipient = item.recipient.trim().removePrefix("@").lowercase()
                if (item.deliveryState != "failed" || itemRecipient != normalizedRecipient) return@forEach

                val chatKey = conversationStoreKey(context, item)
                val fallback = ChatMessage(
                    text = item.text,
                    fromMe = true,
                    id = item.id,
                    timestamp = item.createdAt,
                    delivered = false,
                    replyToId = item.replyToId,
                    mediaId = item.mediaId,
                    messageType = item.messageType,
                    messagePayload = item.messagePayload
                )
                if (!FynxChatStore.updateDeliveryStateDurably(context, chatKey, item.id, "pending", fallback)) {
                    return@forEach
                }
                if (!FynxOfflineOutbox.markPending(context, item.id, accountKey)) {
                    FynxChatStore.updateDeliveryStateDurably(context, chatKey, item.id, "failed", fallback)
                    return@forEach
                }
                retried++
            }
            retried
        }

    suspend fun drain(context: Context): Int = drainMutex.withLock {
        withContext(Dispatchers.IO) {
        val accountKey = FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() } ?: return@withContext 0
        val requestToken = FynxBackendClient.accessToken(context)
        var completed = 0
        val items = FynxOfflineOutbox.load(context)
        for (item in items) {
            if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
            if (item.deliveryState == "failed") continue
            val acceptedMessageId = item.sentMessageId?.takeIf { it.isNotBlank() }
            if (acceptedMessageId != null) {
                val linked = if (!item.marketplaceListingId.isNullOrBlank()) {
                    FynxR6GIntegrationClient.attachListingToMessage(context, acceptedMessageId, item.marketplaceListingId, expectedAccountKey = accountKey, requestToken = requestToken)
                } else {
                    Result.success(Unit)
                }
                if (linked.isFailure) break
                if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                FynxOfflineOutbox.remove(context, item.id, accountKey)
                completed++
                continue
            }
            var resolvedMediaId = item.mediaId
            if (resolvedMediaId.isNullOrBlank() && !item.localMediaPath.isNullOrBlank()) {
                if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                val localFile = File(item.localMediaPath)
                if (!localFile.isFile || localFile.length() !in 1..(12L * 1024L * 1024L)) break
                val uploadResult = FynxProductionMessaging.uploadMedia(
                    context,
                    Uri.fromFile(localFile),
                    item.localMediaMimeType,
                    expectedAccountKey = accountKey,
                    requestToken = requestToken,
                    onProgress = { progress ->
                        mutableUploadProgress.value = mutableUploadProgress.value + (item.id to progress.coerceIn(0f, 1f))
                    }
                )
                if (uploadResult.isFailure) {
                    mutableUploadProgress.value = mutableUploadProgress.value - item.id
                    break
                }
                val uploaded = uploadResult.getOrThrow()
                mutableUploadProgress.value = mutableUploadProgress.value - item.id
                if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                resolvedMediaId = uploaded.id
                FynxOfflineOutbox.updateMediaId(context, item.id, uploaded.id, accountKey)
            }
            if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
            val payload = if (!resolvedMediaId.isNullOrBlank()) item.messagePayload + ("mediaId" to resolvedMediaId) else item.messagePayload
            val result = if (item.messageType == "text") {
                FynxProductionMessaging.sendText(
                    context = context,
                    recipientUsername = item.recipient,
                    text = item.text,
                    requestId = item.requestId,
                    replyToId = item.replyToId,
                    mediaId = resolvedMediaId,
                    mediaType = item.mediaType,
                    voiceDurationMs = item.voiceDurationMs,
                    allowOfflineQueue = false,
                    expectedAccountKey = accountKey,
                    requestToken = requestToken,
                    messagePayload = payload
                )
            } else {
                FynxProductionMessaging.sendStructuredMessage(
                    context = context,
                    recipientUsername = item.recipient,
                    messageType = item.messageType,
                    payload = payload,
                    replyToId = item.replyToId,
                    mediaId = resolvedMediaId,
                    mediaType = item.mediaType,
                    allowOfflineQueue = false,
                    requestId = item.requestId,
                    expectedAccountKey = accountKey,
                    requestToken = requestToken
                )
            }
            if (result.isSuccess) {
                val remote = result.getOrThrow()
                if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                val currentUserId = FynxBackendClient.currentUserId(context).getOrNull()
                if (currentUserId.isNullOrBlank() || !FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                val replacedDurably = FynxChatStore.replaceMessageDurably(
                    context,
                    conversationStoreKey(context, item),
                    item.id,
                    FynxProductionMessaging.toChatMessage(remote, currentUserId)
                )
                if (!replacedDurably) break
                FynxOfflineOutbox.markSent(context, item.id, remote.id, accountKey)
                // Keep this item until the attached listing context is also accepted.
                // The stable requestId makes a retry safe if the message already exists.
                if (!item.marketplaceListingId.isNullOrBlank()) {
                    val linked = FynxR6GIntegrationClient.attachListingToMessage(
                        context, remote.id, item.marketplaceListingId, expectedAccountKey = accountKey, requestToken = requestToken
                    )
                    if (linked.isFailure) break
                }
                if (!FynxBackendClient.isRequestSessionCurrent(accountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) break
                FynxOfflineOutbox.remove(context, item.id, accountKey)
                completed++
            } else {
                val failure = result.exceptionOrNull()
                // Expired/unauthorized sessions are recoverable after the user
                // re-authenticates; do not turn them into terminal Failed sends.
                if (failure != null && FynxBackendClient.isUnauthorizedFailure(failure)) break
                if (failure != null && !FynxBackendClient.isOfflineQueueableFailure(failure)) {
                    val chatKey = conversationStoreKey(context, item)
                    val fallback = ChatMessage(
                        text = item.text, fromMe = true, id = item.id, timestamp = item.createdAt,
                        delivered = false, replyToId = item.replyToId, mediaId = resolvedMediaId,
                        messageType = item.messageType, messagePayload = item.messagePayload
                    )
                    if (!FynxChatStore.updateDeliveryStateDurably(context, chatKey, item.id, "failed", fallback)) break
                    if (!FynxOfflineOutbox.markFailed(context, item.id, accountKey)) break
                    continue
                }
                // Typed transient transport failures remain pending for a later network cycle.
                break
            }
        }
        completed
        }
    }
}
