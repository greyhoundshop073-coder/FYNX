package com.fynx.app.ui

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class FynxChatOutboxReconciliation(
    val messages: List<ChatMessage>,
    val remainingAliases: Map<String, String>
)

/**
 * Reconciles late Compose snapshots with messages already acknowledged by the
 * server. The ID alias prevents stale local pending rows from being restored.
 */
internal fun reconcilePendingOutboxMessages(
    snapshot: List<ChatMessage>,
    previous: List<ChatMessage>,
    aliases: Map<String, String>
): FynxChatOutboxReconciliation {
    if (aliases.isEmpty()) {
        val previousById = previous.associateBy { it.id }
        val reconciled = snapshot.map { message ->
            val previousMessage = previousById[message.id]
            if (previousMessage?.messagePayload?.get("deliveryState") == "failed" &&
                message.messagePayload["deliveryState"] !in setOf("failed", "pending")
            ) message.copy(messagePayload = message.messagePayload + ("deliveryState" to "failed"))
            else message
        }
        return FynxChatOutboxReconciliation(reconciled, emptyMap())
    }

    val previousById = previous.associateBy { it.id }
    val snapshotIds = snapshot.mapTo(mutableSetOf()) { it.id }
    val reconciled = snapshot.map { message ->
        val remoteId = aliases[message.id]
        val authoritative = remoteId?.let(previousById::get) ?: message
        val previousMessage = previousById[authoritative.id]
        if (previousMessage?.messagePayload?.get("deliveryState") == "failed" &&
            authoritative.messagePayload["deliveryState"] !in setOf("failed", "pending")
        ) authoritative.copy(messagePayload = authoritative.messagePayload + ("deliveryState" to "failed"))
        else authoritative
    }.toMutableList()

    aliases.forEach { (localId, remoteId) ->
        val authoritative = previousById[remoteId] ?: return@forEach
        if (localId !in snapshotIds && remoteId !in snapshotIds) {
            reconciled += authoritative
        }
    }

    val remainingAliases = aliases.filter { (localId, remoteId) ->
        localId in snapshotIds || remoteId !in snapshotIds
    }
    return FynxChatOutboxReconciliation(
        messages = reconciled.distinctBy { it.id }.sortedBy { it.timestamp },
        remainingAliases = remainingAliases
    )
}

/**
 * Local chat persistence foundation.
 * Data is isolated per signed-in account so multiple FYNX users sharing a device
 * cannot see each other's conversations. Server sync is layered onto the existing
 * UI contract so edit/delete actions remain authoritative on the production backend.
 */
object FynxChatStore {
    /** Emits a chat username whenever its local preview may have changed. */
    val previewUpdates = MutableSharedFlow<String>(extraBufferCapacity = 64)

    private const val PREFS = "fynx_chat_store"
    private const val SYNC_INITIALIZED_SUFFIX = "_sync_initialized"
    private const val OUTBOX_REPLACEMENTS_SUFFIX = "_outbox_replacements"

