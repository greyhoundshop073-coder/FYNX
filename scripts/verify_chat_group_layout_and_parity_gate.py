from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
UI = ROOT / "app/src/main/java/com/fynx/app/ui"

PRIVATE = (UI / "ConversationPanel.kt").read_text(encoding="utf-8")
ACTIVE_GROUP = (UI / "FynxGroupsPanel.kt").read_text(encoding="utf-8")
NON_OWNER_LEAVE = ACTIVE_GROUP[ACTIVE_GROUP.rfind("FynxGroupRemoteClient.leaveGroup(context, groupId)"):]
APP = (UI / "FynxApp.kt").read_text(encoding="utf-8")
CALLS = (UI / "FynxCallsPanel.kt").read_text(encoding="utf-8")
REALTIME = (UI / "FynxRealtimeClient.kt").read_text(encoding="utf-8")
MODELS = (UI / "ChatModels.kt").read_text(encoding="utf-8")
GLASS_THEME = (UI / "FynxGlassTheme.kt").read_text(encoding="utf-8")

checks = []
def require(label, condition):
    checks.append((label, bool(condition)))

# The route check prevents a green gate from certifying an unused legacy screen.
require("app routes group conversations to the active FynxGroupConversationPanel", "FynxGroupConversationPanel(groupId = openGroup!!" in APP)
require("active group conversation protects top system inset", "statusBarsPadding" in ACTIVE_GROUP)
PURE_BLACK_PALETTE = GLASS_THEME.split("FynxGlassThemeId.PURE_BLACK ->", 1)[1].split("FynxGlassThemeId.AURORA ->", 1)[0]
require("Pure Black Glass uses only true black background gradient stops while preserving other themes", "id, Color(0xFF000000), Color(0xFF000000), Color(0xFF000000)," in PURE_BLACK_PALETTE and "Color(0xFF080B18)" not in PURE_BLACK_PALETTE and "Color(0xFF182B52)" not in PURE_BLACK_PALETTE and "FynxGlassThemeId.AURORA" in GLASS_THEME and "FynxGlassThemeId.EMERALD" in GLASS_THEME)
require("active group conversation has bottom content padding", "contentPadding = PaddingValues(bottom" in ACTIVE_GROUP)
require("active group conversation uses 48dp minimum touch targets", "Modifier.size(48.dp)" in ACTIVE_GROUP)
require("active group conversation supports message search", "searchQuery" in ACTIVE_GROUP)
require("active group conversation supports reply targets", "replyToId" in ACTIVE_GROUP)
require("active group conversation loads authenticated paginated remote history", "FynxGroupRemoteClient.loadMessagePage(context, groupId)" in ACTIVE_GROUP)
require("active group conversation handles realtime group-message events", "FynxRealtimeClient.Event.GroupMessage" in ACTIVE_GROUP and "realtime.connect()" in ACTIVE_GROUP)
require("active group realtime connection is cancelled and closed with the screen", "awaitCancellation()" in ACTIVE_GROUP and "realtime.close()" in ACTIVE_GROUP)
require("failed group messages remain visible instead of being silently deleted", "it.copy(delivered = false, read = false)" in ACTIVE_GROUP and "messages = messages.map" in ACTIVE_GROUP)
require("active group conversation exposes a retry action for unsent messages", 'TextButton(enabled = !sending, onClick = {' in ACTIVE_GROUP and 'Text(if (unsentCount == 1) "Retry" else "Retry all")' in ACTIVE_GROUP)
require("Group member directory withholds blocking until group history and live delivery enforce account blocks", 'Text("Block unavailable")' in ACTIVE_GROUP and "FynxSocialClient.block(context, normalizedUsername)" not in ACTIVE_GROUP and "FynxSocialClient.unblock(context, normalizedUsername)" in ACTIVE_GROUP)
require("Group tools do not advertise story sharing until a real status-to-group flow exists", "Share a story to group" not in (UI / "FynxGroupSocialBatch.kt").read_text(encoding="utf-8") and "onStoryShare" not in (UI / "FynxGroupSocialBatch.kt").read_text(encoding="utf-8") and "Story shared to " not in ACTIVE_GROUP)
require("active group conversation retries every failed outgoing message, not only the last one", 'messages.filter { it.fromMe && !it.delivered }' in ACTIVE_GROUP and 'Text(if (unsentCount == 1) "Retry" else "Retry all")' in ACTIVE_GROUP and "for (failedMessage in pendingMessages)" in ACTIVE_GROUP)
require("private and group Gallery avoid the crashing maxItems=1 multi-picker contract", "PickMultipleVisualMedia(maxItems = 1)" not in PRIVATE and "PickMultipleVisualMedia(maxItems = 1)" not in ACTIVE_GROUP)
require("active group Gallery opens the device media picker with the valid single-item contract", "ActivityResultContracts.PickVisualMedia()" in ACTIVE_GROUP and "PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)" in ACTIVE_GROUP)
require("active group Camera picker sends captured media through the authenticated group pipeline", "FynxGroupCameraPicker(context, onMediaSelected" in ACTIVE_GROUP and "sendGroupAttachment(uri, type)" in ACTIVE_GROUP)
require("active group Files opens the document picker", "groupDocumentPicker.launch(arrayOf(\"*/*\"))" in ACTIVE_GROUP and "ActivityResultContracts.OpenDocument()" in ACTIVE_GROUP)
require("group media picker validates MIME type before sending", 'mime.startsWith("video/")' in ACTIVE_GROUP and 'mime.startsWith("image/")' in ACTIVE_GROUP)
require("group attachments remain retryable after send failure with clear user-facing copy", "it.copy(delivered = false, read = false)" in ACTIVE_GROUP and ("Attachment could not be sent." in ACTIVE_GROUP or "Attachment not sent yet. It is saved for retry" in ACTIVE_GROUP))
require("group attachments are copied into account-scoped app-owned storage before upload so picker URIs survive screen exit", "stagePendingGroupAttachment(context, uri, type)" in ACTIVE_GROUP and "fynx_group_pending_media_$accountSuffix" in ACTIVE_GROUP and "accountStorageKey(context)" in ACTIVE_GROUP and "destination.outputStream()" in ACTIVE_GROUP)
require("group attachment staging enforces the transport 12 MB limit before filling app storage", "MAX_STAGED_GROUP_ATTACHMENT_BYTES = 12L * 1024 * 1024" in ACTIVE_GROUP and "MAX_STAGED_GROUP_IMAGE_BYTES = 12L * 1024 * 1024" in ACTIVE_GROUP and "totalBytes += read" in ACTIVE_GROUP and "totalBytes <= maxBytes" in ACTIVE_GROUP)
require("successful group attachment sends clean up staged files while failures retain them for retry", "deletePendingGroupAttachment(context, stagedUri.toString())" in ACTIVE_GROUP and "failedMessage.attachmentUri?.let { deletePendingGroupAttachment(context, it) }" in ACTIVE_GROUP)
require("group document retry does not default unknown attachment MIME to JPEG", "groupAttachmentMimeType(context,uri,mediaType)" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "\"application/octet-stream\"" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
require("staged group documents preserve their original filename extension", "OpenableColumns.DISPLAY_NAME" in ACTIVE_GROUP and "sourceExtension.ifBlank" in ACTIVE_GROUP)
require("group attachment retry reuses an uploaded media ID instead of uploading duplicate media", "message.mediaId?:persisted?.mediaId" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "it.copy(mediaId=mediaId,attachmentType=mediaType)" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
require("active group microphone requests runtime permission before recording", "ActivityResultContracts.RequestPermission()" in ACTIVE_GROUP and "Manifest.permission.RECORD_AUDIO" in ACTIVE_GROUP)
require("active group microphone records AAC audio and sends it through the attachment pipeline", "MediaRecorder.AudioEncoder.AAC" in ACTIVE_GROUP and "sendGroupAttachment(Uri.fromFile(file), \"audio\")" in ACTIVE_GROUP)
require("active group microphone has a stop/send control and rejects empty recordings", "Icons.Default.Stop" in ACTIVE_GROUP and "duration < 500L" in ACTIVE_GROUP and "Voice message" in ACTIVE_GROUP)
require("active group voice recording is cleaned up when leaving the conversation", "DisposableEffect(groupId)" in ACTIVE_GROUP and "activeVoiceRecorder?.let" in ACTIVE_GROUP)
require("active group Location action opens a location-share dialog and sends a map link", "showLocationShare = true" in ACTIVE_GROUP and "https://maps.google.com/?q=$mapsQuery" in ACTIVE_GROUP and "FynxGroupLocationShareDialog" in ACTIVE_GROUP)
require("active group Contact action collects and sends selected contact details", "showContactShare = true" in ACTIVE_GROUP and "FynxGroupContactShareDialog" in ACTIVE_GROUP and "Phone: $phone" in ACTIVE_GROUP)
require("active group Poll action opens the existing group content panel directly", "showPollsDirectly = true" in ACTIVE_GROUP and "openContentInitially = showPollsDirectly" in ACTIVE_GROUP and "mutableStateOf(openContentInitially)" in (UI / "FynxGroupSocialBatch.kt").read_text(encoding="utf-8"))

# Default FYNX glass appearance is shared by private and group conversations.
require("primary Pure Black Glass palette uses a black surface with Azure Blue outgoing and charcoal incoming bubbles", "Color(0xFF000000)" in GLASS_THEME and "Color(0xFF007FFF)" in GLASS_THEME and "Color(0xFF242A33)" in GLASS_THEME)
require("private and group conversations use the same theme-aware bubble brush helper", "fynxGlassMessageBubbleBrush(glassPalette, message.fromMe, bubbleTransparency, bubbleGradient)" in PRIVATE and "fynxGlassMessageBubbleBrush(glassPalette, message.fromMe, bubbleTransparency, bubbleGradient)" in ACTIVE_GROUP)
require("text-only private and group message metadata does not force bubbles to full width", "Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End" in PRIVATE and "Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End" in ACTIVE_GROUP)
require("private and group message lists use deliberate vertical rhythm and inset spacing", "verticalArrangement = Arrangement.spacedBy(8.dp)" in PRIVATE and "verticalArrangement = Arrangement.spacedBy(8.dp)" in ACTIVE_GROUP and "padding(horizontal = 14.dp, vertical = 6.dp)" in PRIVATE and "padding(horizontal = 14.dp, vertical = 6.dp)" in ACTIVE_GROUP)
require("group bubbles use a responsive screen-width cap rather than a fixed narrow width", "val messageBubbleMaxWidth = (screenWidthDp.dp * 0.82f).coerceAtMost(360.dp)" in ACTIVE_GROUP and ".widthIn(max = messageBubbleMaxWidth)" in ACTIVE_GROUP)
require("incoming group messages resolve participant avatars and display sender names", "FynxAvatar(message.senderName" in ACTIVE_GROUP and "ownerUsername = message.senderUsername" in ACTIVE_GROUP and "Group member" in ACTIVE_GROUP)
require("default group wallpaper is pure black while alternative group wallpapers remain available", "else->Color(0xFF000000)" in (UI / "FynxGroupWallpaper.kt").read_text(encoding="utf-8") and all(name in (UI / "FynxGroupWallpaper.kt").read_text(encoding="utf-8") for name in ["Classic","Midnight","Aurora","Sunrise"]))

# Shared private-chat and model contracts remain covered.
require("private chat protects top system inset", "statusBarsPadding" in PRIVATE)
require("message model supports audio attachments", "attachmentType: String?" in MODELS and "audio" in MODELS and "ChatMessage" in MODELS)

require("group remote messages are not falsely marked read before a participant read receipt", "delivered=true,read=false" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "delivered=true,read=true" not in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
require("ChatMessage model carries the server deleted-message state without changing existing constructor call sites", "val deleted: Boolean = false" in MODELS and "deleted=m.deleted" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
require("deleted group messages render the deleted state rather than their old text", 'if(m.deleted)"Message deleted" else m.text' in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "deleted=m.deleted" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
require("successful group attachment cleanup targets the account-scoped staging directory and remains confined to app files", 'accountScopedDirectory.name.startsWith("fynx_group_pending_media_")' in ACTIVE_GROUP and "accountScopedDirectory.parentFile == filesDirectory" in ACTIVE_GROUP and 'File(context.filesDir, "fynx_group_pending_media")' not in ACTIVE_GROUP)

require("group Gallery uses the Android single-item photo picker for images and videos rather than a generic file picker", "ActivityResultContracts.PickVisualMedia()" in ACTIVE_GROUP and "PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)" in ACTIVE_GROUP and 'groupMediaPicker.launch("*/*")' not in ACTIVE_GROUP)
require("private chat Gallery uses the Android single-item photo picker for images and videos while Files retains the document picker", "ActivityResultContracts.PickVisualMedia()" in PRIVATE and "PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)" in PRIVATE and 'galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))' in PRIVATE and 'Triple("Files", Icons.Default.Description) { showAttachmentSheet = false; mediaPicker.launch(arrayOf("application/pdf"' in PRIVATE)
require("private chat maps selected MIME types to supported semantic media types and never guesses unknown files are images", 'attachmentType = context.contentResolver.getType(uris.first())?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "application/octet-stream"' in PRIVATE and 'attachmentType?.startsWith("image/") == true -> "image"' in PRIVATE and 'attachmentType?.startsWith("video/") == true -> "video"' in PRIVATE and 'attachmentType?.startsWith("audio/") == true -> "audio"' in PRIVATE and 'else -> "document"' in PRIVATE and 'val selectedType = attachmentType ?: "image"' not in PRIVATE)
require("private chat media attachments use durable app-owned staging and the stable outbox retry path", "FynxOfflineOutbox.enqueueAttachment(context, item, sourceUri, mimeType)" in PRIVATE and "FynxOfflineSync.drain(context)" in PRIVATE and "sentMessageId" in (UI / "FynxOfflineOutbox.kt").read_text(encoding="utf-8") and "FynxProductionMessaging.uploadMedia(" in (UI / "FynxOfflineSync.kt").read_text(encoding="utf-8"))
require("private voice messages remain available for explicit retry after upload or send failure and reuse uploaded media", "pendingVoiceRetry = file to duration" in PRIVATE and "uploadedVoiceCache?.takeIf { it.first == pendingFile.absolutePath }?.second" in PRIVATE and "pendingVoiceRetry = null" in PRIVATE and '"Retry voice message"' in PRIVATE)
require("declining an incoming call sends a reject signal rather than an ended signal", (("if (incoming) realtimeClient.sendCallReject(current.id, it, video)" in CALLS and "else realtimeClient.sendCallEnd(current.id, it, video)" in CALLS) or ("if (incoming) realtimeClient.sendCallReject(current.id, peer, video)" in CALLS and "else realtimeClient.sendCallEnd(current.id, peer, video)" in CALLS and "if (current != null)" in CALLS)))
require("a second incoming call while busy receives an explicit busy signal", "realtimeClient.sendCallBusy(event.callId, event.fromUserId" in CALLS and 'fun sendCallBusy(callId: String, targetUserId: String, video: Boolean) = sendCall(callId, targetUserId, if (video) "video" else "voice", "busy")' in REALTIME)
require("denied permissions on an incoming call send a reject signal to stop remote ringing", "val declinedIncoming = pendingIncomingAccept" in CALLS and "if (declinedIncoming)" in CALLS and "targetUserId?.let { realtimeClient.sendCallReject(current.id, it, video) }" in CALLS)
require("ICE recovery clears its current coroutine before scheduling another retry, so all bounded attempts can run", "recoveryJob = null\n                scheduleIceRecovery()" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "iceRecoveryAttempts >= 3" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
VIDEO_SURFACE = (UI / "FynxCallVideoSurface.kt").read_text(encoding="utf-8")
require("video renderer attaches the track once per renderer lifecycle and does not clear frames on every recomposition", "key(track)" in VIDEO_SURFACE and "track.addSink(this)" in VIDEO_SURFACE and "track.removeSink(renderer)" in VIDEO_SURFACE and "renderer.clearImage()" not in VIDEO_SURFACE and "track.addSink(renderer)" not in VIDEO_SURFACE)
ACTIVE_CALL = (UI / "FynxActiveCallPanel.kt").read_text(encoding="utf-8")
require("active video call displays remote video full-screen and local preview as a mirrored floating tile", "FynxCallVideoSurface(remoteVideoTrack, Modifier.fillMaxSize(), mirror = false)" in ACTIVE_CALL and "FynxCallVideoSurface(localVideoTrack, Modifier.fillMaxSize(), mirror = true)" in ACTIVE_CALL and "Alignment.TopEnd" in ACTIVE_CALL)
require("call media setup reports a failed peer connection instead of continuing without a connection", "if (peerConnection == null)" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "Could not establish the call connection" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("call audio setup checks that an audio track was created and attached before proceeding", "if (audioTrack == null)" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "Could not attach call audio" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "pc.addTrack(track) == null" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("video calls report missing cameras and camera capturer failures instead of silently returning", "No camera is available" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "Could not open the selected camera" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "Could not start camera video" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("camera video setup cleans partial camera resources after initialization or capture errors", "runCatching { cameraCapturer?.stopCapture() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { surfaceTextureHelper?.dispose() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { eglBase?.release() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("failed local video-track attachment and camera startup exceptions release every partially created video resource", "releaseLocalVideoResources()" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { videoTrack?.dispose() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { videoSource?.dispose() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "You can continue with voice if available." in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("call disconnect continues releasing every resource even if one WebRTC dispose or audio-router stop operation throws", "releaseLocalVideoResources()" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { peerConnection?.close() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { peerConnection?.dispose() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { audioTrack?.dispose() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "runCatching { audioRouter.stop() }" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8"))
require("remote video surface is cleared when the WebRTC stream is removed", "callbacks.onRemoteVideoTrack(null)" in (UI / "FynxWebRtcCallEngine.kt").read_text(encoding="utf-8") and "onRemoteVideoTrack = { track: VideoTrack? -> remoteVideoTrack = track?.apply { setEnabled(true) } }" in CALLS and "remoteVideoTrack = null" in CALLS)
require("failed ICE calls reset session state and release call resources instead of leaving a stuck active call", "PeerConnection.IceConnectionState.FAILED -> scope.launch" in CALLS and "FynxCallsStore.updateStatus(context, failed.id, \"Failed\", missed = false)" in CALLS and "pendingIncomingAccept = false" in CALLS and "mediaEngineForCleanup[0]?.disconnect()" in CALLS)
require("group attachment actions use distinct colors for quick recognition", "tint = Color(0xFF1685F8)" in ACTIVE_GROUP and "tint = Color(0xFF8B6FF7)" in ACTIVE_GROUP and "tint = Color(0xFF00C99A)" in ACTIVE_GROUP and "tint = Color(0xFF00A8E8)" in ACTIVE_GROUP and "tint = Color(0xFFFFB938)" in ACTIVE_GROUP)
require("group composer exposes a dedicated video-note camera action and sends it through the group attachment pipeline", "FynxGroupCameraPicker(context, videoNoteMode = true" in ACTIVE_GROUP and 'Text("Video note", style = MaterialTheme.typography.labelMedium, color = Color(0xFFEF6C35))' in ACTIVE_GROUP and "sendGroupAttachment(uri, type)" in ACTIVE_GROUP)
require("chat attachment sheet gives each action its own recognizable color", '"Camera" -> Color(0xFFE85D75)' in PRIVATE and '"Gallery" -> Color(0xFF1685F8)' in PRIVATE and '"Files" -> Color(0xFF8B6FF7)' in PRIVATE and '"Location" -> Color(0xFF00A879)' in PRIVATE and '"Contact" -> Color(0xFF00A8E8)' in PRIVATE and '"Poll" -> Color(0xFFFFB938)' in PRIVATE and '"Video note" -> Color(0xFFEF6C35)' in PRIVATE)

# Active Group user-journey contracts.
require("Group keyboard and send button share the server-backed text send helper", "shareGroupTextMessage(text, replyToId)" in ACTIVE_GROUP)
require("Group optimistic sends never claim delivery or read before server acceptance", "delivered = true, read = true" not in ACTIVE_GROUP)
require(
    "Group UI shows per-member read state only when authenticated receipts exist",
    (
        ('Text(if (message.readBy.isNotEmpty()) \"✓✓\" else if (message.delivered) \"✓\" else \"◷\"' in ACTIVE_GROUP) or
        (
            "FynxConversationMessageMetadata(" in ACTIVE_GROUP and
            "message.readBy.isNotEmpty() -> FynxMessageDeliveryState.READ" in ACTIVE_GROUP and
            "message.delivered -> FynxMessageDeliveryState.DELIVERED" in ACTIVE_GROUP and
            "else -> FynxMessageDeliveryState.PENDING" in ACTIVE_GROUP
        )
    ) and 'Seen by ${message.readBy.size}' in ACTIVE_GROUP
)
require("Active Group message menu exposes authenticated sender-only Edit", 'Text("Edit")' in ACTIVE_GROUP and "message.fromMe && message.text.isNotBlank() && !message.deleted" in ACTIVE_GROUP and "FynxGroupRemoteClient.editMessage(context, groupId, messageId, updatedText)" in ACTIVE_GROUP)
require("Group edit mode exposes cancel and submits through one handler", 'Text("Editing message",' in ACTIVE_GROUP and "onClick = { editingMessageId = null; text = \"\" }" in ACTIVE_GROUP and "editingMessageId != null -> submitGroupEdit()" in ACTIVE_GROUP)


require("Group Members dialog refreshes authoritative roster from backend", "FynxGroupRemoteClient.loadMembers(context, group.id)" in ACTIVE_GROUP and "hasServerAccess" in ACTIVE_GROUP)
require("Group member addition uses authenticated dedicated endpoint", "FynxGroupRemoteClient.addMember(context, current.id, clean)" in ACTIVE_GROUP)
require("Group promote and demote actions use server-authoritative endpoints", "FynxGroupRemoteClient.promoteMember(context, current.id, normalizedUsername)" in ACTIVE_GROUP and "FynxGroupRemoteClient.demoteMember(context, current.id, normalizedUsername)" in ACTIVE_GROUP)
require("Group remove action calls server endpoint and protects owner/self", "FynxGroupRemoteClient.removeMember(context, current.id, normalizedUsername)" in ACTIVE_GROUP and "!isOwnerMember && !isSelfMember" in ACTIVE_GROUP)
require("Group block/unblock uses authenticated account social API", "FynxSocialClient.block(context, normalizedUsername)" in ACTIVE_GROUP and "FynxSocialClient.unblock(context, normalizedUsername)" in ACTIVE_GROUP)
require("Membership callback does not full-sync local changes over server authority", "FynxGroupRemoteClient.syncGroup(context, updated)" not in ACTIVE_GROUP)
require("Group client has authenticated promote/demote/remove wrappers", all(token in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") for token in ["suspend fun promoteMember", "suspend fun demoteMember", "suspend fun removeMember"]))

require("active group search queries full authenticated history, not only the local page", "query = normalizedQuery" in ACTIVE_GROUP and "remoteGroupSearchResults" in ACTIVE_GROUP)
require("group full-history search enforces 2-100 characters and debounces", "normalizedQuery.length < 2" in ACTIVE_GROUP and "if (it.length <= 100) searchQuery = it" in ACTIVE_GROUP and "delay(300L)" in ACTIVE_GROUP)
require("group search supports cursor pagination and appends older matches", "remoteGroupSearchCursor" in ACTIVE_GROUP and "remoteGroupSearchHasMore" in ACTIVE_GROUP and "loadOlderGroupSearchResults()" in ACTIVE_GROUP and "distinctBy { it.id }.sortedBy { it.timestamp }" in ACTIVE_GROUP)
require("group search exposes empty-result and offline-cache fallback states", "No matching messages found in this group." in ACTIVE_GROUP and "Offline: showing only messages already loaded on this device." in ACTIVE_GROUP)
require("Android group-history client encodes q and preserves the timestamp/ID cursor", "query:String?=null" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "&q=${Uri.encode(it)}" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "beforeTimestamp" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))


require("active Group More menu exposes Leave group or transfer ownership for owners", 'Text(if (isGroupOwner) "Transfer ownership & leave" else "Leave group")' in ACTIVE_GROUP and "showLeaveGroupDialog = true" in ACTIVE_GROUP)
require("non-owner Leave group calls the authenticated backend leave endpoint before account-scoped local group removal", "FynxGroupRemoteClient.leaveGroup(context, groupId)" in NON_OWNER_LEAVE and "FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == \"signed_out\" })" in NON_OWNER_LEAVE and "onBack()" in NON_OWNER_LEAVE and NON_OWNER_LEAVE.index("FynxGroupRemoteClient.leaveGroup(context, groupId)") < NON_OWNER_LEAVE.index("FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == \"signed_out\" })") < NON_OWNER_LEAVE.index("onBack()"))
require("group owner must transfer ownership to another current member before leaving", "FynxGroupRemoteClient.transferOwnership(context, groupId, transferTargetUsername)" in ACTIVE_GROUP and "transferCandidates" in ACTIVE_GROUP and "member.copy(role = FynxGroupRole.MODERATOR)" in ACTIVE_GROUP)
require("Android group remote client wraps authenticated ownership and leave endpoints", "suspend fun transferOwnership" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8") and "suspend fun leaveGroup" in (UI / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8"))
# Chat 3 private and group composer completion contracts.
require("private Chat has one anchored call-options icon instead of separate permanent call icons", PRIVATE.count("IconButton(onClick = { showCallMenu = true }") == 1 and "DropdownMenu(expanded = showCallMenu" in PRIVATE and "IconButton(onClick = onVoiceCall" not in PRIVATE and "IconButton(onClick = onVideoCall" not in PRIVATE)
require("private Chat avatar and contact name share the same profile destination", PRIVATE.count("onOpenProfile(chat.username)") >= 2 and 'onClickLabel = "Open ${chat.name}\'s profile"' in PRIVATE)
require("private voice and video choices route to the real Calls screen and WebRTC engine", "onVoiceCall = { callTarget = openChat!!.username" in APP and "onVideoCall = { callTarget = openChat!!.username" in APP and "FynxWebRtcCallEngine(" in CALLS and "realtimeClient.sendCallInvite" in CALLS)
require("private composer loads, debounces and saves drafts on IO", "FynxChatDraftStore.load(context, chat.username)" in PRIVATE and "delay(450L)" in PRIVATE and "FynxChatDraftStore.save(context, chat.username, text)" in PRIVATE and "withContext(Dispatchers.IO)" in PRIVATE)
require("private composer clears drafts only after server acceptance, owns offline queueing, and blocks duplicate sends while pending", "FynxChatDraftStore.clear(context, chat.username)" in PRIVATE and "FynxOfflineOutbox.enqueue(" in PRIVATE and "Message saved on this device" in PRIVATE and "allowOfflineQueue = false" in PRIVATE and "observedPendingDrafts.values.any { it == value }" in PRIVATE)
require("Group composer uses a distinct group_<id> draft key and restores drafts on entry", 'val groupDraftKey = remember(groupId) { "group_$groupId" }' in ACTIVE_GROUP and "FynxChatDraftStore.load(context, groupDraftKey)" in ACTIVE_GROUP)
require("Group composer debounces draft writes on IO", "FynxChatDraftStore.save(context, groupDraftKey, text)" in ACTIVE_GROUP and "delay(450L)" in ACTIVE_GROUP and "withContext(Dispatchers.IO)" in ACTIVE_GROUP)
require("Group composer persists before sending, clears only after server success, and retains drafts on failure", "FynxChatDraftStore.save(context, groupDraftKey, normalized)" in ACTIVE_GROUP and "FynxChatDraftStore.clear(context, groupDraftKey)" in ACTIVE_GROUP and "FynxGroupRemoteClient.sendMessage(context, groupId, message" in ACTIVE_GROUP)

failed = [label for label, ok in checks if not ok]
print(f"CHAT/GROUP ACTIVE-SCREEN PARITY + LAYOUT: {len(checks)-len(failed)}/{len(checks)} checks passed")
if failed:
    raise SystemExit("GATE RED: " + "; ".join(failed))
print("GATE GREEN: active Chat/Group route, realtime, and layout contracts are present")

require("private Chat has one anchored call-options icon instead of separate permanent call icons", PRIVATE.count("IconButton(onClick = { showCallMenu = true }") == 1 and "DropdownMenu(expanded = showCallMenu" in PRIVATE and "IconButton(onClick = onVoiceCall" not in PRIVATE and "IconButton(onClick = onVideoCall" not in PRIVATE)
require("private Chat avatar and contact name share the same profile destination", PRIVATE.count("onOpenProfile(chat.username)") >= 2 and 'onClickLabel = "Open ${chat.name}\'s profile"' in PRIVATE)
require("private voice and video choices route to the real Calls screen and WebRTC engine", "onVoiceCall = { callTarget = openChat!!.username" in APP and "onVideoCall = { callTarget = openChat!!.username" in APP and "FynxWebRtcCallEngine(" in CALLS and "realtimeClient.sendCallInvite" in CALLS)
require("private composer loads, debounces and saves drafts on IO", "FynxChatDraftStore.load(context, chat.username)" in PRIVATE and "delay(450L)" in PRIVATE and "FynxChatDraftStore.save(context, chat.username, text)" in PRIVATE and "withContext(Dispatchers.IO)" in PRIVATE)
require("private composer clears drafts only after server acceptance, owns offline queueing, and blocks duplicate sends while pending", "FynxChatDraftStore.clear(context, chat.username)" in PRIVATE and "FynxOfflineOutbox.enqueue(" in PRIVATE and "Message saved on this device" in PRIVATE and "allowOfflineQueue = false" in PRIVATE and "observedPendingDrafts.values.any { it == value }" in PRIVATE)
require("Group composer uses a distinct group_<id> draft key and restores drafts on entry", 'val groupDraftKey = remember(groupId) { "group_$groupId" }' in ACTIVE_GROUP and "FynxChatDraftStore.load(context, groupDraftKey)" in ACTIVE_GROUP)
require("Group composer debounces draft writes on IO", "FynxChatDraftStore.save(context, groupDraftKey, text)" in ACTIVE_GROUP and "delay(450L)" in ACTIVE_GROUP and "withContext(Dispatchers.IO)" in ACTIVE_GROUP)
require("Group composer persists before sending, clears only after server success, and retains drafts on failure", "FynxChatDraftStore.save(context, groupDraftKey, normalized)" in ACTIVE_GROUP and "FynxChatDraftStore.clear(context, groupDraftKey)" in ACTIVE_GROUP and "FynxGroupRemoteClient.sendMessage(context, groupId, message" in ACTIVE_GROUP)
