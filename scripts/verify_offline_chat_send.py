from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(relative: str) -> str:
    path = ROOT / relative
    if not path.is_file():
        raise SystemExit(f"FAIL: required file missing: {relative}")
    return path.read_text(encoding="utf-8")


production = read("app/src/main/java/com/fynx/app/ui/FynxProductionMessaging.kt")
backend_client = read("app/src/main/java/com/fynx/app/ui/FynxBackendClient.kt")
outbox = read("app/src/main/java/com/fynx/app/ui/FynxOfflineOutbox.kt")
sync = read("app/src/main/java/com/fynx/app/ui/FynxOfflineSync.kt")
store = read("app/src/main/java/com/fynx/app/ui/FynxChatStore.kt")
conversation = read("app/src/main/java/com/fynx/app/ui/ConversationPanel.kt")
store_tests = read("app/src/test/java/com/fynx/app/ui/FynxChatOutboxReconciliationTest.kt")
backend = read("backend/server.js")

structured_start = production.find("suspend fun sendStructuredMessage(")
structured_end = production.find("\n    suspend fun votePoll(", structured_start)
if structured_start < 0 or structured_end < 0:
    raise SystemExit("FAIL: structured-message send boundary is missing")
structured = production[structured_start:structured_end]

successful_send_start = sync.find("if (result.isSuccess)")
successful_send_end = sync.find("\n            } else {", successful_send_start)
successful_send = sync[successful_send_start:successful_send_end] if successful_send_start >= 0 and successful_send_end > successful_send_start else ""
success_order = [
    successful_send.find("FynxChatStore.replaceMessage"),
    successful_send.find("FynxOfflineOutbox.markSent(context, item.id, remote.id, accountKey)"),
    successful_send.find("FynxOfflineOutbox.remove(context, item.id, accountKey)"),
]

checks = [
    ("ordinary text/media sends retain the existing offline queue", "allowOfflineQueue: Boolean = true" in production and "FynxOfflineOutbox.enqueue" in production),
    ("locally generated offline IDs always render as outgoing without relying on /api/me", 'fromMe = message.id.startsWith("offline-") || message.senderId == currentUserId' in production),
    ("text-send outbox entries preserve optional Marketplace listing context for reconnect", "marketplaceListingId: String? = null" in production and "marketplaceListingId = marketplaceListingId?.trim()?.takeIf { it.isNotBlank() }" in production),
    ("ordinary outbox entries retain reply and media fields", all(token in production for token in ["replyToId = replyToId", "mediaId = mediaId", "mediaType = mediaType"])),
    ("outbox remains durable and account-scoped", "SharedPreferences" in outbox and "FynxAuthStore.accountStorageKey(context)" in outbox and "PREFS_PREFIX + encodedAccount" in outbox),
    ("outbox refuses to queue without an account identity", "val name = preferencesName(context, expectedAccountKey) ?: return false" in outbox),
    ("legacy text outbox entries remain readable", 'o.optString("messageType").ifBlank { "text" }' in outbox),
    ("structured message type and payload are persisted", 'put("messageType", item.messageType)' in outbox and 'put("messagePayload", JSONObject(item.messagePayload))' in outbox),
    ("structured payload is restored from durable storage", 'o.optJSONObject("messagePayload")' in outbox and "messagePayload = payload" in outbox),
    ("structured sends have an opt-out used during retry", "allowOfflineQueue: Boolean = true" in structured and "!allowOfflineQueue" in structured),
    ("structured sends preserve a stable idempotency key", 'put("clientMessageId", requestId)' in structured and "requestId = requestId" in structured),
    ("structured transport failures require a current account session and typed eligibility", "canQueueOffline(result.exceptionOrNull())" in structured and "FynxBackendClient.isRequestSessionCurrent(expectedAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))" in structured and "FynxOfflineOutbox.enqueue(context, item, expectedAccountKey)" in structured),
    ("offline queue policy rejects expired sessions and uses explicit retry status codes", "FynxBackendClient.isOfflineQueueableFailure(error)" in production and "FynxUnauthorizedException -> return false" in backend_client and "isOfflineQueueableHttpStatus(status: Int)" in backend_client),
    ("queued structured previews preserve type and payload", "messageType = normalizedType" in structured and "messagePayload = normalizedPayload" in structured),
    ("sync retries structured messages with original request ID", 'if (item.messageType == "text")' in sync and "sendStructuredMessage(" in sync and "requestId = item.requestId" in sync),
    ("sync never recursively queues failed retries", "allowOfflineQueue = false" in sync),
    ("successful sync replaces the pending row, records the server message ID, then removes only the initiating account queue item", successful_send_end > successful_send_start and all(position >= 0 for position in success_order) and success_order == sorted(success_order)),
    ("chat history persists structured payloads", 'put("messageType", message.messageType)' in store and 'put("messagePayload", JSONObject(message.messagePayload))' in store),
    ("acknowledgement inserts authoritative messages when the pending UI row is missing", "current.filterNot { it.id == replacement.id } + replacement" in store),
    ("late snapshots are reconciled with the acknowledged server ID", "reconcilePendingOutboxMessages(messages, previous, aliases)" in store and "OUTBOX_REPLACEMENTS_SUFFIX" in store),
    ("stale-snapshot reconciliation has unit tests", all(name in store_tests for name in ["replacesPendingSnapshotWithAuthoritativeServerMessage", "preservesServerMessageWhenOlderSnapshotHasNotSeenPendingItemYet", "clearsAliasOnceUiSnapshotContainsServerMessage"])),
    ("backend permits location/contact/poll payloads without uploaded media", "messageType === 'text' && !text && !Number.isInteger(mediaId)" in backend),
    ("backend allows built-in stickers and validated GIPHY GIF references without trusting client URLs", "const builtInSticker = messageType === 'sticker'" in backend and "const giphyGif = messageType === 'gif'" in backend and "messagePayload?.provider === 'giphy'" in backend and "messagePayload?.giphyId" in backend and "messageType === 'gif' && !Number.isInteger(mediaId) && !giphyGif" in backend and "giphyId" in structured and "GIPHY_API_KEY" in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8")),
    ("backend idempotency is enforced by client message ID", "client_message_id TEXT" in backend and "ON CONFLICT (sender_id, client_message_id)" in backend),
    ("location/contact/poll UI paths use structured transport", all(token in conversation for token in ['"location"', '"contact"', '"poll"', "sendStructuredMessage("])),
    ("private media is staged to app-owned storage before a durable retry is queued", "FynxOfflineOutbox.enqueueAttachment(context, item, sourceUri, mimeType)" in conversation and "localMediaPath" in outbox and "FynxProductionMessaging.uploadMedia(" in sync and "FynxOfflineSync.drain(context)" in conversation),
    ("pending media has a visible local placeholder", 'message.mediaId != null && message.attachmentUri == null' in conversation and "waiting to send" in conversation),
    ("pending polls cannot be voted before successful send", 'enabled = !message.id.startsWith("offline-")' in conversation),
]

for label, ok in checks:
    if not ok:
        raise SystemExit(f"FAIL: {label}")
    print(f"PASS: {label}")