    @Synchronized
    fun load(context: Context, chatKey: String, fallback: ChatMessage? = null): List<ChatMessage> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key(context, chatKey), null) ?: return fallback?.let { listOf(it) } ?: emptyList()
        return parseMessages(raw, fallback).filter { it.expiresAt == null || it.expiresAt > System.currentTimeMillis() }
    }

    @Synchronized
    fun save(context: Context, chatKey: String, messages: List<ChatMessage>) {
        saveInternal(context, chatKey, messages, durable = false)
    }

    @Synchronized
    fun saveDurably(context: Context, chatKey: String, messages: List<ChatMessage>): Boolean =
        saveInternal(context, chatKey, messages, durable = true)

    @Synchronized
    private fun saveInternal(context: Context, chatKey: String, messages: List<ChatMessage>, durable: Boolean): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storageKey = key(context, chatKey)
        val previous = prefs.getString(storageKey, null)?.let { parseMessages(it, null) }.orEmpty()
        val syncInitialized = prefs.getBoolean(syncKey(context, chatKey), false)

        // A transient/failed remote history response must never erase an already
        // established local conversation. The screen can reconcile authoritative
        // data later, but persistence must keep the last known good history.
        if (syncInitialized && previous.isNotEmpty() && messages.isEmpty() && !chatKey.startsWith("group_")) return true

        val aliases = loadOutboxReplacements(prefs, context, chatKey)
        val reconciliation = reconcilePendingOutboxMessages(messages, previous, aliases)
        val persistedMessages = reconciliation.messages
        if (!saveOutboxReplacements(prefs, context, chatKey, reconciliation.remainingAliases, durable)) return false

        // ConversationPanel keeps local state responsive while production edit/delete
        // operations are sent to the server. The server remains the source of truth.
        if (syncInitialized && previous.isNotEmpty()) {
            val previousById = previous.associateBy { it.id }
            val currentById = persistedMessages.associateBy { it.id }
            val edited = persistedMessages.filter { current ->
                val old = previousById[current.id]
                current.id.toLongOrNull() != null && current.fromMe && current.edited &&
                    old != null && old.text != current.text && current.text.isNotBlank()
            }
            val deleted = previous.filter { old ->
                old.id.toLongOrNull() != null && old.fromMe && currentById[old.id] == null
            }
            if (edited.isNotEmpty() || deleted.isNotEmpty()) {
                CoroutineScope(Dispatchers.IO).launch {
                    edited.forEach { message ->
                        retryServerOperation { FynxProductionMessaging.editMessage(context, message.id, message.text) }
                    }
                    deleted.forEach { message ->
                        retryServerOperation { FynxProductionMessaging.deleteMessage(context, message.id) }
                    }
                }
            }
        }

        val array = JSONArray()
        persistedMessages.forEach { message ->
            array.put(
                JSONObject().apply {
                    put("text", message.text)
                    put("fromMe", message.fromMe)
                    put("id", message.id)
                    put("timestamp", message.timestamp)
                    put("delivered", message.delivered)
                    put("read", message.read)
                    put("replyToId", message.replyToId ?: "")
                    put("reaction", message.reaction ?: "")
                    put("edited", message.edited)
                    put("attachmentUri", message.attachmentUri ?: "")
                    put("attachmentType", message.attachmentType ?: "")
                    put("voiceUri", message.voiceUri ?: "")
                    put("voiceDurationMs", message.voiceDurationMs)
                    put("mediaId", message.mediaId ?: "")
                    put("messageType", message.messageType)
                    put("messagePayload", JSONObject(message.messagePayload))
                    put("senderName", message.senderName ?: "")
                    put("senderUsername", message.senderUsername ?: "")
                    put("senderAvatarUri", message.senderAvatarUri ?: "")
                    put("pinned", message.pinned)
                    put("deleted", message.deleted)
                    put("readBy", JSONArray(message.readBy))
                    put("expiresAt", message.expiresAt ?: JSONObject.NULL)
                }
            )
        }
        val editor = prefs.edit()
            .putString(storageKey, array.toString())
            .putBoolean(syncKey(context, chatKey), true)
        return if (durable) editor.commit() else {
            editor.apply()
            true
        }
    }

    /** Replace or insert a pending/outbox message with the authoritative server message. */
    @Synchronized
    fun replaceMessage(context: Context, chatKey: String, localId: String, replacement: ChatMessage) {
        replaceMessageInternal(context, chatKey, localId, replacement, durable = false)
    }

    @Synchronized
    fun replaceMessageDurably(context: Context, chatKey: String, localId: String, replacement: ChatMessage): Boolean =
        replaceMessageInternal(context, chatKey, localId, replacement, durable = true)

    @Synchronized
    private fun replaceMessageInternal(
        context: Context,
        chatKey: String,
        localId: String,
        replacement: ChatMessage,
        durable: Boolean
    ): Boolean {
        val current = load(context, chatKey)
        val reconciled = if (current.any { it.id == localId }) {
            current.map { if (it.id == localId) replacement else it }
        } else {
            current.filterNot { it.id == replacement.id } + replacement
        }
        val saved = if (durable) saveDurably(context, chatKey, reconciled) else {
            save(context, chatKey, reconciled)
            true
        }
        if (!saved) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val aliases = loadOutboxReplacements(prefs, context, chatKey) + (localId to replacement.id)
        return saveOutboxReplacements(prefs, context, chatKey, aliases, durable)
    }

    /**
     * Persist a delivery-state change without losing the pending message if its
     * UI snapshot has not yet reached the local conversation store.
     */
    @Synchronized
    fun updateDeliveryStateDurably(
        context: Context,
        chatKey: String,
        messageId: String,
        state: String,
        fallbackMessage: ChatMessage? = null
    ): Boolean {
        if (messageId.isBlank() || state !in setOf("pending", "sending", "failed")) return false
        val current = load(context, chatKey)
        val found = current.any { it.id == messageId }
        if (!found && fallbackMessage == null) return false
        val updated = current.map { message ->
            if (message.id == messageId) message.copy(messagePayload = message.messagePayload + ("deliveryState" to state))
            else message
        }.let { messages ->
            if (found) messages
            else messages + requireNotNull(fallbackMessage).copy(
                messagePayload = fallbackMessage.messagePayload + ("deliveryState" to state)
            )
        }
        return saveDurably(context, chatKey, updated)
    }

    private suspend fun retryServerOperation(operation: suspend () -> Result<*>) {
        repeat(3) { attempt ->
            val success = runCatching { operation().getOrThrow() }.isSuccess
            if (success) return
            if (attempt < 2) delay(750L * (attempt + 1))
        }
    }

    fun loadPreviews(context: Context): List<ChatPreview> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(previewKey(context), null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(ChatPreview(
                        name = item.optString("name"),
                        username = item.optString("username"),
                        lastMessage = item.optString("lastMessage"),
                        time = item.optString("time"),
                        unreadCount = item.optInt("unreadCount"),
                        online = item.optBoolean("online"),
                        avatarUri = item.optString("avatarUri").takeIf { it.isNotEmpty() }
                    ))
                }
            }
        }.getOrElse { emptyList() }
    }

    /**
     * Persist a complete preview snapshot without publishing previewUpdates.
     * Remote list hydration calls this from the preview-update collector; emitting
     * another event here would recursively trigger another network refresh.
     */
    @Synchronized
    fun savePreviews(context: Context, previews: List<ChatPreview>, expectedAccountUsername: String? = accountKey(context)) {
        val expectedAccount = expectedAccountUsername?.trim()?.lowercase()?.ifBlank { "preview" } ?: "preview"
        if (accountKey(context) != expectedAccount) return
        val array = JSONArray()
        previews.forEach { item ->
            array.put(JSONObject().apply {
                put("name", item.name)
                put("username", item.username)
                put("lastMessage", item.lastMessage)
                put("time", item.time)
                put("unreadCount", item.unreadCount)
                put("online", item.online)
                put("avatarUri", item.avatarUri ?: "")
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("chat_previews_${safeKey(expectedAccount)}", array.toString())
            .apply()
    }

    fun savePreview(context: Context, preview: ChatPreview) {
        val unreadCount = load(context, preview.username)
            .count { !it.fromMe && !it.read }
        val normalizedPreview = preview.copy(unreadCount = unreadCount)
        val previews = loadPreviews(context).filterNot { it.username.equals(normalizedPreview.username, ignoreCase = true) }
        val updated = listOf(normalizedPreview) + previews
        val array = JSONArray()
        updated.forEach { item ->
            array.put(JSONObject().apply {
                put("name", item.name)
                put("username", item.username)
                put("lastMessage", item.lastMessage)
                put("time", item.time)
                put("unreadCount", item.unreadCount)
                put("online", item.online)
                put("avatarUri", item.avatarUri ?: "")
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(previewKey(context), array.toString()).apply()
        previewUpdates.tryEmit(normalizedPreview.username)
    }

    fun clear(context: Context, chatKey: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val normalizedChatKey = chatKey.trim().removePrefix("@").lowercase()
        val updatedPreviews = loadPreviews(context).filterNot {
            it.username.trim().removePrefix("@").equals(normalizedChatKey, ignoreCase = true)
        }
        val array = JSONArray()
        updatedPreviews.forEach { item ->
            array.put(JSONObject().apply {
                put("name", item.name)
                put("username", item.username)
                put("lastMessage", item.lastMessage)
                put("time", item.time)
                put("unreadCount", item.unreadCount)
                put("online", item.online)
                put("avatarUri", item.avatarUri ?: "")
            })
        }
        prefs.edit()
            .remove(key(context, chatKey))
            .remove(syncKey(context, chatKey))
            .remove(outboxReplacementKey(context, chatKey))
            .putString(previewKey(context), array.toString())
            .apply()
    }

    private fun parseMessages(raw: String, fallback: ChatMessage?): List<ChatMessage> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val storedId = item.optString("id").trim()
                add(
                    ChatMessage(
                        text = item.optString("text"),
                        fromMe = item.optBoolean("fromMe"),
                        id = storedId.ifBlank { "local-${index}-${item.optLong("timestamp")}" },
                        timestamp = item.optLong("timestamp"),
                        delivered = item.optBoolean("delivered"),
                        read = item.optBoolean("read"),
                        replyToId = item.optString("replyToId").takeIf { it.isNotEmpty() },
                        reaction = item.optString("reaction").takeIf { it.isNotEmpty() },
                        edited = item.optBoolean("edited"),
                        attachmentUri = item.optString("attachmentUri").takeIf { it.isNotEmpty() },
                        attachmentType = item.optString("attachmentType").takeIf { it.isNotEmpty() },
                        voiceUri = item.optString("voiceUri").takeIf { it.isNotEmpty() },
                        voiceDurationMs = item.optLong("voiceDurationMs"),
                        mediaId = item.optString("mediaId").takeIf { it.isNotEmpty() },
                        messageType = item.optString("messageType").ifBlank { "text" },
                        messagePayload = item.optJSONObject("messagePayload")?.let { payload ->
                            payload.keys().asSequence().associateWith { key -> payload.optString(key) }
                        }.orEmpty(),
                        senderName = item.optString("senderName").takeIf { it.isNotBlank() },
                        senderUsername = item.optString("senderUsername").takeIf { it.isNotBlank() },
                        senderAvatarUri = item.optString("senderAvatarUri").takeIf { it.isNotBlank() },
                        pinned = item.optBoolean("pinned"),
                        deleted = item.optBoolean("deleted"),
                        readBy = item.optJSONArray("readBy")?.let { values -> buildList { for (i in 0 until values.length()) values.optString(i).takeIf { it.isNotBlank() }?.let(::add) } } ?: emptyList(),
                        expiresAt = item.optLong("expiresAt").takeIf { item.has("expiresAt") && !item.isNull("expiresAt") && it > 0L }
                    )
                )
            }
        }.distinctBy { it.id }
    }.getOrElse { fallback?.let { listOf(it) } ?: emptyList() }

    private fun accountKey(context: Context): String =
        FynxAuthStore.storedUsername(context)?.trim()?.lowercase()?.ifBlank { "preview" } ?: "preview"

    private fun previewKey(context: Context): String = "chat_previews_${safeKey(accountKey(context))}"

    private fun key(context: Context, chatKey: String): String =
        "chat_${safeKey(accountKey(context))}_${safeKey(chatKey)}"

    private fun syncKey(context: Context, chatKey: String): String =
        key(context, chatKey) + SYNC_INITIALIZED_SUFFIX

    private fun outboxReplacementKey(context: Context, chatKey: String): String =
        key(context, chatKey) + OUTBOX_REPLACEMENTS_SUFFIX

    private fun loadOutboxReplacements(
        prefs: android.content.SharedPreferences,
        context: Context,
        chatKey: String
    ): Map<String, String> {
        val raw = prefs.getString(outboxReplacementKey(context, chatKey), null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val keys = json.keys()
            buildMap {
                while (keys.hasNext()) {
                    val localId = keys.next()
                    val remoteId = json.optString(localId).trim()
                    if (localId.isNotBlank() && remoteId.isNotBlank() && remoteId != "null") {
                        put(localId, remoteId)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveOutboxReplacements(
        prefs: android.content.SharedPreferences,
        context: Context,
        chatKey: String,
        aliases: Map<String, String>,
        durable: Boolean = false
    ): Boolean {
        val editor = prefs.edit()
        if (aliases.isEmpty()) editor.remove(outboxReplacementKey(context, chatKey))
        else editor.putString(outboxReplacementKey(context, chatKey), JSONObject(aliases).toString())
        return if (durable) editor.commit() else {
            editor.apply()
            true
        }
    }

    private fun safeKey(value: String): String = value.replace(Regex("[^A-Za-z0-9_@.-]"), "_")
}