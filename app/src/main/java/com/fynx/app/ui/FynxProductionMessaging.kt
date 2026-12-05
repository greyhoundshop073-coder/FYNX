package com.fynx.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateUtils
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Production messaging boundary. The server is the source of truth for chat state. */
object FynxProductionMessaging {
    private const val MAX_MEDIA_BYTES = 12 * 1024 * 1024
    private const val MAX_IMAGE_DIMENSION = 1600
    private const val IMAGE_RECOMPRESS_THRESHOLD = 2 * 1024 * 1024
    private const val IMAGE_QUALITY = 85
    private const val MAX_MESSAGE_LENGTH = 4000
    private const val MAX_VOICE_DURATION_MS = 120_000L
    private val VALID_MEDIA_TYPES = setOf("image", "video", "video_note", "audio", "document")

    data class RemoteMedia(val id: String, val mimeType: String, val byteSize: Int)
    data class RemoteMessagePage(val messages: List<RemoteMessage>, val hasMore: Boolean, val nextBeforeId: String?)
    data class RemoteMessage(
        val id: String, val senderId: String, val senderUsername: String? = null, val senderDisplayName: String? = null,
        val recipientId: String, val recipientUsername: String? = null, val recipientDisplayName: String? = null,
        val text: String, val timestamp: Long, val delivered: Boolean, val read: Boolean, val edited: Boolean, val deleted: Boolean,
        val replyToId: String?, val reaction: String? = null, val messageType: String = "text", val messagePayload: Map<String, String> = emptyMap(), val mediaId: String? = null, val mediaType: String? = null, val mediaUrl: String? = null, val voiceDurationMs: Long = 0L, val pinned: Boolean = false
    )

    suspend fun recentConversations(
        context: Context,
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context)
    ): Result<List<ChatPreview>> {
        if (expectedAccountKey.isNullOrBlank() ||
            !isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)
        ) {
            return Result.failure(IllegalStateException("Your account changed before recent conversations could load."))
        }
        return FynxBackendClient.get(context, "/api/messages/recent").mapCatching { raw ->
            check(isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)) {
                "Your account changed while recent conversations were loading."
            }
            val array = JSONObject(raw).optJSONArray("conversations") ?: JSONArray()
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val username = item.optString("username").trim().removePrefix("@")
                    if (username.isBlank()) continue
                    val displayName = item.optString("displayName").trim().ifBlank { username }
                    val timestamp = item.optLong("lastMessageTimestamp", System.currentTimeMillis())
                    val now = System.currentTimeMillis()
                    val time = if (timestamp > 0L && now - timestamp < DateUtils.MINUTE_IN_MILLIS) "Now" else
                        DateUtils.getRelativeTimeSpanString(
                            timestamp,
                            now,
                            DateUtils.MINUTE_IN_MILLIS
                        ).toString()
                    val mediaId = item.optString("profilePhotoMediaId").takeIf { it.isNotBlank() && it != "null" }
                    add(
                        ChatPreview(
                            name = displayName,
                            username = "@$username",
                            lastMessage = item.optString("lastMessage").ifBlank { "Message" },
                            time = time,
                            unreadCount = item.optInt("unreadCount").coerceAtLeast(0),
                            avatarUri = mediaId?.let { "/api/media/$it" }
                        )
                    )
                }
            }.distinctBy { it.username.lowercase() }
        }
    }

    private fun isMessageRequestSessionCurrent(context: Context, expectedAccountKey: String?, requestToken: String?): Boolean =
        FynxBackendClient.isRequestSessionCurrent(
            expectedAccountKey, FynxAuthStore.accountStorageKey(context),
            requestToken, FynxBackendClient.accessToken(context)
        )

    suspend fun historyPage(
        context: Context, username: String, beforeId: String? = null, limit: Int = 50,
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context)
    ): Result<RemoteMessagePage> {
        if (expectedAccountKey.isNullOrBlank() || !isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)) {
            return Result.failure(IllegalStateException("Your account changed before message history could load."))
        }
        val query = "?limit=${limit.coerceIn(1, 100)}" +
            (beforeId?.takeIf { it.isNotBlank() }?.let { "&beforeId=${Uri.encode(it)}" } ?: "")
        return FynxBackendClient.get(context, "/api/messages/${encodePathSegment(username)}$query").mapCatching { raw ->
            check(isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)) {
                "Your account changed while message history was loading."
            }
            val root = JSONObject(raw)
            val array = root.optJSONArray("messages") ?: JSONArray()
            val pageMessages = buildList {
                for (index in 0 until array.length()) {
                    runCatching { fromJson(array.getJSONObject(index)) }.getOrNull()?.let(::add)
                }
            }.distinctBy { it.id }
            RemoteMessagePage(pageMessages, root.optBoolean("hasMore", false),
                root.optString("nextBeforeId").takeIf { it.isNotBlank() && it != "null" })
        }
    }

    suspend fun searchHistoryPage(
        context: Context, username: String, query: String, beforeId: String? = null, limit: Int = 40,
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context)
    ): Result<RemoteMessagePage> {
        val cleanQuery = query.trim().take(100)
        if (cleanQuery.length < 2) return Result.failure(IllegalArgumentException("Enter at least two characters to search message history."))
        if (expectedAccountKey.isNullOrBlank() || !isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)) {
            return Result.failure(IllegalStateException("Your account changed before message search could start."))
        }
        val pageQuery = "?limit=${limit.coerceIn(1, 100)}&q=${Uri.encode(cleanQuery)}" +
            (beforeId?.takeIf { it.isNotBlank() }?.let { "&beforeId=${Uri.encode(it)}" } ?: "")
        return FynxBackendClient.get(context, "/api/messages/${encodePathSegment(username)}$pageQuery").mapCatching { raw ->
            check(isMessageRequestSessionCurrent(context, expectedAccountKey, requestToken)) {
                "Your account changed while message search was running."
            }
            val root = JSONObject(raw)
            val array = root.optJSONArray("messages") ?: JSONArray()
            val found = buildList {
                for (index in 0 until array.length()) {
                    runCatching { fromJson(array.getJSONObject(index)) }.getOrNull()?.let(::add)
                }
            }.distinctBy { it.id }
            RemoteMessagePage(found, root.optBoolean("hasMore", false),
                root.optString("nextBeforeId").takeIf { it.isNotBlank() && it != "null" })
        }
    }

    suspend fun history(context: Context, username: String): Result<List<RemoteMessage>> {
        val currentUserId = FynxBackendClient.currentUserId(context).getOrNull().orEmpty()
        return FynxBackendClient.get(context, "/api/messages/${encodePathSegment(username)}").mapCatching { raw ->
            val messages = JSONObject(raw).optJSONArray("messages") ?: JSONArray()
            val remote = buildList {
                for (index in 0 until messages.length()) {
                    runCatching { fromJson(messages.getJSONObject(index)) }.getOrNull()?.let { message ->
                        val safeId = message.id.trim().ifBlank { "remote-$index-${message.timestamp}" }
                        add(if (message.id == safeId) message else message.copy(id = safeId))
                    }
                }
            }.distinctBy { it.id }
            mergeLocalHistory(context, username, remote, currentUserId)
        }
    }

    private fun mergeLocalHistory(context: Context, username: String, remote: List<RemoteMessage>, currentUserId: String): List<RemoteMessage> {
        val local = FynxChatStore.load(context, username)
        if (local.isEmpty() || currentUserId.isBlank()) return remote
        val normalizedUsername = username.trim().removePrefix("@").lowercase()
        val remoteIds = remote.asSequence().map { it.id }.toSet()
        val peerId = "local-peer:$normalizedUsername"
        val preserved = local.mapNotNull { message ->
            if (message.id in remoteIds) return@mapNotNull null
            val safeMediaType = message.attachmentType?.trim()?.lowercase()?.takeIf { it in VALID_MEDIA_TYPES }
            val safeMediaUrl = (message.attachmentUri ?: message.voiceUri)?.trim()?.takeIf { it.isNotBlank() && safeMediaType != null }
            RemoteMessage(
                id = message.id,
                senderId = if (message.fromMe) currentUserId else peerId,
                senderUsername = if (message.fromMe) null else normalizedUsername,
                recipientId = if (message.fromMe) peerId else currentUserId,
                recipientUsername = if (message.fromMe) normalizedUsername else null,
                text = message.text,
                timestamp = message.timestamp,
                delivered = message.delivered,
                read = message.read,
                edited = message.edited,
                deleted = false,
                replyToId = message.replyToId,
                reaction = message.reaction,
                messageType = message.messageType,
                messagePayload = message.messagePayload,
                mediaId = message.mediaId?.trim()?.takeIf { it.isNotBlank() && safeMediaType != null && safeMediaUrl != null },
                mediaType = safeMediaType?.takeIf { safeMediaUrl != null },
                mediaUrl = safeMediaUrl,
                voiceDurationMs = message.voiceDurationMs,
                pinned = message.pinned
            )
        }
        return (remote + preserved).distinctBy { it.id }.sortedBy { it.timestamp }
    }

    suspend fun uploadMedia(
        context: Context,
        uri: Uri,
        mimeTypeOverride: String? = null,
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context),
        onProgress: (Float) -> Unit = {}
    ): Result<RemoteMedia> = withContext(Dispatchers.IO) {
        try {
            val detectedMimeType = mimeTypeOverride?.trim()?.lowercase()
                ?: context.contentResolver.getType(uri)?.trim()?.lowercase()
                ?: when (uri.scheme?.lowercase()) {
                    "file" -> when (uri.path?.substringAfterLast('.', "")?.lowercase()) {
                        "m4a", "mp4", "aac" -> "audio/mp4"; "mp3" -> "audio/mpeg"; "wav" -> "audio/wav"; else -> "application/octet-stream"
                    }
                    else -> "application/octet-stream"
                }
            require(detectedMimeType.startsWith("image/") || detectedMimeType.startsWith("video/") || detectedMimeType.startsWith("audio/") || detectedMimeType == "application/pdf" || detectedMimeType == "text/plain" || detectedMimeType == "application/zip" || detectedMimeType == "application/msword" || detectedMimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" || detectedMimeType == "application/vnd.ms-excel" || detectedMimeType == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" || detectedMimeType == "application/vnd.ms-powerpoint" || detectedMimeType == "application/vnd.openxmlformats-officedocument.presentationml.presentation") { "Unsupported document or media type." }
            val prepared: Pair<ByteArray, String> = if (detectedMimeType == "image/gif") readMediaBytes(context, uri) to detectedMimeType else if (detectedMimeType.startsWith("image/")) prepareImageUpload(context, uri, detectedMimeType) else readMediaBytes(context, uri) to detectedMimeType
            val bytes = prepared.first
            val effectiveMimeType = prepared.second
            require(bytes.isNotEmpty()) { "The selected media is empty." }
            require(bytes.size <= MAX_MEDIA_BYTES) { "Media is too large. Maximum size is 12 MB." }
            val intentBody = JSONObject()
                .put("mimeType", effectiveMimeType)
                .put("byteSize", bytes.size)
                .toString()
            check(FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                "Your account changed while preparing this attachment. Please choose it again."
            }
            val intentRaw = FynxBackendClient.postJsonForSession(
                context,
                "/api/media/upload-intent",
                intentBody,
                requestToken
            ).getOrThrow()
            check(FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                "Your account changed while the upload was being prepared."
            }
            val intent = JSONObject(intentRaw)
            val raw = if (intent.optBoolean("useLegacyUpload")) {
                // Keep the legacy server-upload path only for PostgreSQL; Neon/R2 use signed direct uploads.
                // that do not expose the direct-to-R2 upload contract.
                val legacyBody = JSONObject().apply {
                    put("mimeType", effectiveMimeType)
                    put("dataBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
                FynxBackendClient.postJsonForSession(
                    context,
                    "/api/media",
                    legacyBody.toString(),
                    requestToken
                ).getOrThrow()
            } else {
                val uploadUrl = intent.getString("uploadUrl")
                val intentId = intent.getString("intentId")
                FynxBackendClient.putSignedMedia(context, uploadUrl, effectiveMimeType, bytes) { progress ->
                    onProgress(progress)
                }.getOrThrow()
                check(FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                    "Your account changed while the attachment was uploading."
                }
                FynxBackendClient.postJsonIdempotentForSession(
                    context,
                    "/api/media/upload-complete",
                    JSONObject().put("intentId", intentId).toString(),
                    requestToken
                ).getOrThrow()
            }
            check(FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                "Your account changed while the attachment upload was completing. Reopen the original account to continue."
            }
            val item = JSONObject(raw).getJSONObject("media")
            Result.success(RemoteMedia(item.getString("id"), item.getString("mimeType"), item.optInt("byteSize", bytes.size)))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Throwable) { Result.failure(error) }
    }

    private fun readMediaBytes(context: Context, uri: Uri): ByteArray {
        val input = openMediaInput(context, uri)
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                require(total <= MAX_MEDIA_BYTES) { "Media is too large. Maximum size is 12 MB." }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun prepareImageUpload(context: Context, uri: Uri, mimeType: String): Pair<ByteArray, String> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openMediaInput(context, uri).use { input -> BitmapFactory.decodeStream(input, null, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        require(width > 0 && height > 0) { "Unable to read the selected image." }
        val knownLength = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
        val needsResize = width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
        if (!needsResize && knownLength in 1..IMAGE_RECOMPRESS_THRESHOLD.toLong()) return readMediaBytes(context, uri) to mimeType
        var sample = 1
        while (width / sample > MAX_IMAGE_DIMENSION * 2 || height / sample > MAX_IMAGE_DIMENSION * 2) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }
        val bitmap = openMediaInput(context, uri).use { input -> BitmapFactory.decodeStream(input, null, options) } ?: throw IllegalArgumentException("Unable to decode the selected image.")
        return try {
            val scale = maxOf(bitmap.width, bitmap.height).toFloat() / MAX_IMAGE_DIMENSION
            val outputBitmap = if (scale > 1f) {
                val targetWidth = (bitmap.width / scale).toInt().coerceAtLeast(1)
                val targetHeight = (bitmap.height / scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also { if (it !== bitmap) bitmap.recycle() }
            } else bitmap
            try {
                val output = ByteArrayOutputStream()
                require(outputBitmap.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, output)) { "Unable to optimize the selected image." }
                output.toByteArray() to "image/jpeg"
            } finally { if (!outputBitmap.isRecycled) outputBitmap.recycle() }
        } catch (error: Throwable) { if (!bitmap.isRecycled) bitmap.recycle(); throw error }
    }

    private fun openMediaInput(context: Context, uri: Uri): java.io.InputStream = if (uri.scheme.equals("file", true)) uri.path?.let { File(it).inputStream() } ?: throw IllegalArgumentException("Unable to open the selected media.") else context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Unable to open the selected media.")

    suspend fun cacheRemoteMedia(context: Context, mediaId: String, mediaUrl: String): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val safeId = mediaId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            require(safeId.isNotBlank()) { "Invalid media id." }
            val accountKey = FynxAuthStore.accountStorageKey(context) ?: throw IllegalStateException("FYNX account unavailable")
            require(FynxBackendClient.hasAccessToken(context)) { "FYNX session unavailable" }
            val safeAccount = accountKey.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").take(80).ifBlank { throw IllegalStateException("FYNX account unavailable") }
            val directory = File(context.cacheDir, "fynx_media_$safeAccount")
            if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("Unable to create media cache")
            val existing = directory.listFiles()?.firstOrNull { it.name.startsWith("${safeId}.") && it.length() > 0L }
            if (existing != null) return@withContext Result.success(Uri.fromFile(existing))
            val absoluteUrl = if (mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://")) mediaUrl else FynxBackendClient.baseUrl(context).trimEnd('/') + "/" + mediaUrl.trimStart('/')
            val target = File(directory, "$safeId.bin")
            val result = FynxBackendClient.downloadToFile(context, absoluteUrl, target, MAX_MEDIA_BYTES.toLong())
            result.map { Uri.fromFile(target) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Throwable) { Result.failure(error) }
    }

    suspend fun sendText(
        context: Context,
        recipientUsername: String,
        text: String,
        replyToId: String? = null,
        mediaId: String? = null,
        mediaType: String? = null,
        voiceDurationMs: Long = 0L,
        allowOfflineQueue: Boolean = true,
        requestId: String = UUID.randomUUID().toString(),
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context),
        marketplaceListingId: String? = null,
        messagePayload: Map<String, String> = emptyMap()
    ): Result<RemoteMessage> {
        val normalizedRecipient = recipientUsername.trim().removePrefix("@").lowercase()
        val currentUsername = (FynxAuthStore.load(context).username ?: "").trim().removePrefix("@").lowercase()
        if (normalizedRecipient.isBlank()) return Result.failure(IllegalArgumentException("A recipient is required."))
        if (currentUsername.isNotBlank() && normalizedRecipient == currentUsername) return Result.failure(IllegalArgumentException("You cannot send a message to your own account."))
        val cleanText = text.trim()
        if (cleanText.length > MAX_MESSAGE_LENGTH) return Result.failure(IllegalArgumentException("Message is too long. Maximum is 4000 characters."))
        if (cleanText.isBlank() && mediaId == null) return Result.failure(IllegalArgumentException("Message content is required."))
        if (mediaType != null && mediaType !in VALID_MEDIA_TYPES) return Result.failure(IllegalArgumentException("Unsupported message media type."))
        if (mediaId == null && mediaType != null) return Result.failure(IllegalArgumentException("Message media is incomplete."))
        if (voiceDurationMs !in 0L..MAX_VOICE_DURATION_MS) return Result.failure(IllegalArgumentException("Voice message duration is invalid."))
        val body = JSONObject().apply {
            put("clientMessageId", requestId)
            put("recipientUsername", normalizedRecipient)
            put("text", cleanText)
            put("replyToId", replyToId?.toLongOrNull() ?: JSONObject.NULL)
            put("mediaId", mediaId?.toLongOrNull() ?: JSONObject.NULL)
            put("mediaType", mediaType ?: JSONObject.NULL)
            put("voiceDurationMs", voiceDurationMs)
            if (messagePayload.isNotEmpty()) put("messagePayload", JSONObject(messagePayload))
        }
        if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
            return Result.failure(IllegalStateException("Your account changed before this message could be sent. Please retry from the active account."))
        }
        val result = FynxBackendClient.postJsonForSession(context, "/api/messages", body.toString(), requestToken)
            .mapCatching { raw -> fromJson(JSONObject(raw).getJSONObject("message")) }
        if (result.isSuccess) {
            return if (FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) result
            else Result.failure(IllegalStateException("The message was sent from the previous account session. Switch back to check its delivery."))
        }
        if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) return result
        if (canQueueOffline(result.exceptionOrNull())) {
            val recovered = if (FynxBackendClient.isNetworkUnavailableFailure(result.exceptionOrNull())) null
                else history(context, normalizedRecipient).getOrNull()?.asReconciliationCandidate(currentUsername, cleanText, replyToId, mediaId, mediaType)
            if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) return result
            if (recovered != null) return Result.success(recovered)
            if (allowOfflineQueue &&
                FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))
            ) {
                val localId = "offline-${System.currentTimeMillis()}-${UUID.randomUUID()}"
                val currentUserId = FynxBackendClient.currentUserId(context).getOrNull().orEmpty()
                val item = FynxOfflineOutbox.Item(
                    id = localId,
                    requestId = requestId,
                    recipient = normalizedRecipient,
                    text = cleanText,
                    replyToId = replyToId,
                    mediaId = mediaId,
                    mediaType = mediaType,
                    voiceDurationMs = voiceDurationMs,
                    createdAt = System.currentTimeMillis(),
                    marketplaceListingId = marketplaceListingId?.trim()?.takeIf { it.isNotBlank() }
                )
                if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) return result
                if (!FynxOfflineOutbox.enqueue(context, item, expectedAccountKey)) return result
                return Result.success(
                    RemoteMessage(
                        id = localId,
                        senderId = currentUserId,
                        senderUsername = currentUsername.ifBlank { null },
                        recipientId = "local-peer:$normalizedRecipient",
                        recipientUsername = normalizedRecipient,
                        text = cleanText,
                        timestamp = item.createdAt,
                        delivered = false,
                        read = false,
                        edited = false,
                        deleted = false,
                        replyToId = replyToId,
                        mediaId = mediaId,
                        mediaType = mediaType,
                        voiceDurationMs = voiceDurationMs
                    )
                )
            }
        }
        return result
    }

    fun canQueueOffline(error: Throwable?): Boolean =
        FynxBackendClient.isOfflineQueueableFailure(error)

    private fun List<RemoteMessage>.asReconciliationCandidate(currentUsername: String, text: String, replyToId: String?, mediaId: String?, mediaType: String?): RemoteMessage? {
        val now = System.currentTimeMillis()
        return asSequence().filter { it.senderUsername?.trim()?.removePrefix("@").orEmpty().lowercase() == currentUsername }.filter { it.text == text && it.replyToId == replyToId && it.mediaId == mediaId && it.mediaType == mediaType }.filter { it.timestamp == 0L || kotlin.math.abs(now - it.timestamp) <= 120_000L }.maxByOrNull { it.timestamp }
    }

    suspend fun sendStructuredMessage(
        context: Context,
        recipientUsername: String,
        messageType: String,
        payload: Map<String, String>,
        replyToId: String? = null,
        mediaId: String? = null,
        mediaType: String? = null,
        allowOfflineQueue: Boolean = true,
        requestId: String = UUID.randomUUID().toString(),
        expectedAccountKey: String? = FynxAuthStore.accountStorageKey(context),
        requestToken: String? = FynxBackendClient.accessToken(context)
    ): Result<RemoteMessage> {
        val normalizedRecipient = recipientUsername.trim().removePrefix("@").lowercase()
        val currentUsername = (FynxAuthStore.load(context).username ?: "").trim().removePrefix("@").lowercase()
        if (normalizedRecipient.isBlank()) return Result.failure(IllegalArgumentException("A recipient is required."))
        if (currentUsername.isNotBlank() && normalizedRecipient == currentUsername) {
            return Result.failure(IllegalArgumentException("You cannot send a message to your own account."))
        }

        val normalizedType = messageType.trim().lowercase()
        val allowed = setOf("location", "contact", "poll", "sticker", "gif")
        if (normalizedType !in allowed) return Result.failure(IllegalArgumentException("Unsupported message type."))
        if (payload.isEmpty()) return Result.failure(IllegalArgumentException("Message details are required."))

        val normalizedMediaId = mediaId?.trim()?.takeIf { it.isNotBlank() }
        val normalizedMediaType = mediaType?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (normalizedMediaId == null && normalizedMediaType != null) {
            return Result.failure(IllegalArgumentException("Message media is incomplete."))
        }
        if (normalizedMediaId != null && (normalizedMediaId.toLongOrNull() == null || normalizedMediaType !in VALID_MEDIA_TYPES)) {
            return Result.failure(IllegalArgumentException("Message media is invalid."))
        }
        val validGiphyGif = normalizedType == "gif" &&
            payload["provider"] == "giphy" &&
            Regex("^[A-Za-z0-9_-]{1,80}$").matches(payload["giphyId"].orEmpty())
        val validGiphySticker = normalizedType == "sticker" &&
            payload["provider"] == "giphy" && payload["mediaKind"] == "sticker" &&
            Regex("^[A-Za-z0-9_-]{1,80}$").matches(payload["giphyId"].orEmpty())
        if (normalizedType == "gif" && normalizedMediaId == null && !validGiphyGif) {
            return Result.failure(IllegalArgumentException("Choose a GIF from GIPHY or upload an animated image."))
        }
        if (normalizedType == "sticker" && normalizedMediaId == null && payload["emoji"].isNullOrBlank() && !validGiphySticker) {
            return Result.failure(IllegalArgumentException("Choose a sticker from FYNX Essentials or GIPHY."))
        }

        val normalizedPayload = if (normalizedType == "poll") {
            payload.mapValues { (key, value) -> if (key == "options") value.replace("\\u001F", "\u001F") else value }
        } else payload
        val body = JSONObject().apply {
            put("recipientUsername", normalizedRecipient)
            put("text", "")
            put("replyToId", replyToId?.toLongOrNull() ?: JSONObject.NULL)
            put("mediaId", normalizedMediaId?.toLongOrNull() ?: JSONObject.NULL)
            put("mediaType", normalizedMediaType ?: JSONObject.NULL)
            put("messageType", normalizedType)
            put("messagePayload", JSONObject(normalizedPayload))
            put("clientMessageId", requestId)
        }
        if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
            return Result.failure(IllegalStateException("Your account changed before this message could be sent. Please retry from the active account."))
        }
        val result = FynxBackendClient.postJsonForSession(context, "/api/messages", body.toString(), requestToken)
            .mapCatching { fromJson(JSONObject(it).getJSONObject("message")) }
        if (result.isSuccess) {
            return if (FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) result
            else Result.failure(IllegalStateException("The message was sent from the previous account session. Switch back to check its delivery."))
        }
        if (!allowOfflineQueue ||
            !FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context)) ||
            !canQueueOffline(result.exceptionOrNull())
        ) return result

        // Replaying this clientMessageId is idempotent on the backend.
        val localId = "offline-${System.currentTimeMillis()}-${UUID.randomUUID()}"
        val createdAt = System.currentTimeMillis()
        val currentUserId = FynxBackendClient.currentUserId(context).getOrNull().orEmpty()
        val item = FynxOfflineOutbox.Item(
            id = localId,
            requestId = requestId,
            recipient = normalizedRecipient,
            text = "",
            replyToId = replyToId,
            mediaId = normalizedMediaId,
            mediaType = normalizedMediaType,
            voiceDurationMs = 0L,
            createdAt = createdAt,
            messageType = normalizedType,
            messagePayload = normalizedPayload
        )
        if (!FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) return result
        if (!FynxOfflineOutbox.enqueue(context, item, expectedAccountKey)) return result

        return Result.success(
            RemoteMessage(
                id = localId,
                senderId = currentUserId,
                senderUsername = currentUsername.ifBlank { null },
                recipientId = "local-peer:${normalizedRecipient}",
                recipientUsername = normalizedRecipient,
                text = "",
                timestamp = createdAt,
                delivered = false,
                read = false,
                edited = false,
                deleted = false,
                replyToId = replyToId,
                messageType = normalizedType,
                messagePayload = normalizedPayload,
                mediaId = normalizedMediaId,
                mediaType = normalizedMediaType,
                mediaUrl = when {
                    validGiphyGif -> "/api/gifs/media/${payload["giphyId"]}"
                    validGiphySticker -> "/api/stickers/media/${payload["giphyId"]}"
                    else -> null
                }
            )
        )
    }

    suspend fun votePoll(context: Context, messageId: String, optionIndex: Int): Result<List<Pair<Int, Int>>> {
        val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid poll id"))
        return FynxBackendClient.postJson(context, "/api/messages/$id/poll-vote", JSONObject().put("optionIndex", optionIndex).toString()).mapCatching { raw ->
            val counts = JSONObject(raw).optJSONArray("counts") ?: JSONArray()
            buildList { for (i in 0 until counts.length()) { val item = counts.getJSONObject(i); add(item.optInt("optionIndex") to item.optInt("votes")) } }
        }
    }

    suspend fun reactToMessage(context: Context, messageId: String, reaction: String?): Result<RemoteMessage> {
        val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid message id")); val clean = reaction?.trim()?.takeIf { it.isNotBlank() }
        return FynxBackendClient.patchJson(context, "/api/messages/$id/reaction", JSONObject().apply { if (clean == null) put("reaction", JSONObject.NULL) else put("reaction", clean) }.toString()).mapCatching { raw -> fromJson(JSONObject(raw).getJSONObject("message")) }
    }

    suspend fun editMessage(context: Context, messageId: String, text: String): Result<RemoteMessage> {
        val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid message id")); val cleanText = text.trim()
        if (cleanText.isBlank() || cleanText.length > MAX_MESSAGE_LENGTH) return Result.failure(IllegalArgumentException("Message text is invalid."))
        return FynxBackendClient.patchJson(context, "/api/messages/$id", JSONObject().put("text", cleanText).toString()).mapCatching { fromJson(JSONObject(it).getJSONObject("message")) }
    }

    suspend fun setPinned(context: Context, messageId: String, pinned: Boolean): Result<RemoteMessage> {
        val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid message id"))
        return FynxBackendClient.patchJson(context, "/api/messages/$id/pin", JSONObject().put("pinned", pinned).toString()).mapCatching { raw -> fromJson(JSONObject(raw).getJSONObject("message")) }
    }

    suspend fun forwardMessage(context: Context, messageId: String, recipientUsername: String): Result<RemoteMessage> {
        val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid message id")); val recipient = recipientUsername.trim().removePrefix("@").lowercase()
        if (recipient.isBlank()) return Result.failure(IllegalArgumentException("recipient is required"))
        return FynxBackendClient.postJson(context, "/api/messages/$id/forward", JSONObject().put("recipientUsername", recipient).toString()).mapCatching { raw -> fromJson(JSONObject(raw).getJSONObject("message")) }
    }

    suspend fun deleteMessage(context: Context, messageId: String): Result<Unit> { val id = messageId.toLongOrNull() ?: return Result.failure(IllegalArgumentException("invalid message id")); return FynxBackendClient.delete(context, "/api/messages/$id").map { Unit } }

    suspend fun markRead(context: Context, messageIds: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        var updated = 0; var failure: Throwable? = null
        for (id in messageIds.mapNotNull { it.toLongOrNull() }.distinct().take(100)) { val result = FynxBackendClient.postJson(context, "/api/messages/$id/read", "{}"); if (result.isSuccess) updated++ else if (failure == null) failure = result.exceptionOrNull() }
        if (failure != null && updated == 0) Result.failure(failure!!) else Result.success(updated)
    }

    fun toChatMessage(message: RemoteMessage, currentUserId: String): ChatMessage {
        val mediaType = message.mediaType?.trim()?.lowercase()?.takeIf { it in VALID_MEDIA_TYPES }
        val isGiphyGif = message.messageType == "gif" && message.messagePayload["provider"] == "giphy" && Regex("^[A-Za-z0-9_-]{1,80}$").matches(message.messagePayload["giphyId"].orEmpty())
        val isGiphySticker = message.messageType == "sticker" && message.messagePayload["provider"] == "giphy" && message.messagePayload["mediaKind"] == "sticker" && Regex("^[A-Za-z0-9_-]{1,80}$").matches(message.messagePayload["giphyId"].orEmpty())
        val mediaUrl = message.mediaUrl?.trim()?.takeIf {
            it.isNotBlank() && (
                (mediaType != null && (!message.mediaId.isNullOrBlank() || it.startsWith("file://", ignoreCase = true))) ||
                (isGiphyGif && it.startsWith("/api/gifs/media/")) ||
                (isGiphySticker && it.startsWith("/api/stickers/media/"))
            )
        }
        // A response from the server confirms acceptance even when the recipient
        // has not acknowledged delivery. Keep that distinct from local outbox state.
        val fromMe = message.id.startsWith("offline-") || message.senderId == currentUserId
        // Receipt booleans are authoritative once the server accepts a message.
        // Keep deliveryState in the payload only for local outbox/sent states; do not
        // persist a redundant "delivered"/"read" marker that survives reconciliation.
        val payload = when {
            !fromMe -> message.messagePayload - "deliveryState"
            message.id.startsWith("offline-") -> message.messagePayload + ("deliveryState" to "pending")
            message.read || message.delivered -> message.messagePayload - "deliveryState"
            else -> message.messagePayload + ("deliveryState" to "sent")
        }
        return ChatMessage(
            text = if (message.deleted) "Message deleted" else message.text,
            // Offline IDs are created locally; do not rely on a live /api/me lookup to render them as outgoing.
            fromMe = fromMe,
            id = message.id,
            timestamp = message.timestamp,
            delivered = message.delivered,
            read = message.read,
            replyToId = message.replyToId,
            edited = message.edited,
            attachmentUri = mediaUrl,
            attachmentType = mediaType,
            voiceUri = if (mediaType == "audio") mediaUrl else null,
            voiceDurationMs = if (mediaType == "audio") message.voiceDurationMs else 0L,
            messageType = message.messageType,
            messagePayload = payload,
            reaction = message.reaction,
            mediaId = if (mediaUrl != null) message.mediaId?.trim()?.takeIf { it.isNotBlank() } else null,
            pinned = message.pinned,
            senderName = message.senderDisplayName,
            senderUsername = message.senderUsername
        )
    }

    fun fromJson(item: JSONObject): RemoteMessage {
        val parsedMediaId = if (item.isNull("media_id") && item.isNull("mediaId")) null else item.optString("media_id", item.optString("mediaId")).takeIf { it.isNotBlank() }
        val parsedMediaType = item.optString("media_type", item.optString("mediaType")).trim().lowercase().takeIf { it in VALID_MEDIA_TYPES }
        val parsedPayload = (item.optJSONObject("message_payload") ?: item.optJSONObject("messagePayload"))?.let { obj ->
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = obj.opt(key)
                    if (value != null && value != JSONObject.NULL) put(key, value.toString())
                }
            }
        } ?: emptyMap()
        val giphyId = parsedPayload["giphyId"].orEmpty()
        val parsedType = item.optString("message_type", item.optString("messageType"))
        val validGiphyId = Regex("^[A-Za-z0-9_-]{1,80}$").matches(giphyId)
        val parsedMediaUrl = item.optString("mediaUrl").trim().takeIf { it.isNotBlank() && parsedMediaId != null && parsedMediaType != null }
            ?: giphyId.takeIf { parsedType == "gif" && parsedPayload["provider"] == "giphy" && validGiphyId }?.let { "/api/gifs/media/$it" }
            ?: giphyId.takeIf { parsedType == "sticker" && parsedPayload["provider"] == "giphy" && parsedPayload["mediaKind"] == "sticker" && validGiphyId }?.let { "/api/stickers/media/$it" }
        return RemoteMessage(
            id = item.optString("id"),
            senderId = item.optString("sender_id", item.optString("senderId")),
            senderUsername = item.optString("sender_username", item.optString("senderUsername")).takeIf { it.isNotBlank() },
            senderDisplayName = item.optString("sender_display_name", item.optString("senderDisplayName")).takeIf { it.isNotBlank() },
            recipientId = item.optString("recipient_id", item.optString("recipientId")),
            recipientUsername = item.optString("recipient_username", item.optString("recipientUsername")).takeIf { it.isNotBlank() },
            recipientDisplayName = item.optString("recipient_display_name", item.optString("recipientDisplayName")).takeIf { it.isNotBlank() },
            text = item.optString("text"),
            timestamp = item.optDouble("timestamp", 0.0).toLong(),
            delivered = item.optBoolean("delivered", false),
            read = item.optBoolean("read", false),
            edited = item.optBoolean("edited", false),
            deleted = item.optBoolean("deleted", false),
            reaction = item.optString("reaction").takeIf { it.isNotBlank() },
            replyToId = if (item.isNull("reply_to_id") && item.isNull("replyToId")) null else item.optString("reply_to_id", item.optString("replyToId")).takeIf { it.isNotBlank() },
            messageType = item.optString("message_type", item.optString("messageType", "text")),
            messagePayload = parsedPayload,
            mediaId = parsedMediaId,
            mediaType = parsedMediaType,
            mediaUrl = parsedMediaUrl,
            voiceDurationMs = item.optLong("voiceDurationMs", 0L),
            pinned = item.optBoolean("pinned", false)
        )
    }

    private fun encodePathSegment(value: String): String = java.net.URLEncoder.encode(value.trim().removePrefix("@"), "UTF-8")
}
