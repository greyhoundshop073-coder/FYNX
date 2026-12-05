package com.fynx.app.ui

import android.Manifest
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.location.LocationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.ContextCompat
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationPanel(chat: ChatPreview, marketplaceListingId: String? = null, onBack: () -> Unit, onOpenProfile: (String) -> Unit = {}, onVoiceCall: () -> Unit = {}, onVideoCall: () -> Unit = {}, externalMessageListState: LazyListState? = null, externalInitialPositionHandled: MutableState<Boolean>? = null) {
    val context = LocalContext.current
    val currentAccountKey = FynxAuthStore.accountStorageKey(context)
    val screenWidthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
    val messageBubbleMaxWidth = (screenWidthDp.dp * FynxConversationPreferences.chatBubbleWidth(context, chat.username)).coerceAtMost(420.dp)
    val voiceNoteMaxWidth = (screenWidthDp.dp * 0.68f).coerceAtMost(300.dp)
    val selectedChatTheme = FynxGlassThemeId.entries.firstOrNull { it.label == FynxConversationPreferences.chatWallpaper(context, chat.username) } ?: FynxGlassThemeId.PURE_BLACK
    val glassThemeId = if (FynxConversationPreferences.chatNightMode(context, chat.username) && selectedChatTheme == FynxGlassThemeId.LIGHT) FynxGlassThemeId.AURORA else selectedChatTheme
    val glassPalette = fynxGlassPalette(glassThemeId)
    val messageTextSizeSp = FynxConversationPreferences.chatTextSizeSp(context, chat.username)
    var messageStyle by remember { mutableStateOf(FynxPreferencesStore.loadSettingsMessageStyle(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("fynx_preferences", Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "settings_message_style") messageStyle = FynxPreferencesStore.loadSettingsMessageStyle(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val messageHorizontalPadding = when (messageStyle) { "Compact" -> 7.dp; "Comfortable" -> 13.dp; else -> 9.dp }
    val messageVerticalPadding = when (messageStyle) { "Compact" -> 3.dp; "Comfortable" -> 8.dp; else -> 5.dp }
    val messageCornerRadius = FynxConversationPreferences.chatBubbleCornerRadius(context, chat.username).dp
    val bubbleTransparency = FynxConversationPreferences.chatBubbleTransparency(context, chat.username)
    val bubbleLighting = FynxConversationPreferences.chatBubbleLighting(context, chat.username)
    val bubbleGradient = FynxConversationPreferences.chatBubbleGradient(context, chat.username)
    val clipboardManager = LocalClipboardManager.current
    val conversationScope = rememberCoroutineScope()
    var recipientProfile by remember(chat.username) { mutableStateOf<FynxProfileRemoteClient.Profile?>(null) }
    var remoteProfileLoaded by remember(chat.username) { mutableStateOf(false) }
    val resolvedAvatarUri = if (remoteProfileLoaded) {
        recipientProfile?.profilePhotoMediaId?.trim()?.takeIf { it.isNotBlank() }?.let { "/api/media/$it" }
    } else {
        chat.avatarUri
    }
    val fallbackMessage = remember(chat.lastMessage, resolvedAvatarUri) { chat.lastMessage.takeIf { it.isNotBlank() }?.let { ChatMessage(it, false, id = "initial", delivered = true, read = true, senderName = chat.name, senderUsername = chat.username, senderAvatarUri = resolvedAvatarUri) } }
    var text by remember(chat.username) { mutableStateOf("") }
    var draftLoaded by remember(chat.username) { mutableStateOf(false) }
    var messages by remember(chat.username) { mutableStateOf(emptyList<ChatMessage>()) }
    var messagesLoaded by remember(chat.username) { mutableStateOf(false) }
    LaunchedEffect(chat.username) {
        // Message history and JSON-backed SharedPreferences can grow large. Keep the
        // UI unblocked while loading and never persist the initial empty placeholder
        // before the existing conversation has finished restoring. Do not reload an
        // active conversation when only the recipient's remote avatar resolves.
        messagesLoaded = false
        val localMessages = withContext(Dispatchers.IO) {
            FynxChatStore.load(context, chat.username, fallbackMessage)
        }
        messages = localMessages
        messagesLoaded = true
    }
    LaunchedEffect(chat.username) {
        draftLoaded = false
        val savedDraft = withContext(Dispatchers.IO) { FynxChatDraftStore.load(context, chat.username) }
        if (text.isBlank()) text = savedDraft.orEmpty()
        draftLoaded = true
    }
    LaunchedEffect(chat.username, text, draftLoaded) {
        if (!draftLoaded) return@LaunchedEffect
        delay(450L)
        withContext(Dispatchers.IO) { FynxChatDraftStore.save(context, chat.username, text) }
    }
    var replyToId by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var attachment by remember { mutableStateOf<Uri?>(null) }
    var attachmentType by remember { mutableStateOf<String?>(null) }
    var attachmentMessageType by remember { mutableStateOf<String?>(null) }
    var composerVideoMode by remember { mutableStateOf(false) }
    var showCamera by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var recordingPausedAt by remember { mutableStateOf(0L) }
    var recordingPausedTotalMs by remember { mutableStateOf(0L) }
    var recordingElapsed by remember { mutableLongStateOf(0L) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordingStartedAt by remember { mutableStateOf(0L) }
    var playingVoiceId by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var remoteSearchMessages by remember(chat.username) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var remoteSearchHasMore by remember(chat.username) { mutableStateOf(false) }
    var remoteSearchCursor by remember(chat.username) { mutableStateOf<String?>(null) }
    var remoteSearchLoading by remember(chat.username) { mutableStateOf(false) }
    var remoteSearchError by remember(chat.username) { mutableStateOf<String?>(null) }
    var hasOlderMessages by remember(chat.username) { mutableStateOf(false) }
    var olderMessagesCursor by remember(chat.username) { mutableStateOf<String?>(null) }
    var loadingOlderMessages by remember(chat.username) { mutableStateOf(false) }
    var menuMessageId by remember { mutableStateOf<String?>(null) }
    var showForwardDialog by remember { mutableStateOf(false) }
    var forwardMessageId by remember { mutableStateOf<String?>(null) }
    var forwardUsername by remember { mutableStateOf("") }
    var showGifts by remember { mutableStateOf(false) }
    var showChatMenu by remember { mutableStateOf(false) }
    var showCallMenu by remember { mutableStateOf(false) }
    var showChatSettings by remember { mutableStateOf(false) }
    var showCatchMeUp by remember { mutableStateOf(false) }
    var showConversationMoments by remember { mutableStateOf(false) }
    var chatNotificationsEnabled by remember(chat.username) { mutableStateOf(FynxConversationPreferences.chatNotifications(context, chat.username)) }
    var showEmojiPanel by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var showContactPreview by remember(chat.username, currentAccountKey) { mutableStateOf(false) }
    var pendingContactName by remember(chat.username, currentAccountKey) { mutableStateOf("") }
    var pendingContactPhone by remember(chat.username, currentAccountKey) { mutableStateOf("") }
    var pendingContactUsername by remember(chat.username, currentAccountKey) { mutableStateOf("") }
    var cameraInitialMode by remember { mutableStateOf(CameraMode.PHOTO) }
    var videoNoteMode by remember { mutableStateOf(false) }
    var reactionMessageId by remember { mutableStateOf<String?>(null) }
    var currentUserId by remember { mutableStateOf<String?>(null) }
    var recipientUserId by remember { mutableStateOf<String?>(null) }
    var recipientCreatedAt by remember(chat.username) { mutableStateOf<String?>(null) }
    var isNewConversation by remember(chat.username) { mutableStateOf(false) }
    var isOnline by remember(chat.username) { mutableStateOf(chat.online) }
    var otherIsTyping by remember(chat.username) { mutableStateOf(false) }
    var realtimeState by remember(chat.username) { mutableStateOf(FynxRealtimeClient.State.DISCONNECTED) }
    var networkError by remember(chat.username, currentAccountKey) { mutableStateOf<String?>(null) }
    var sending by remember(chat.username, currentAccountKey) { mutableStateOf(false) }
    var newConversationRelation by remember(chat.username) { mutableStateOf("loading") }
    var newConversationRequestId by remember(chat.username) { mutableStateOf<String?>(null) }
    var relationshipRefresh by remember(chat.username) { mutableIntStateOf(0) }
    var uploadedAttachmentCache by remember(chat.username) { mutableStateOf<Pair<String, FynxProductionMessaging.RemoteMedia>?>(null) }
    var pendingVoiceRetry by remember(chat.username, currentAccountKey) { mutableStateOf<Pair<File, Long>?>(null) }
    var uploadedVoiceCache by remember(chat.username, currentAccountKey) { mutableStateOf<Pair<String, FynxProductionMessaging.RemoteMedia>?>(null) }
    var voiceDraftAccountKey by remember(chat.username) { mutableStateOf(currentAccountKey) }
    val uploadProgress by FynxOfflineSync.uploadProgress.collectAsState()
    var hasPendingOutbox by remember(chat.username) { mutableStateOf(false) }
    var observedPendingDrafts by remember(chat.username) { mutableStateOf<Map<String, String>>(emptyMap()) }
    suspend fun restorePendingOutboxMessages() {
        val normalizedRecipient = chat.username.trim().removePrefix("@").lowercase()
        val restored = withContext(Dispatchers.IO) {
            val stored = FynxChatStore.load(context, chat.username, fallbackMessage)
            val queued = FynxOfflineOutbox.load(context).filter {
                it.recipient.trim().removePrefix("@").equals(normalizedRecipient, ignoreCase = true)
            }
            val pendingBubbles = queued.asSequence()
                .filter { it.sentMessageId.isNullOrBlank() }
                .map { item ->
                    val label = when (item.messageType) {
                        "gif" -> "GIF"
                        "sticker" -> "Sticker"
                        else -> when (item.mediaType) {
                            "image" -> "Photo"
                            "video", "video_note" -> "Video"
                            "audio" -> "Voice message"
                            else -> "Attachment"
                        }
                    }
                    ChatMessage(
                        text = item.text,
                        fromMe = true,
                        id = item.id,
                        timestamp = item.createdAt,
                        delivered = false,
                        read = false,
                        replyToId = item.replyToId,
                        attachmentType = item.mediaType,
                        voiceDurationMs = item.voiceDurationMs,
                        messageType = item.messageType,
                        messagePayload = item.messagePayload + mapOf(
                            "pendingLocalUpload" to "true",
                            "pendingLabel" to label
                        )
                    )
                }
                .toList()
            Triple((stored + pendingBubbles).distinctBy { it.id }.sortedBy { it.timestamp }, queued.isNotEmpty(), queued.associate { it.id to it.text })
        }
        val previousPendingDrafts = observedPendingDrafts
        observedPendingDrafts = restored.third
        val completedPendingTexts = previousPendingDrafts.filterKeys { it !in restored.third.keys }.values
        messages = restored.first
        hasPendingOutbox = restored.second
        if (text.isNotBlank() && completedPendingTexts.any { it == text }) {
            text = ""
            withContext(Dispatchers.IO) { FynxChatDraftStore.clear(context, chat.username) }
        }
    }
    LaunchedEffect(chat.username, currentAccountKey) {
        val recovered = withContext(Dispatchers.IO) {
            FynxVoiceDraftStore.load(context, chat.username, currentAccountKey)
        }
        if (recovered != null && pendingVoiceRetry == null && FynxAuthStore.accountStorageKey(context) == currentAccountKey) {
            voiceDraftAccountKey = currentAccountKey
            pendingVoiceRetry = recovered.file to recovered.durationMs
            networkError = "An interrupted voice recording was recovered. Tap Retry voice message to send it."
        }
    }

    LaunchedEffect(chat.username) {
        val normalizedRecipient = chat.username.trim().removePrefix("@").lowercase()
        restorePendingOutboxMessages()
        FynxOfflineOutbox.updates.collect { updatedRecipient ->
            if (updatedRecipient == normalizedRecipient) restorePendingOutboxMessages()
        }
    }
    var typingSent by remember { mutableStateOf(false) }
    var marketplaceContextAttached by remember { mutableStateOf(false) }
    val replySwipeOffsets = remember { mutableStateMapOf<String, Float>() }
    var pollVoteNotice by remember { mutableStateOf<String?>(null) }
    var mediaPickerPurpose by remember { mutableStateOf<String?>(null) }
    var pollQuestion by remember { mutableStateOf("") }
    var pollOptions by remember { mutableStateOf(listOf("", "")) }
    var showPollDialog by remember { mutableStateOf(false) }
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val purpose = mediaPickerPurpose
        mediaPickerPurpose = null
        if (purpose == "sticker" || purpose == "gif") {
            val uri = uris.first()
            attachment = uri
            attachmentType = if (purpose == "gif") "gif" else "sticker"
            attachmentMessageType = if (purpose == "gif") "gif" else "sticker"
            showEmojiPanel = false
        } else {
            attachment = uris.first()
            attachmentType = context.contentResolver.getType(uris.first())?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
            attachmentMessageType = null
        }
    }
    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val selectedUri = uri ?: return@rememberLauncherForActivityResult
        val mimeType = context.contentResolver.getType(selectedUri)
        if (mimeType.isNullOrBlank() || (!mimeType.startsWith("image/") && !mimeType.startsWith("video/"))) {
            networkError = "Choose a photo or video from Gallery."
            return@rememberLauncherForActivityResult
        }
        attachment = selectedUri
        attachmentType = mimeType
        attachmentMessageType = null
    }
    var stopRecordingAction: (() -> Unit)? = null

    // A transport instance belongs to this conversation, not to mutable identity/avatar
    // state. Those values are resolved below; including them as remember keys used to close
    // and recreate the socket repeatedly while the same LaunchedEffect was still initializing.
    val currentUserIdLatest by rememberUpdatedState(currentUserId)
    val recipientUserIdLatest by rememberUpdatedState(recipientUserId)
    val resolvedAvatarUriLatest by rememberUpdatedState(resolvedAvatarUri)
    val realtimeClient = remember(chat.username) {
        FynxRealtimeClient(
            context = context,
            onMessage = { remote ->
                val myId = currentUserIdLatest ?: return@FynxRealtimeClient
                if (!belongsToDirectConversation(
                    remoteSenderId = remote.senderId,
                    remoteSenderUsername = remote.senderUsername,
                    remoteRecipientId = remote.recipientId,
                    remoteRecipientUsername = remote.recipientUsername,
                    currentUserId = myId,
                    peerUserId = recipientUserIdLatest,
                    peerUsername = chat.username
                )) return@FynxRealtimeClient
                val converted = FynxProductionMessaging.toChatMessage(remote, myId).let { message ->
                    if (message.fromMe) message else message.copy(senderAvatarUri = resolvedAvatarUriLatest)
                }
                isNewConversation = false
                messages = (messages.filterNot { it.id == remote.id } + converted).sortedBy { it.timestamp }
                if (remote.recipientId == myId) {
                    if (FynxConversationPreferences.chatSounds(context, chat.username)) {
                        FynxInChatSound.play(context)
                    }
                    if (FynxConversationPreferences.chatVibration(context, chat.username)) {
                        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            vibrator?.vibrate(VibrationEffect.createOneShot(35L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                        } else {
                            @Suppress("DEPRECATION")
                            vibrator?.vibrate(35L)
                        }
                    }
                    realtimeClient.acknowledgeMessage(remote.id)
                    if (FynxConversationPreferences.chatReadReceipts(context, chat.username)) {
                        conversationScope.launch { FynxProductionMessaging.markRead(context, listOf(remote.id)) }
                    }
                }
            },
            onStateChanged = { state ->
                realtimeState = state
                if (state == FynxRealtimeClient.State.CONNECTED && !currentUserIdLatest.isNullOrBlank()) {
                    conversationScope.launch {
                        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
                        val expectedToken = FynxBackendClient.accessToken(context)
                        FynxProductionMessaging.historyPage(
                            context, chat.username.removePrefix("@"),
                            expectedAccountKey = expectedAccountKey, requestToken = expectedToken
                        ).onSuccess { page ->
                            if (!FynxBackendClient.isRequestSessionCurrent(
                                    expectedAccountKey, FynxAuthStore.accountStorageKey(context),
                                    expectedToken, FynxBackendClient.accessToken(context)
                                )
                            ) return@onSuccess
                            val myId = currentUserIdLatest ?: return@onSuccess
                            val authoritative = page.messages.mapNotNull { remote ->
                                runCatching {
                                    FynxProductionMessaging.toChatMessage(remote, myId).let { message ->
                                        if (message.fromMe) message else message.copy(senderAvatarUri = resolvedAvatarUriLatest)
                                    }
                                }.getOrNull()
                            }.distinctBy { it.id }
                            messages = (messages + authoritative).distinctBy { it.id }.sortedBy { it.timestamp }
                            hasOlderMessages = page.hasMore
                            olderMessagesCursor = page.nextBeforeId
                            networkError = null
                        }.onFailure {
                            networkError = "Messages could not refresh yet. Your saved conversation is still here; check your connection and retry."
                        }
                    }
                }
            },
            onEvent = { event ->
                when (event) {
                    is FynxRealtimeClient.Event.MessageStatus -> {
                        messages = messages.map { message ->
                            if (message.id != event.messageId) message else when (event.status) {
                                FynxRealtimeClient.Status.READ -> message.copy(delivered = true, read = true)
                                FynxRealtimeClient.Status.DELIVERED -> message.copy(delivered = true)
                                FynxRealtimeClient.Status.SENT -> message
                            }
                        }
                    }
                    is FynxRealtimeClient.Event.Typing -> if (event.userId == recipientUserIdLatest) otherIsTyping = event.isTyping
                    is FynxRealtimeClient.Event.Presence -> if (event.userId == recipientUserIdLatest) isOnline = event.online
                }
            }
        )
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) networkError = "Location permission is required to share your location." else showLocationDialog = true
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            networkError = "Microphone permission is needed to record a voice message. Allow it in app settings and try again."
        } else if (!isRecording) {
            val accountKey = FynxAuthStore.accountStorageKey(context)
            if (accountKey.isNullOrBlank()) {
                networkError = "Sign in before recording a voice message."
                return@rememberLauncherForActivityResult
            }
            voiceDraftAccountKey = accountKey
            val file = File(context.filesDir, "fynx_private_voice_" + System.currentTimeMillis() + ".m4a")
            runCatching {
                createCompatibleMediaRecorder(context).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setOutputFile(file.absolutePath)
                    setMaxDuration(120_000)
                    setOnInfoListener { _, what, _ ->
                        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stopRecordingAction?.invoke()
                    }
                    prepare(); start()
                    recorder = this
                    recordingFile = file
                    FynxVoiceDraftStore.save(context, chat.username, file, 0L, accountKey)
                    recordingStartedAt = System.currentTimeMillis()
                    recordingPausedAt = 0L
                    recordingPausedTotalMs = 0L
                    recordingElapsed = 0L
                    isRecordingPaused = false
                    isRecording = true
                }
            }.onFailure { networkError = "Could not start voice recording. Check microphone permission and try again." }
        }
    }

    suspend fun loadPrivateSearchPage(query: String, beforeId: String? = null, append: Boolean = false) {
        val cleanQuery = query.trim().take(100)
        if (cleanQuery.length < 2) return
        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
        val expectedToken = FynxBackendClient.accessToken(context)
        val myId = currentUserId ?: FynxBackendClient.currentUserId(context).getOrNull()
        remoteSearchLoading = true
        remoteSearchError = null
        try {
            FynxProductionMessaging.searchHistoryPage(
                context, chat.username.removePrefix("@"), cleanQuery, beforeId,
                expectedAccountKey = expectedAccountKey, requestToken = expectedToken
            ).onSuccess { page ->
                if (searchQuery.trim() != cleanQuery || !searchOpen) return@onSuccess
                if (!FynxBackendClient.isRequestSessionCurrent(
                        expectedAccountKey, FynxAuthStore.accountStorageKey(context),
                        expectedToken, FynxBackendClient.accessToken(context)
                    )
                ) return@onSuccess
                if (myId.isNullOrBlank()) {
                    remoteSearchError = "Your account could not be verified for message search."
                } else {
                    val found = page.messages.mapNotNull { remote ->
                        runCatching { FynxProductionMessaging.toChatMessage(remote, myId) }.getOrNull()
                    }
                    remoteSearchMessages = if (append) {
                        (found + remoteSearchMessages).distinctBy { it.id }.sortedBy { it.timestamp }
                    } else found.sortedBy { it.timestamp }
                    remoteSearchHasMore = page.hasMore
                    remoteSearchCursor = page.nextBeforeId
                }
            }.onFailure {
                if (searchQuery.trim() == cleanQuery && searchOpen &&
                    FynxBackendClient.isRequestSessionCurrent(
                        expectedAccountKey, FynxAuthStore.accountStorageKey(context),
                        expectedToken, FynxBackendClient.accessToken(context)
                    )
                ) {
                    remoteSearchError = "Message history search is unavailable. Showing only matching messages saved on this device."
                }
            }
        } finally {
            if (searchQuery.trim() == cleanQuery) remoteSearchLoading = false
        }
    }

    // Resolve identity, profile and history exactly once per conversation. Previously
    // this effect was keyed by currentUserId, recipientUserId and resolvedAvatarUri —
    // values that the effect itself mutates — so Compose cancelled and restarted it
    // mid-request, repeatedly recreating the realtime socket and interrupting setup.
    LaunchedEffect(chat.username) {
        val normalizedUsername = chat.username.removePrefix("@").trim()
        if (normalizedUsername.isBlank()) {
            networkError = "This conversation has no valid username."
            return@LaunchedEffect
        }
        try {
            val loadedCurrentUserId = FynxBackendClient.currentUserId(context).getOrNull()
            currentUserId = loadedCurrentUserId

            val searchedUser = FynxSocialClient.searchUsers(context, normalizedUsername)
                .getOrNull()?.firstOrNull { it.username.removePrefix("@").equals(normalizedUsername, true) }
            val loadedRecipientUserId = searchedUser?.id
            recipientUserId = loadedRecipientUserId
            recipientCreatedAt = searchedUser?.createdAt

            val profileResult = FynxProfileRemoteClient.get(context, normalizedUsername)
            profileResult.onSuccess { profile ->
                recipientProfile = profile
                remoteProfileLoaded = true
            }
            val historyAvatarUri = profileResult.getOrNull()
                ?.profilePhotoMediaId?.trim()?.takeIf { it.isNotBlank() }
                ?.let { "/api/media/$it" }
                ?: if (profileResult.isFailure) chat.avatarUri else null

            val historyAccountKey = FynxAuthStore.accountStorageKey(context)
            val historyRequestToken = FynxBackendClient.accessToken(context)
            FynxProductionMessaging.historyPage(
                context, normalizedUsername,
                expectedAccountKey = historyAccountKey, requestToken = historyRequestToken
            ).onSuccess { page ->
                if (!FynxBackendClient.isRequestSessionCurrent(
                        historyAccountKey, FynxAuthStore.accountStorageKey(context),
                        historyRequestToken, FynxBackendClient.accessToken(context)
                    )
                ) return@onSuccess
                val remoteMessages = page.messages
                hasOlderMessages = page.hasMore
                olderMessagesCursor = page.nextBeforeId
                isNewConversation = remoteMessages.isEmpty() && messages.isEmpty()
                if (loadedCurrentUserId != null) {
                    val authoritative = remoteMessages.map { remote ->
                        FynxProductionMessaging.toChatMessage(remote, loadedCurrentUserId).let { message ->
                            if (message.fromMe) message else message.copy(senderAvatarUri = historyAvatarUri)
                        }
                    }
                    messages = (messages + authoritative).distinctBy { it.id }.sortedBy { it.timestamp }
                }
                val unread = remoteMessages
                    .filter { it.recipientId == loadedCurrentUserId && !it.read }
                    .map { it.id }
                if (unread.isNotEmpty() && FynxConversationPreferences.chatReadReceipts(context, chat.username)) {
                    realtimeClient.sendRead(unread)
                    conversationScope.launch { FynxProductionMessaging.markRead(context, unread) }
                }
            }.onFailure {
                isNewConversation = messages.isEmpty()
                networkError = "Messages could not load yet. Check your connection and retry."
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            networkError = "This conversation could not connect yet. Check your connection and try again."
            isNewConversation = false
        }
    }

    LaunchedEffect(chat.username, searchOpen, searchQuery, currentUserId) {
        val query = searchQuery.trim()
        if (!searchOpen || query.length < 2) {
            remoteSearchMessages = emptyList()
            remoteSearchHasMore = false
            remoteSearchCursor = null
            remoteSearchError = null
            remoteSearchLoading = false
            return@LaunchedEffect
        }
        remoteSearchMessages = emptyList()
        remoteSearchHasMore = false
        remoteSearchCursor = null
        remoteSearchError = null
        delay(350L)
        loadPrivateSearchPage(query)
    }

    LaunchedEffect(isNewConversation, chat.username, relationshipRefresh) {
        if (!isNewConversation) return@LaunchedEffect
        newConversationRelation = "loading"
        val friendsResult = FynxSocialClient.friends(context)
        val requestsResult = FynxSocialClient.requests(context)
        val blockedResult = FynxSocialClient.blocked(context)
        if (friendsResult.isSuccess && requestsResult.isSuccess && blockedResult.isSuccess) {
            val target = chat.username.removePrefix("@").trim()
            val friends = friendsResult.getOrNull().orEmpty()
            val requests = requestsResult.getOrNull().orEmpty()
            val blocked = blockedResult.getOrNull().orEmpty()
            val request = requests.firstOrNull { it.username.removePrefix("@").equals(target, true) }
            newConversationRequestId = request?.id
            newConversationRelation = when {
                blocked.any { it.username.removePrefix("@").equals(target, true) } -> "blocked"
                friends.any { it.username.removePrefix("@").equals(target, true) } -> "friends"
                request?.status.equals("incoming", true) -> "incoming"
                request?.status.equals("outgoing", true) -> "outgoing"
                else -> "none"
            }
        } else {
            newConversationRelation = "error"
            networkError = friendsResult.exceptionOrNull()?.message
                ?: requestsResult.exceptionOrNull()?.message
                ?: blockedResult.exceptionOrNull()?.message
                ?: "Connection status could not be loaded."
        }
    }

    // Connect only after identity resolution has completed. This effect is keyed by the
    // resolved IDs, but never changes those IDs itself, so it cannot cancel its own setup.
    LaunchedEffect(chat.username, currentUserId, recipientUserId) {
        if (!currentUserId.isNullOrBlank() && !recipientUserId.isNullOrBlank()) {
            realtimeClient.connect()
        }
    }

    LaunchedEffect(text, recipientUserId) {
        val recipient = recipientUserId ?: return@LaunchedEffect
        if (text.isBlank()) {
            if (typingSent) { realtimeClient.sendTyping(recipient, false); typingSent = false }
            return@LaunchedEffect
        }
        if (!typingSent) { realtimeClient.sendTyping(recipient, true); typingSent = true }
        delay(1800L)
        if (typingSent) { realtimeClient.sendTyping(recipient, false); typingSent = false }
    }

    LaunchedEffect(isRecording, recordingStartedAt) {
        while (isRecording) {
            val now = System.currentTimeMillis()
            val pausedNow = if (isRecordingPaused && recordingPausedAt > 0L) now - recordingPausedAt else 0L
            recordingElapsed = (now - recordingStartedAt - recordingPausedTotalMs - pausedNow).coerceAtLeast(0L).coerceAtMost(120_000L)
            FynxVoiceDraftStore.updateDuration(context, chat.username, recordingFile, recordingElapsed, voiceDraftAccountKey)
            delay(1_000L)
        }
    }

    LaunchedEffect(messagesLoaded, messages) {
        if (!messagesLoaded) return@LaunchedEffect
        // Store.save() parses the previous JSON history and serializes the full
        // conversation; savePreview() also reads message history to compute unread
        // counts. Keep both operations off the UI thread so opening a long chat
        // cannot monopolize Main and trigger an input-dispatch ANR.
        val snapshot = messages
        withContext(Dispatchers.IO) {
            FynxChatStore.save(context, chat.username, snapshot)
            val latest = snapshot.maxByOrNull { it.timestamp }
            if (latest != null) {
                val previewText = when {
                    latest.messageType == "location" -> "Location"
                    latest.messageType == "contact" -> "Shared contact"
                    latest.messageType == "poll" -> "Poll: " + latest.messagePayload["question"].orEmpty()
                    latest.messageType == "sticker" -> "Sticker"
                    latest.messageType == "gif" -> "GIF"
                    latest.messagePayload["pendingLocalUpload"] == "true" -> (latest.messagePayload["pendingLabel"] ?: "Attachment") + " · waiting to send"
                    latest.voiceUri != null -> "Voice message"
                    latest.attachmentUri != null && latest.text.isBlank() -> when (latest.attachmentType) { "video_note" -> "Video note"; "video" -> "Video"; "audio" -> "Voice message"; else -> "Photo" }
                    else -> latest.text
                }
                FynxChatStore.savePreview(context, chat.copy(lastMessage = previewText, time = formatChatTime(latest.timestamp)))
            }
        }
    }

    val activePrivateVoiceRecorder by rememberUpdatedState(recorder)
    val activePrivateVoiceFile by rememberUpdatedState(recordingFile)
    val activePrivateVoicePaused by rememberUpdatedState(isRecordingPaused)
    val activePrivateVoiceElapsed by rememberUpdatedState(recordingElapsed)
    val activePrivateVoiceAccountKey by rememberUpdatedState(voiceDraftAccountKey)
    DisposableEffect(realtimeClient) {
        onDispose {
            if (typingSent) realtimeClient.sendTyping(recipientUserId ?: "", false)
            realtimeClient.close()
            activePrivateVoiceRecorder?.let { activeRecorder ->
                if (activePrivateVoicePaused) runCatching { activeRecorder.resume() }
                runCatching { activeRecorder.stop() }
                runCatching { activeRecorder.release() }
            }
            // Keep a recoverable draft when the user leaves or Android interrupts the screen.
            activePrivateVoiceFile?.let { file ->
                if (file.isFile && file.length() >= 1024L) {
                    FynxVoiceDraftStore.save(context, chat.username, file, activePrivateVoiceElapsed, activePrivateVoiceAccountKey)
                } else {
                    file.delete()
                    FynxVoiceDraftStore.clear(context, chat.username, voiceDraftAccountKey)
                }
            }
        }
    }


    fun startRecording() = microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    fun cancelRecording() {
        recorder?.release()
        recorder = null
        recordingFile?.delete()
        FynxVoiceDraftStore.clear(context, chat.username, voiceDraftAccountKey)
        recordingFile = null
        recordingElapsed = 0L
        recordingStartedAt = 0L
        recordingPausedAt = 0L
        recordingPausedTotalMs = 0L
        isRecordingPaused = false
        isRecording = false
    }
    fun pauseRecording() {
        val r = recorder ?: return
        if (!isRecordingPaused) {
            runCatching { r.pause() }.onSuccess {
                recordingPausedAt = System.currentTimeMillis()
                isRecordingPaused = true
            }.onFailure { networkError = "Voice recording could not be paused. Please try again." }
        }
    }
    fun resumeRecording() {
        val r = recorder ?: return
        if (isRecordingPaused) {
            runCatching { r.resume() }.onSuccess {
                recordingPausedTotalMs += (System.currentTimeMillis() - recordingPausedAt).coerceAtLeast(0L)
                recordingPausedAt = 0L
                isRecordingPaused = false
            }.onFailure { networkError = "Voice recording could not be resumed. Please try again." }
        }
    }
    suspend fun queuePrivateAttachment(
        sourceUri: Uri,
        mimeType: String,
        messageText: String,
        replyId: String?,
        mediaType: String,
        structuredMessageType: String? = null,
        voiceDurationMs: Long = 0L
    ): Boolean {
        val createdAt = System.currentTimeMillis()
        val localId = "offline-$createdAt-${java.util.UUID.randomUUID()}"
        val attachmentMetadata = withContext(Dispatchers.IO) {
            fynxReadAttachmentMetadata(context, sourceUri, mimeType)
        }
        val metadataPayload = attachmentMetadata.toMessagePayload()
        val item = FynxOfflineOutbox.Item(
            id = localId,
            requestId = java.util.UUID.randomUUID().toString(),
            recipient = chat.username.trim().removePrefix("@"),
            text = messageText,
            replyToId = replyId,
            mediaId = null,
            mediaType = mediaType,
            voiceDurationMs = voiceDurationMs,
            createdAt = createdAt,
            messageType = structuredMessageType ?: "text",
            messagePayload = metadataPayload,
            marketplaceListingId = marketplaceListingId
        )
        if (FynxOfflineOutbox.enqueueAttachment(context, item, sourceUri, mimeType) == null) return false
        val label = when (mediaType) {
            "image" -> "Photo"
            "video", "video_note" -> "Video"
            "audio" -> "Voice message"
            else -> "Attachment"
        }
        val pendingMessage = ChatMessage(
            text = messageText,
            fromMe = true,
            id = localId,
            timestamp = createdAt,
            delivered = false,
            read = false,
            replyToId = replyId,
            attachmentType = mediaType,
            voiceDurationMs = voiceDurationMs,
            messageType = structuredMessageType ?: "text",
            messagePayload = metadataPayload + mapOf("pendingLocalUpload" to "true", "pendingLabel" to label)
        )
        val updatedMessages = (messages.filterNot { it.id == localId } + pendingMessage).sortedBy { it.timestamp }
        messages = updatedMessages
        observedPendingDrafts = observedPendingDrafts + (localId to messageText)
        withContext(Dispatchers.IO) { FynxChatStore.save(context, chat.username, updatedMessages) }
        // A failed upload/send leaves the app-owned media copy and stable request ID queued.
        runCatching { FynxOfflineSync.drain(context) }
        messages = withContext(Dispatchers.IO) {
            FynxChatStore.load(context, chat.username, fallbackMessage)
        }
        hasPendingOutbox = withContext(Dispatchers.IO) {
            FynxOfflineOutbox.load(context).any {
                it.recipient.trim().removePrefix("@").equals(chat.username.trim().removePrefix("@"), ignoreCase = true)
            }
        }
        return true
    }

    fun retryPendingOutbox() {
        if (sending) return
        conversationScope.launch {
            sending = true
            networkError = null
            // A terminally failed item is intentionally excluded from automatic
            // reconnect. This explicit user action resets failures for this chat.
            runCatching { FynxOfflineSync.retryFailedForRecipient(context, chat.username) }
            runCatching { FynxOfflineSync.drain(context) }
            restorePendingOutboxMessages()
            if (hasPendingOutbox) networkError = "Some messages are still saved on this device and will retry when the connection returns."
            sending = false
        }
    }

    fun retryVoiceMessage() {
        val pending = pendingVoiceRetry ?: return
        if (sending) return
        val requestAccountKey = FynxAuthStore.accountStorageKey(context)
        val requestToken = FynxBackendClient.accessToken(context)
        conversationScope.launch {
            sending = true
            networkError = null
            val (pendingFile, duration) = pending
            if (!FynxBackendClient.isRequestSessionCurrent(requestAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                networkError = "Your account changed. Sign in to the original account to retry this voice message."
                sending = false
                return@launch
            }
            val uploaded = uploadedVoiceCache?.takeIf { it.first == pendingFile.absolutePath }?.second
                ?.let { Result.success(it) }
                ?: FynxProductionMessaging.uploadMedia(
                    context, Uri.fromFile(pendingFile), "audio/mp4", requestAccountKey, requestToken
                ).onSuccess { media ->
                    if (FynxBackendClient.isRequestSessionCurrent(requestAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                        uploadedVoiceCache = pendingFile.absolutePath to media
                    }
                }
            uploaded
                .onSuccess { media ->
                    FynxProductionMessaging.sendText(
                        context, chat.username.removePrefix("@"), "",
                        mediaId = media.id, mediaType = "audio", voiceDurationMs = duration,
                        expectedAccountKey = requestAccountKey, requestToken = requestToken
                    ).onSuccess { remote ->
                        if (!FynxBackendClient.isRequestSessionCurrent(requestAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) return@onSuccess
                        isNewConversation = false
                        currentUserId?.let { myId -> messages = (messages.filterNot { it.id == remote.id } + FynxProductionMessaging.toChatMessage(remote, myId)).sortedBy { it.timestamp } }
                        pendingFile.delete()
                        FynxVoiceDraftStore.clear(context, chat.username, requestAccountKey)
                        pendingVoiceRetry = null
                        uploadedVoiceCache = null
                    }.onFailure {
                        if (FynxBackendClient.isRequestSessionCurrent(requestAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                            networkError = "Voice message not sent yet. Your recording is saved; tap Retry voice message."
                        }
                    }
                }
                .onFailure {
                    if (FynxBackendClient.isRequestSessionCurrent(requestAccountKey, FynxAuthStore.accountStorageKey(context), requestToken, FynxBackendClient.accessToken(context))) {
                        networkError = "Voice recording could not upload yet. Your recording is saved; tap Retry voice message."
                    }
                }
            sending = false
        }
    }

    fun stopRecording() {
        val r = recorder ?: return
        val file = recordingFile
        val now = System.currentTimeMillis()
        val pausedNow = if (isRecordingPaused && recordingPausedAt > 0L) now - recordingPausedAt else 0L
        val duration = (now - recordingStartedAt - recordingPausedTotalMs - pausedNow).coerceAtMost(120_000L)
        runCatching { if (isRecordingPaused) r.resume() }
        runCatching { r.stop() }
        r.release()
        recorder = null
        isRecordingPaused = false
        isRecording = false
        recordingFile = null
        recordingStartedAt = 0L
        recordingPausedAt = 0L
        recordingPausedTotalMs = 0L
        recordingElapsed = 0L
        if (file != null && file.exists() && file.length() > 0L && duration >= 300L) {
            conversationScope.launch {
                sending = true
                val recordingAccount = voiceDraftAccountKey
                if (recordingAccount.isNullOrBlank() || FynxAuthStore.accountStorageKey(context) != recordingAccount) {
                    FynxVoiceDraftStore.save(context, chat.username, file, duration, recordingAccount)
                    pendingVoiceRetry = null
                    networkError = "Your account changed while recording. Switch back to the original account to recover this voice message."
                    sending = false
                    return@launch
                }
                val queued = queuePrivateAttachment(
                    sourceUri = Uri.fromFile(file),
                    mimeType = "audio/mp4",
                    messageText = "",
                    replyId = null,
                    mediaType = "audio",
                    voiceDurationMs = duration
                )
                if (queued) {
                    FynxVoiceDraftStore.clear(context, chat.username, voiceDraftAccountKey)
                    pendingVoiceRetry = null
                    uploadedVoiceCache = null
                    file.delete()
                    if (hasPendingOutbox) networkError = "Voice message saved on this device and will send when the connection returns."
                } else {
                    // If durable staging itself fails, keep the legacy same-session retry as a fallback.
                    pendingVoiceRetry = file to duration
                    uploadedVoiceCache = null
                    networkError = "Voice recording could not be saved for restart-safe retry. Keep FYNX open and retry."
                }
                sending = false
            }
        } else {
            file?.delete()
            FynxVoiceDraftStore.clear(context, chat.username, voiceDraftAccountKey)
        }
    }
    stopRecordingAction = ::stopRecording

    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (uri == null) return@rememberLauncherForActivityResult
        val expectedAccountKey = currentAccountKey
        val expectedToken = FynxBackendClient.accessToken(context)
        fun contactSessionIsCurrent(): Boolean = FynxBackendClient.isRequestSessionCurrent(
            expectedAccountKey,
            FynxAuthStore.accountStorageKey(context),
            expectedToken,
            FynxBackendClient.accessToken(context)
        )
        conversationScope.launch {
            if (!contactSessionIsCurrent()) return@launch
            sending = true
            try {
                val contact = withContext(Dispatchers.IO) {
                    var displayName = "Contact"
                    var phone = ""
                    context.contentResolver.query(
                        uri,
                        arrayOf(
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                        ),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            displayName = cursor.getString(0)?.trim().orEmpty().ifBlank { "Contact" }
                            phone = cursor.getString(1)?.trim().orEmpty()
                        }
                    }
                    displayName to phone
                }
                if (!contactSessionIsCurrent()) return@launch
                val (displayName, phone) = contact
                require(phone.isNotBlank()) { "No phone number" }
                val normalized = FynxPeopleDiscovery.normalizePhone(phone)
                val matchedUsername = FynxSocialClient.searchUsers(context, normalized, phoneSearch = true)
                    .getOrNull()?.firstOrNull()?.username.orEmpty()
                if (!contactSessionIsCurrent()) return@launch
                pendingContactName = displayName
                pendingContactPhone = phone
                pendingContactUsername = matchedUsername
                showContactPreview = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (contactSessionIsCurrent()) {
                    networkError = "Contact could not be selected. Check that it has a phone number and try again."
                }
            } finally {
                if (contactSessionIsCurrent()) sending = false
            }
        }
    }

    fun submitComposer() {
        val value = text.trim()
        if (value.isBlank() && attachment == null || sending) return
        if (editingId == null && attachment == null && observedPendingDrafts.values.any { it == value }) {
            networkError = "This message is already queued and will retry automatically."
            return
        }
        sending = true
        conversationScope.launch {
            if (editingId != null) {
                FynxProductionMessaging.editMessage(context, editingId!!, value)
                    .onSuccess { remote ->
                        currentUserId?.let { myId ->
                            messages = messages.map { existing ->
                                if (existing.id == remote.id) FynxProductionMessaging.toChatMessage(remote, myId) else existing
                            }
                        }
                        text = ""
                        editingId = null
                        replyToId = null
                    }
                    .onFailure { networkError = "Message could not be edited yet. Please try again." }
            } else {
                val selectedAttachment = attachment
                val selectedMessageType = attachmentMessageType
                if (selectedAttachment != null) {
                    val selectedType = when {
                        attachmentType == "video_note" -> "video_note"
                        attachmentType?.startsWith("image/") == true -> "image"
                        attachmentType?.startsWith("video/") == true -> "video"
                        attachmentType?.startsWith("audio/") == true -> "audio"
                        attachmentType == "sticker" || attachmentType == "gif" -> "image"
                        attachmentType == null -> "image"
                        else -> "document"
                    }
                    val mimeType = attachmentType?.takeIf { it.contains("/") }
                        ?: context.contentResolver.getType(selectedAttachment)
                        ?: if (selectedMessageType == "gif") "image/gif" else "image/png"
                    val queued = queuePrivateAttachment(
                        sourceUri = selectedAttachment,
                        mimeType = mimeType,
                        messageText = value,
                        replyId = replyToId,
                        mediaType = selectedType,
                        structuredMessageType = selectedMessageType
                    )
                    if (queued) {
                        isNewConversation = false
                        // Keep the composer text/draft until the outbox confirms delivery.
                        // restorePendingOutboxMessages() clears it when this queued item is acknowledged.
                        editingId = null
                        replyToId = null
                        attachment = null
                        attachmentType = null
                        attachmentMessageType = null
                        uploadedAttachmentCache = null
                        composerVideoMode = false
                        networkError = if (hasPendingOutbox) "Attachment saved on this device and will send when the connection returns." else null
                    } else {
                        networkError = "Attachment could not be saved for retry. Keep it selected and try again."
                    }
                } else {
                    val sendRequestId = java.util.UUID.randomUUID().toString()
                    FynxProductionMessaging.sendText(
                        context = context,
                        recipientUsername = chat.username.removePrefix("@"),
                        text = value,
                        replyToId = replyToId,
                        requestId = sendRequestId,
                        // Let this composer own offline enqueueing so the draft
                        // remains visible until the outbox confirms acceptance.
                        allowOfflineQueue = false
                    )
                        .onSuccess { remote ->
                            currentUserId?.let { myId ->
                                val accepted = FynxProductionMessaging.toChatMessage(remote, myId)
                                messages = (messages.filterNot { it.id == remote.id || it.id == accepted.id } + accepted).sortedBy { it.timestamp }
                                withContext(Dispatchers.IO) { FynxChatStore.save(context, chat.username, messages) }
                            }
                            if (!marketplaceContextAttached && !marketplaceListingId.isNullOrBlank()) {
                                FynxR6GIntegrationClient.attachListingToMessage(context, remote.id, marketplaceListingId)
                                    .onSuccess { marketplaceContextAttached = true }
                                    .onFailure { networkError = "The listing could not be attached to this message. Please try again." }
                            }
                            if (text == value) {
                                text = ""
                                withContext(Dispatchers.IO) { FynxChatDraftStore.clear(context, chat.username) }
                            }
                            editingId = null
                            replyToId = null
                            composerVideoMode = false
                        }
                        .onFailure { error ->
                            if (FynxProductionMessaging.canQueueOffline(error)) {
                                val createdAt = System.currentTimeMillis()
                                val localId = "offline-$createdAt-${java.util.UUID.randomUUID()}"
                                val accountKey = FynxAuthStore.accountStorageKey(context)
                                val queued = FynxOfflineOutbox.enqueue(
                                    context,
                                    FynxOfflineOutbox.Item(
                                        id = localId,
                                        requestId = sendRequestId,
                                        recipient = chat.username.trim().removePrefix("@"),
                                        text = value,
                                        replyToId = replyToId,
                                        mediaId = null,
                                        mediaType = null,
                                        voiceDurationMs = 0L,
                                        createdAt = createdAt,
                                        marketplaceListingId = marketplaceListingId
                                    ),
                                    expectedAccountKey = accountKey
                                )
                                if (queued) {
                                    val pending = ChatMessage(
                                        text = value,
                                        fromMe = true,
                                        id = localId,
                                        timestamp = createdAt,
                                        delivered = false,
                                        read = false,
                                        replyToId = replyToId
                                    )
                                    messages = (messages.filterNot { it.id == localId } + pending).sortedBy { it.timestamp }
                                    observedPendingDrafts = observedPendingDrafts + (localId to value)
                                    withContext(Dispatchers.IO) { FynxChatStore.save(context, chat.username, messages) }
                                    hasPendingOutbox = true
                                    networkError = "Message saved on this device. It will send automatically when the connection returns."
                                    runCatching { FynxOfflineSync.drain(context) }
                                    restorePendingOutboxMessages()
                                } else {
                                    networkError = "Message could not be saved for retry. Keep it in the composer and try again."
                                }
                            } else {
                                networkError = "Message not sent. Check the details and try again."
                            }
                        }
                }
            }
            sending = false
        }
    }

    val localSearchMatches = if (searchQuery.isBlank()) emptyList() else messages.filter {
        it.text.contains(searchQuery.trim(), ignoreCase = true)
    }
    val visibleMessages = when {
        searchQuery.isBlank() -> messages
        searchQuery.trim().length < 2 -> emptyList()
        remoteSearchError != null -> localSearchMatches
        else -> remoteSearchMessages
    }
    val pinnedMessage = messages.lastOrNull { it.pinned }
    val messageListState = externalMessageListState ?: rememberLazyListState()
    var unreadIncomingCount by remember(chat.username) { mutableIntStateOf(0) }
    var observedMessageIds by remember(chat.username) { mutableStateOf<Set<String>>(emptySet()) }
    var observedMessages by remember(chat.username) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    val initialPositionHandledState = externalInitialPositionHandled ?: remember(chat.username) { mutableStateOf(false) }
    var initialMessagePositionHandled by initialPositionHandledState
    val isNearLatestMessage by remember {
        derivedStateOf {
            val total = messageListState.layoutInfo.totalItemsCount
            val lastVisible = messageListState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
            total == 0 || lastVisible >= total - 2
        }
    }

    LaunchedEffect(messages, messagesLoaded, searchQuery, visibleMessages) {
        if (!messagesLoaded) return@LaunchedEffect

        val currentIds = messages.mapTo(mutableSetOf()) { it.id }
        val newlyObserved = messages.filter { it.id !in observedMessageIds }
        val previousLatestTimestamp = observedMessages.maxOfOrNull { it.timestamp } ?: Long.MIN_VALUE
        val acknowledgementReplacements = newlyObserved.mapNotNull { candidate ->
            findFynxAcknowledgedPendingMessageId(observedMessages, candidate, currentIds)
        }.toSet()
        val liveArrivals = if (observedMessageIds.isEmpty()) {
            emptyList()
        } else {
            newlyObserved.filter {
                it.id !in acknowledgementReplacements && it.timestamp > previousLatestTimestamp
            }
        }
        observedMessageIds = currentIds
        observedMessages = messages

        delay(60L)
        if (searchQuery.isNotBlank()) {
            unreadIncomingCount += liveArrivals.count { !it.fromMe }
            if (visibleMessages.isNotEmpty()) messageListState.scrollToItem(0)
            return@LaunchedEffect
        }

        if (!initialMessagePositionHandled) {
            if (visibleMessages.isNotEmpty()) {
                val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
                if (lastIndex >= 0) messageListState.scrollToItem(lastIndex)
                initialMessagePositionHandled = true
            }
            return@LaunchedEffect
        }

        if (liveArrivals.isEmpty()) return@LaunchedEffect

        val totalItems = messageListState.layoutInfo.totalItemsCount
        val lastVisible = messageListState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
        val nearLatestBeforeAppend = totalItems == 0 || lastVisible >= totalItems - liveArrivals.size - 2
        var shouldFollowLatest = false

        liveArrivals.sortedBy { it.timestamp }.forEach { arrival ->
            val mutation = if (arrival.fromMe) {
                FynxConversationListMutation.OUTGOING_MESSAGE
            } else {
                FynxConversationListMutation.INCOMING_MESSAGE
            }
            val decision = decideFynxConversationScroll(
                mutation = mutation,
                isNearBottom = nearLatestBeforeAppend,
                hasRestoredReadingPosition = true,
                isSearchActive = false
            )
            unreadIncomingCount += decision.unreadMessageDelta
            if (decision.clearUnreadCount) unreadIncomingCount = 0
            if (decision.action == FynxConversationScrollAction.FOLLOW_LATEST) {
                shouldFollowLatest = true
            }
        }

        if (shouldFollowLatest) {
            val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) messageListState.animateScrollToItem(lastIndex)
        }
    }

    LaunchedEffect(isNearLatestMessage, searchQuery) {
        if (shouldClearFynxUnreadCount(isNearLatestMessage, searchQuery.isNotBlank())) {
            unreadIncomingCount = 0
        }
    }

    if (showChatSettings) {
        FynxChatSettingsPanel(chatUsername = chat.username, onBack = { chatNotificationsEnabled = FynxConversationPreferences.chatNotifications(context, chat.username); showChatSettings = false }, onClearHistory = { messages = emptyList() })
        return
    }

    FynxChatWallpaperBackground(
        modifier = Modifier.fillMaxSize(),
        wallpaperOverride = if (FynxConversationPreferences.chatNightMode(context, chat.username) && FynxConversationPreferences.chatWallpaper(context, chat.username) == FynxGlassThemeId.LIGHT.label) FynxGlassThemeId.AURORA.label else FynxConversationPreferences.chatWallpaper(context, chat.username), settingsKey = chat.username
    ) {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                 .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(60.dp).clip(RoundedCornerShape(28.dp))
                    .background(glassPalette.backgroundMid.copy(alpha = 0.78f))
                    .border(1.dp, glassPalette.bubbleRim.copy(alpha = 0.42f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.ArrowBack, "Back", tint = glassPalette.messageText, modifier = Modifier.size(24.dp))
                }
                IconButton(onClick = { onOpenProfile(chat.username) }, modifier = Modifier.size(48.dp)) {
                    FynxRemoteProfileAvatar(mediaId = resolvedAvatarUri?.substringAfterLast("/api/media/")?.takeIf { it != resolvedAvatarUri }, contentDescription = chat.name, modifier = Modifier.size(48.dp), ownerUsername = chat.username)
                }
                Column(Modifier.weight(1f).padding(start = 4.dp).padding(end = 2.dp)) {
                    Text(
                        chat.name,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${chat.name}'s profile") {
                            onOpenProfile(chat.username)
                        }.padding(vertical = 3.dp),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        color = when (FynxConversationPreferences.chatNameColor(context, chat.username)) {
                            "Violet" -> Color(0xFF8B5CF6)
                            "Emerald" -> Color(0xFF059669)
                            "Coral" -> Color(0xFFEF647A)
                            "Gold" -> Color(0xFFD69A20)
                            "Auto" -> glassPalette.messageText
                            else -> Color(0xFF2695D6)
                        },
                        maxLines = 1
                    )
                    Text(
                        when { otherIsTyping -> "typing…"; isOnline -> "online"; else -> "last seen recently" },
                        style = MaterialTheme.typography.bodySmall,
                        color = glassPalette.messageMuted,
                        maxLines = 1
                    )
                }
                Box {
                    IconButton(onClick = { showCallMenu = true }, modifier = Modifier.size(48.dp).semantics(mergeDescendants = true) { contentDescription = "Call options" }) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = glassPalette.messageText, modifier = Modifier.size(23.dp))
                    }
                    DropdownMenu(expanded = showCallMenu, onDismissRequest = { showCallMenu = false },
                        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xF012161F)).border(1.dp, Color(0xAA007FFF), RoundedCornerShape(18.dp))) {
                        DropdownMenuItem(text = { Text("Voice call", color = glassPalette.messageText) }, onClick = { showCallMenu = false; onVoiceCall() },
                            leadingIcon = { Icon(Icons.Default.Call, null, tint = Color(0xFF58A6FF)) })
                        DropdownMenuItem(text = { Text("Video call", color = glassPalette.messageText) }, onClick = { showCallMenu = false; onVideoCall() },
                            leadingIcon = { Icon(Icons.Default.Videocam, null, tint = Color(0xFF58A6FF)) })
                    }
                }
                Box {
                    IconButton(
                        onClick = { showChatMenu = true },
                        modifier = Modifier.size(48.dp).semantics(mergeDescendants = true) {
                            contentDescription = "More"
                        }
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = null, tint = glassPalette.messageText, modifier = Modifier.size(23.dp))
                    }
                    DropdownMenu(expanded = showChatMenu, onDismissRequest = { showChatMenu = false }) {
                        DropdownMenuItem(text = { Text("Catch Me Up") }, onClick = { showChatMenu = false; showCatchMeUp = true }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                        DropdownMenuItem(text = { Text("Conversation Moments") }, onClick = { showChatMenu = false; showConversationMoments = true }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                        DropdownMenuItem(text = { Text("Chat settings") }, onClick = { showChatMenu = false; showChatSettings = true }, leadingIcon = { Icon(Icons.Default.Settings, null) })
                        DropdownMenuItem(text = { Text(if (chatNotificationsEnabled) "Mute notifications" else "Turn on notifications") }, onClick = { chatNotificationsEnabled = !chatNotificationsEnabled; FynxConversationPreferences.setChatNotifications(context, chat.username, chatNotificationsEnabled); showChatMenu = false }, leadingIcon = { Icon(Icons.Default.Notifications, null) })
                        DropdownMenuItem(text = { Text(if (searchOpen) "Close search" else "Search messages") }, onClick = { showChatMenu = false; searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" }, leadingIcon = { Icon(if (searchOpen) Icons.Default.Close else Icons.Default.Search, null) })
                        DropdownMenuItem(text = { Text("Send gift") }, onClick = { showChatMenu = false; showGifts = true }, leadingIcon = { Icon(Icons.Default.CardGiftcard, null) })
                    }
                }
            }
        }

        if (isNewConversation) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                color = glassPalette.backgroundMid.copy(alpha = 0.92f),
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 0.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (newConversationRelation) {
                        "loading" -> {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Checking connection…", color = glassPalette.doodleSecondary)
                        }
                        "friends" -> Text("You are already friends", color = glassPalette.doodleSecondary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        "error" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Connection status unavailable.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { relationshipRefresh++ }) { Text("Retry") }
                        }
                        else -> TextButton(
                            enabled = !sending,
                            onClick = {
                                conversationScope.launch {
                                    sending = true
                                    val relationBeforeAction = newConversationRelation
                                    val requestId = newConversationRequestId
                                    val action = when (relationBeforeAction) {
                                        "incoming" -> requestId?.let { FynxSocialClient.acceptRequest(context, it) }
                                            ?: Result.failure<Unit>(IllegalStateException("Friend request is no longer available."))
                                        "outgoing" -> requestId?.let { FynxSocialClient.cancelRequest(context, it) }
                                            ?: Result.failure<Unit>(IllegalStateException("Friend request is no longer available."))
                                        "blocked" -> FynxSocialClient.unblock(context, chat.username.removePrefix("@"))
                                        else -> FynxSocialClient.sendRequest(context, chat.username.removePrefix("@"))
                                    }
                                    action.onSuccess {
                                        networkError = when (relationBeforeAction) {
                                            "incoming" -> "Friend request accepted."
                                            "outgoing" -> "Friend request cancelled."
                                            "blocked" -> "User unblocked."
                                            else -> "Friend request sent."
                                        }
                                        newConversationRelation = "loading"
                                        relationshipRefresh++
                                    }.onFailure { networkError = "Friend action could not be completed. Please try again." }
                                    sending = false
                                }
                            }
                        ) {
                            Text(when (newConversationRelation) {
                                "incoming" -> "Accept request"
                                "outgoing" -> "Cancel request"
                                "blocked" -> "Unblock user"
                                else -> "Add friend"
                            }, color = glassPalette.doodleSecondary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (newConversationRelation != "blocked" && newConversationRelation != "friends" && newConversationRelation != "error" && newConversationRelation != "loading") {
                        TextButton(
                            enabled = !sending,
                            onClick = {
                                conversationScope.launch {
                                    sending = true
                                    FynxSocialClient.block(context, chat.username.removePrefix("@"))
                                        .onSuccess { networkError = "User blocked."; onBack() }
                                        .onFailure { networkError = "This user could not be blocked yet. Please try again." }
                                    sending = false
                                }
                            }
                        ) { Text("Block User", color = MaterialTheme.colorScheme.error, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                    }
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, "Close", tint = glassPalette.messageMuted)
                    }
                }
            }
        }

        if (searchOpen) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it.take(100) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                placeholder = { Text("Search all messages…") }
            )
            when {
                searchQuery.trim().length == 1 -> Text(
                    "Enter at least 2 characters to search message history.",
                    style = MaterialTheme.typography.labelSmall,
                    color = glassPalette.messageMuted,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
                searchQuery.trim().length >= 2 && remoteSearchLoading -> Text(
                    "Searching message history…",
                    style = MaterialTheme.typography.labelSmall,
                    color = glassPalette.messageMuted,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
                searchQuery.trim().length >= 2 && remoteSearchError != null -> Text(
                    "Offline search: ${localSearchMatches.size} matching messages saved on this device.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
                searchQuery.trim().length >= 2 -> Text(
                    "${remoteSearchMessages.size} matches loaded",
                    style = MaterialTheme.typography.labelSmall,
                    color = glassPalette.messageMuted,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )
            }
        }
        pinnedMessage?.let { pinned ->
            Surface(onClick = { searchQuery = ""; val index = messages.indexOfFirst { it.id == pinned.id }; if (index >= 0) conversationScope.launch { messageListState.animateScrollToItem(index) } }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = glassPalette.backgroundMid.copy(alpha = 0.96f), contentColor = glassPalette.messageText, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PushPin, "Pinned message", tint = glassPalette.doodleSecondary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) { Text("Pinned message", style = MaterialTheme.typography.labelMedium, color = glassPalette.doodleSecondary); Text(pinned.text.ifBlank { "Media message" }, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = glassPalette.messageText) }
                    Icon(Icons.Default.ChevronRight, "Open pinned message", tint = glassPalette.messageMuted)
                }
            }
        }
        networkError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) }
        if (hasPendingOutbox) {
            TextButton(
                enabled = !sending,
                onClick = { retryPendingOutbox() },
                modifier = Modifier.padding(horizontal = 12.dp)
            ) { Text(if (sending) "Retrying pending messages…" else "Retry pending messages") }
        }
        if (pendingVoiceRetry != null) {
            TextButton(
                enabled = !sending,
                onClick = { retryVoiceMessage() },
                modifier = Modifier.padding(horizontal = 12.dp)
            ) { Text(if (sending) "Sending voice message…" else "Retry voice message") }
        }

        LazyColumn(state = messageListState, modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (hasOlderMessages && searchQuery.isBlank()) {
                item(key = "load_older_private_messages") {
                    TextButton(
                        enabled = !loadingOlderMessages,
                        onClick = {
                            val cursor = olderMessagesCursor ?: return@TextButton
                            conversationScope.launch {
                                val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
                                val expectedToken = FynxBackendClient.accessToken(context)
                                loadingOlderMessages = true
                                try {
                                    FynxProductionMessaging.historyPage(
                                        context, chat.username.removePrefix("@"), cursor,
                                        expectedAccountKey = expectedAccountKey, requestToken = expectedToken
                                    ).onSuccess { page ->
                                        if (!FynxBackendClient.isRequestSessionCurrent(
                                                expectedAccountKey, FynxAuthStore.accountStorageKey(context),
                                                expectedToken, FynxBackendClient.accessToken(context)
                                            )
                                        ) return@onSuccess
                                        val myId = currentUserId ?: return@onSuccess
                                        val older = page.messages.mapNotNull { remote ->
                                            runCatching { FynxProductionMessaging.toChatMessage(remote, myId) }.getOrNull()
                                        }
                                        messages = (older + messages).distinctBy { it.id }.sortedBy { it.timestamp }
                                        hasOlderMessages = page.hasMore
                                        olderMessagesCursor = page.nextBeforeId
                                    }.onFailure {
                                        networkError = "Older messages could not be loaded. Please retry."
                                    }
                                } finally {
                                    loadingOlderMessages = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (loadingOlderMessages) "Loading older messages…" else "Load older messages") }
                }
            }
            if (searchQuery.trim().length >= 2 && remoteSearchHasMore && remoteSearchError == null) {
                item(key = "load_more_private_search_results") {
                    TextButton(
                        enabled = !remoteSearchLoading,
                        onClick = {
                            val cursor = remoteSearchCursor ?: return@TextButton
                            conversationScope.launch { loadPrivateSearchPage(searchQuery.trim(), cursor, append = true) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (remoteSearchLoading) "Loading matches…" else "Load more matches") }
                }
            }
            if (visibleMessages.isEmpty() && searchQuery.isNotBlank()) {
                item(key = "fynx-private-search-empty") {
                    Text(
                        when {
                            searchQuery.trim().length < 2 -> "Enter at least two characters to search message history."
                            remoteSearchLoading -> "Searching all messages…"
                            remoteSearchError != null && localSearchMatches.isEmpty() -> "No matching messages are available in messages saved on this device while offline."
                            remoteSearchError != null -> "Showing matching messages saved on this device only."
                            else -> "No matching messages found in this conversation."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = glassPalette.messageMuted,
                        modifier = Modifier.fillMaxWidth().padding(24.dp)
                    )
                }
            }
            if (isNewConversation && searchQuery.isBlank()) {
                item(key = "fynx_first_contact_intro") {
                    FynxFirstContactIntro(glassPalette, recipientProfile, recipientCreatedAt, chat.name, chat.username, chat.avatarUri)
                }
            }
            if (visibleMessages.isEmpty() && searchQuery.isBlank()) {
                item(key = "fynx-empty-chat") {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f), contentColor = MaterialTheme.colorScheme.onSurfaceVariant, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 340.dp)) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                FynxAvatar(chat.name, resolvedAvatarUri, Modifier.size(64.dp), ownerUsername = chat.username)
                                Spacer(Modifier.height(14.dp))
                                Text("No messages here yet…", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.height(5.dp))
                                Text("Start the conversation with " + chat.name + ".", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else {
                items(visibleMessages, key = { it.id }) { message ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromMe) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
                        Box {
                            val mediaOnly = message.attachmentUri != null && message.text.isBlank() && message.attachmentType in setOf("image", "video", "video_note")
                            val bubbleShape = RoundedCornerShape(messageCornerRadius)
                            val bubbleBrush = fynxGlassMessageBubbleBrush(glassPalette, message.fromMe, bubbleTransparency, bubbleGradient)
                            Surface(
                                color = Color.Transparent,
                                contentColor = glassPalette.messageText,
                                shape = if (mediaOnly) RoundedCornerShape(0.dp) else bubbleShape,
                                border = if (mediaOnly) null else BorderStroke(0.7.dp, glassPalette.bubbleRim.copy(alpha = (bubbleLighting * bubbleTransparency).coerceIn(0f, 1f))),
                                tonalElevation = 0.dp,
                                modifier = Modifier
                                    .widthIn(max = messageBubbleMaxWidth)
                                    .offset { IntOffset((replySwipeOffsets[message.id] ?: 0f).roundToInt(), 0) }
                                    .then(if (mediaOnly) Modifier else Modifier.background(bubbleBrush, bubbleShape))
                                    .pointerInput(message.id) {
                                        detectHorizontalDragGestures(
                                            onHorizontalDrag = { change, dragAmount ->
                                                if (dragAmount > 0f) {
                                                    val next = ((replySwipeOffsets[message.id] ?: 0f) + dragAmount).coerceAtMost(88f)
                                                    replySwipeOffsets[message.id] = next
                                                    change.consume()
                                                }
                                            },
                                            onDragEnd = {
                                                if ((replySwipeOffsets[message.id] ?: 0f) >= 64f) {
                                                    replyToId = message.id
                                                }
                                                replySwipeOffsets[message.id] = 0f
                                            },
                                            onDragCancel = { replySwipeOffsets[message.id] = 0f }
                                        )
                                    }
                                    .combinedClickable(onClick = { /* Media and structured-message controls own their tap actions. */ }, onLongClick = { menuMessageId = message.id })
                            ) {
                            Column(Modifier.padding(horizontal = if (mediaOnly) 0.dp else messageHorizontalPadding, vertical = if (mediaOnly) 0.dp else messageVerticalPadding)) {
                                if (message.pinned) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                                        Icon(Icons.Default.PushPin, contentDescription = "Pinned", tint = if (message.fromMe) glassPalette.messageText.copy(alpha = 0.9f) else glassPalette.doodleSecondary, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Pinned", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted)
                                    }
                                }
                                if (message.replyToId != null) {
                                    val replied = messages.firstOrNull { it.id == message.replyToId }
                                    Column(
                                        Modifier
                                            .padding(bottom = 5.dp)
                                            .background(glassPalette.backgroundMid.copy(alpha = 0.32f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            replied?.senderName?.takeIf { it.isNotBlank() }
                                                ?: replied?.senderUsername?.takeIf { it.isNotBlank() }?.let { "@$it" }
                                                ?: "Original message",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1
                                        )
                                        Text(
                                            replied?.text?.takeIf { it.isNotBlank() }
                                                ?: when (replied?.attachmentType) {
                                                    "image" -> "Photo"
                                                    "video", "video_note" -> "Video"
                                                    "audio" -> "Voice message"
                                                    "document" -> "Document"
                                                    else -> "Original message"
                                                },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = glassPalette.messageMuted,
                                            maxLines = 2
                                        )
                                    }
                                }
                                if (message.voiceUri != null) {
                                    FynxRemoteAudio(
                                        mediaUrl = message.voiceUri,
                                        modifier = Modifier.widthIn(max = voiceNoteMaxWidth),
                                        maxDurationMs = message.voiceDurationMs.takeIf { it > 0L }
                                    )
                                } else {
                                    if (message.messageType == "sticker" && message.messagePayload["provider"] == "giphy" && message.messagePayload["mediaKind"] == "sticker") {
                                        Box(Modifier.fillMaxWidth().padding(vertical = 5.dp), contentAlignment = if (message.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
                                            val stickerId = message.messagePayload["giphyId"].orEmpty()
                                            if (stickerId.matches(Regex("^[A-Za-z0-9_-]{1,80}$"))) FynxRemoteMedia("/api/stickers/media/$stickerId", "gif", Modifier.sizeIn(maxWidth = 220.dp, maxHeight = 220.dp), autoPlay = true, allowImagePreview = false, allowVideoPreview = false)
                                        }
                                    } else if (message.messageType == "sticker" && message.messagePayload["emoji"].orEmpty().isNotBlank()) {
                                        Box(
                                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                            contentAlignment = if (message.fromMe) Alignment.CenterEnd else Alignment.CenterStart
                                        ) {
                                            Text(
                                                message.messagePayload["emoji"].orEmpty(),
                                                fontSize = 68.sp,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    } else if (message.messageType == "location") {
                                        val lat = message.messagePayload["latitude"] ?: ""
                                        val lon = message.messagePayload["longitude"] ?: ""
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(12.dp)) {
                                                Icon(Icons.Default.LocationOn, "Location", tint = MaterialTheme.colorScheme.primary)
                                                Text("Location", style = MaterialTheme.typography.titleSmall)
                                                Text("Latitude: " + lat, style = MaterialTheme.typography.bodySmall)
                                                Text("Longitude: " + lon, style = MaterialTheme.typography.bodySmall)
                                                TextButton(onClick = {
                                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$lat,$lon"))) }
                                                        .onFailure { networkError = "Map could not be opened." }
                                                }) { Text("Open map") }
                                            }
                                        }
                                    } else if (message.messageType == "contact") {
                                        val contactName = message.messagePayload["displayName"].orEmpty().ifBlank { "FYNX contact" }
                                        val contactPhone = message.messagePayload["phone"].orEmpty()
                                        val contactUsername = message.messagePayload["username"].orEmpty().removePrefix("@").trim()
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(Icons.Default.ContactPage, "Contact", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                                                    Spacer(Modifier.width(10.dp))
                                                    Column(Modifier.weight(1f)) {
                                                        Text(contactName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                                        if (contactPhone.isNotBlank()) Text(contactPhone, style = MaterialTheme.typography.bodySmall)
                                                        if (contactUsername.isNotBlank()) Text("@$contactUsername", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                }
                                                FynxSharedContactActions(
                                                    displayName = contactName,
                                                    phone = contactPhone,
                                                    username = contactUsername,
                                                    onOpenProfile = onOpenProfile,
                                                    onError = { networkError = it }
                                                )
                                            }
                                        }
                                    } else if (message.messageType == "poll") {
                                        val options = message.messagePayload["options"].orEmpty().split("\u001F").filter { it.isNotBlank() }
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.Poll, "Poll", tint = MaterialTheme.colorScheme.primary)
                                                Text(message.messagePayload["question"].orEmpty(), style = MaterialTheme.typography.titleSmall)
                                                options.forEachIndexed { optionIndex, option ->
                                                    OutlinedButton(enabled = !message.id.startsWith("offline-"), onClick = {
                                                        conversationScope.launch {
                                                            FynxProductionMessaging.votePoll(context, message.id, optionIndex)
                                                                .onSuccess { pollVoteNotice = "Vote recorded" }
                                                                .onFailure { pollVoteNotice = "Your vote could not be saved yet. Please try again." }
                                                        }
                                                    }, modifier = Modifier.fillMaxWidth()) { Text(option) }
                                                }
                                            }
                                        }
                                    } else if (message.messagePayload["pendingLocalUpload"] == "true") {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(
                                                    message.messagePayload["attachmentFileName"] ?: (message.messagePayload["pendingLabel"] ?: "Attachment") + " · waiting to send",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                                uploadProgress[message.id]?.let { progress ->
                                                    Text("Uploading " + (progress * 100).toInt() + "%", style = MaterialTheme.typography.labelSmall)
                                                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                                }
                                            }
                                        }
                                    } else if (message.mediaId != null && message.attachmentUri == null) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                (when (message.messageType) {
                                                    "gif" -> "GIF"
                                                    "sticker" -> "Sticker"
                                                    else -> message.attachmentType?.replaceFirstChar { it.uppercase() } ?: "Attachment"
                                                }) + if (message.id.startsWith("offline-")) " · waiting to send" else " · media unavailable",
                                                modifier = Modifier.padding(12.dp),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else if (message.attachmentUri != null) {
                                        if (message.attachmentType == "video_note") {
                                            Box(
                                                Modifier
                                                    .size(170.dp)
                                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                            ) {
                                                FynxRemoteMedia(
                                                    message.attachmentUri,
                                                    "video",
                                                    Modifier.fillMaxSize(),
                                                    rounded = false,
                                                    loopVideo = true,
                                                    autoPlay = false,
                                                    allowImagePreview = true,
                                                    allowVideoPreview = true,
                                                    autoSaveToGallery = FynxConversationPreferences.chatSaveGallery(context, chat.username) && !message.fromMe
                                                )
                                            }
                                        } else if (message.attachmentType == "document") {
                                            FynxRemoteDocument(
                                                message.attachmentUri,
                                                Modifier.padding(bottom = if (message.text.isBlank()) 0.dp else 5.dp),
                                                displayName = message.messagePayload["attachmentFileName"],
                                                mimeTypeHint = message.messagePayload["attachmentMimeType"],
                                                byteSizeHint = message.messagePayload["attachmentByteSize"]?.toLongOrNull()
                                            )
                                        } else {
                                            FynxRemoteMedia(mediaUrl = message.attachmentUri, type = if (message.messageType == "gif") "gif" else (message.attachmentType ?: "image"), modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(bottom = if (message.text.isBlank()) 0.dp else 5.dp), autoPlay = message.messageType == "gif", allowImagePreview = true, allowVideoPreview = true, autoSaveToGallery = FynxConversationPreferences.chatSaveGallery(context, chat.username) && !message.fromMe)
                                        }
                                    }
                                    if (message.messageType == "gif" && message.messagePayload["provider"] == "giphy") {
                                        Text("GIF · GIPHY", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted)
                                    }
                                    if (message.text.isNotBlank() && message.messageType != "sticker") SelectionContainer { Text(message.text, color = glassPalette.messageText, fontSize = messageTextSizeSp.sp) }
                                }
                                if (message.edited) Text("Edited", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted)
                                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
                                    FynxConversationMessageMetadata(
                                        timestamp = formatMessageClock(message.timestamp),
                                        deliveryState = message.fynxDeliveryState(),
                                        timestampColor = if (message.fromMe) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        deliveryColor = glassPalette.messageMuted,
                                        readColor = glassPalette.messageText,
                                        failedColor = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            }
                            message.reaction?.takeIf { it.isNotBlank() }?.let { reaction ->
                                Surface(
                                    onClick = {
                                        conversationScope.launch {
                                            FynxProductionMessaging.reactToMessage(context, message.id, null)
                                                .onSuccess { remote ->
                                                    currentUserId?.let { myId ->
                                                        messages = messages.map { existing ->
                                                            if (existing.id == remote.id) FynxProductionMessaging.toChatMessage(remote, myId) else existing
                                                        }
                                                    }
                                                }
                                                .onFailure { networkError = "Reaction could not be removed yet. Please try again." }
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    tonalElevation = 2.dp,
                                    modifier = Modifier
                                        .align(if (message.fromMe) Alignment.BottomEnd else Alignment.BottomStart)
                                        .offset(y = 3.dp)
                                ) {
                                    Text(reaction, fontSize = 24.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                }
                            }
                        }
                    }                }
            }
            }
            if (unreadIncomingCount > 0 || !isNearLatestMessage) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TextButton(onClick = {
                        searchQuery = ""
                        unreadIncomingCount = 0
                        conversationScope.launch {
                            val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
                            if (lastIndex >= 0) messageListState.animateScrollToItem(lastIndex)
                        }
                    }) {
                        Text(if (unreadIncomingCount > 0) "$unreadIncomingCount new messages · Jump to latest" else "Jump to latest")
                    }
                }
            }

        val selectedMessage = menuMessageId?.let { id -> messages.firstOrNull { it.id == id } }
        selectedMessage?.let { message ->
            ModalBottomSheet(onDismissRequest = { menuMessageId = null }) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("Message actions", style = MaterialTheme.typography.titleLarge)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("❤️","😂","👍","🙏","🔥","😮","😢","👏").forEach { emoji ->
                            TextButton(
                                onClick = {
                                    menuMessageId = null
                                    conversationScope.launch {
                                        FynxProductionMessaging.reactToMessage(
                                            context,
                                            message.id,
                                            if (message.reaction == emoji) null else emoji
                                        ).onSuccess { remote ->
                                            currentUserId?.let { myId ->
                                                messages = messages.map { existing ->
                                                    if (existing.id == remote.id) FynxProductionMessaging.toChatMessage(remote, myId) else existing
                                                }
                                            }
                                        }.onFailure { networkError = "Reaction could not be saved yet. Please try again." }
                                    }
                                },
                                modifier = Modifier.size(56.dp),
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(emoji, style = MaterialTheme.typography.headlineSmall) }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    TextButton(
                        onClick = { replyToId = message.id; menuMessageId = null },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Reply") }
                    TextButton(
                        enabled = message.fromMe && message.text.isNotBlank() && !message.text.equals("Message deleted", true),
                        onClick = {
                            text = message.text
                            editingId = message.id
                            replyToId = null
                            attachment = null
                            attachmentType = null
                            menuMessageId = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Edit") }
                    TextButton(
                        enabled = message.text.isNotBlank(),
                        onClick = { clipboardManager.setText(AnnotatedString(message.text)); menuMessageId = null },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy") }
                    TextButton(
                        onClick = {
                            menuMessageId = null
                            conversationScope.launch {
                                FynxProductionMessaging.setPinned(context, message.id, !message.pinned)
                                    .onSuccess { remote ->
                                        currentUserId?.let { myId ->
                                            messages = messages.map { existing ->
                                                if (existing.id == remote.id) FynxProductionMessaging.toChatMessage(remote, myId) else existing
                                            }
                                        }
                                    }
                                    .onFailure { networkError = "Message pin could not be updated yet. Please try again." }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (message.pinned) "Unpin" else "Pin") }
                    TextButton(
                        onClick = {
                            menuMessageId = null
                            forwardMessageId = message.id
                            forwardUsername = ""
                            showForwardDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Forward") }
                    TextButton(
                        onClick = {
                            conversationScope.launch {
                                FynxProductionMessaging.deleteMessage(context, message.id)
                                    .onSuccess {
                                        messages = messages.map { existing ->
                                            if (existing.id == message.id) existing.copy(
                                                text = "Message deleted",
                                                attachmentUri = null,
                                                attachmentType = null,
                                                voiceUri = null,
                                                mediaId = null
                                            ) else existing
                                        }
                                        menuMessageId = null
                                    }
                                    .onFailure { networkError = "Message could not be deleted yet. Please try again." }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Delete") }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        if (showEmojiPanel) {
            FynxChatEmojiPanel(
                onEmojiSelected = { emoji ->
                    text += emoji
                    showEmojiPanel = false
                },
                onAddSticker = {
                    mediaPickerPurpose = "sticker"
                    mediaPicker.launch(arrayOf("image/*"))
                },
                onAddGif = {
                    mediaPickerPurpose = "gif"
                    mediaPicker.launch(arrayOf("image/gif"))
                },
                onClose = { showEmojiPanel = false },
                onStickerSelected = { sticker ->
                    showEmojiPanel = false
                    conversationScope.launch {
                        sending = true
                        FynxProductionMessaging.sendStructuredMessage(
                            context, chat.username, "sticker",
                            mapOf("emoji" to sticker, "pack" to "FYNX Essentials")
                        ).onSuccess { remote ->
                            messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: ""))
                                .distinctBy { it.id }.sortedBy { it.timestamp }
                        }.onFailure {
                            networkError = "Sticker could not be sent yet. Please try again."
                        }
                        sending = false
                    }
                },
                onGifSelected = { giphyId, title ->
                    showEmojiPanel = false
                    conversationScope.launch {
                        sending = true
                        FynxProductionMessaging.sendStructuredMessage(
                            context, chat.username, "gif",
                            mapOf("provider" to "giphy", "giphyId" to giphyId, "title" to title.take(120))
                        ).onSuccess { remote ->
                            messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: ""))
                                .distinctBy { it.id }.sortedBy { it.timestamp }
                        }.onFailure {
                            networkError = "GIF could not be sent yet. Please try again."
                        }
                        sending = false
                    }
                },
                onGiphyStickerSelected = { stickerId, title ->
                    showEmojiPanel = false
                    conversationScope.launch {
                        sending = true
                        FynxProductionMessaging.sendStructuredMessage(
                            context, chat.username, "sticker",
                            mapOf("provider" to "giphy", "mediaKind" to "sticker", "giphyId" to stickerId, "title" to title.take(120))
                        ).onSuccess { remote ->
                            messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: ""))
                                .distinctBy { it.id }.sortedBy { it.timestamp }
                        }.onFailure {
                            networkError = "Sticker could not be sent yet. Please try again."
                        }
                        sending = false
                    }
                }
            )
        }

        if (replyToId != null || editingId != null || attachment != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                editingId != null -> "Editing message"
                                attachment != null -> if (attachmentType == "video_note") "Video note ready to send" else "Attachment ready to send"
                                else -> "Replying to message"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (replyToId != null) {
                            val replied = messages.firstOrNull { it.id == replyToId }
                            Text(
                                replied?.text?.takeIf { it.isNotBlank() } ?: "Original message",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1
                            )
                        }
                    }
                    IconButton(onClick = { replyToId = null; editingId = null; attachment = null; attachmentType = null }) {
                        Icon(Icons.Default.Close, "Cancel")
                    }
                }
            }
        }

        if (isRecording) {
            Surface(color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Mic, "Recording", tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text("Recording ${recordingElapsed / 1000L}s", Modifier.weight(1f))
                    TextButton(onClick = { if (isRecordingPaused) resumeRecording() else pauseRecording() }) {
                        Text(if (isRecordingPaused) "Resume" else "Pause")
                    }
                    TextButton(onClick = { cancelRecording() }) { Text("Cancel") }
                    Button(onClick = { stopRecording() }, enabled = !sending) { Text("Send") }
                }
            }
        } else Surface(color = glassPalette.backgroundMid.copy(alpha = 0.80f), contentColor = glassPalette.messageText, tonalElevation = 0.dp, shape = RoundedCornerShape(32.dp), border = BorderStroke(1.dp, glassPalette.bubbleRim.copy(alpha = 0.38f)), modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 6.dp).semantics { contentDescription = "Chat message composer area" }) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showAttachmentSheet = true }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.Add, "Attachments", Modifier.size(23.dp))
                }
                IconButton(onClick = { showEmojiPanel = !showEmojiPanel }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Default.EmojiEmotions, "Emoji", Modifier.size(22.dp))
                }
                Spacer(Modifier.width(3.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {
                        contentDescription = if (editingId == null) "Message composer" else "Edit message composer"
                    },
                    minLines = 1,
                    maxLines = 6,
                    shape = RoundedCornerShape(26.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = glassPalette.incomingGlass,
                        unfocusedContainerColor = glassPalette.incomingGlass,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = glassPalette.bubbleRim,
                        focusedTextColor = glassPalette.messageText,
                        unfocusedTextColor = glassPalette.messageText,
                        focusedPlaceholderColor = glassPalette.messageMuted,
                        unfocusedPlaceholderColor = glassPalette.messageMuted
                    ),
                    placeholder = { Text(if (editingId == null) "Message..." else "Edit message...") },
                    singleLine = false,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (text.isNotBlank() && !sending) submitComposer()
                    })
                )
                val voiceMode = text.isBlank() && attachment == null
                val recordingMode = voiceMode && composerVideoMode
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (voiceMode) Color(0xFF007FFF) else glassPalette.outgoingStart)
                        .semantics {
                            contentDescription = when {
                                !voiceMode -> "Send message"
                                recordingMode -> "Hold to record video note"
                                else -> "Hold to record voice message"
                            }
                        }
                        .pointerInput(voiceMode, recordingMode, sending) {
                            if (sending) return@pointerInput
                            if (!voiceMode) {
                                detectTapGestures(onTap = { submitComposer() })
                                return@pointerInput
                            }
                            detectTapGestures(
                                onTap = { composerVideoMode = !composerVideoMode },
                                onLongPress = {
                                    if (recordingMode) {
                                        videoNoteMode = true
                                        cameraInitialMode = CameraMode.VIDEO
                                        showCamera = true
                                    } else {
                                        startRecording()
                                    }
                                },
                                onPress = {
                                    tryAwaitRelease()
                                    if (isRecording) stopRecording()
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (!voiceMode) Icons.Default.Send else if (recordingMode) Icons.Default.Videocam else Icons.Default.Mic,
                        if (!voiceMode) "Send message" else if (recordingMode) "Hold to record video note" else "Hold to record voice message",
                        Modifier.size(22.dp),
                        tint = Color.White
                    )
                }

                Spacer(Modifier.width(2.dp))
            }
        }
    }

    }

    if (showLocationDialog) {
        AlertDialog(onDismissRequest = { showLocationDialog = false }, title = { Text("Share location") },
            text = { Text("Share your current location with this chat?") },
            confirmButton = { TextButton(onClick = {
                showLocationDialog = false
                val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val coarseGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!fineGranted && !coarseGranted) {
                    networkError = "Location permission is required to share your location."
                    return@TextButton
                }
                conversationScope.launch {
                    sending = true
                    val location = getFynxCurrentLocation(context, fineGranted, coarseGranted)
                    if (location == null) {
                        networkError = "FYNX could not get a current location fix. Turn on device location and try again."
                    } else {
                        FynxProductionMessaging.sendStructuredMessage(context, chat.username, "location", mapOf("latitude" to location.latitude.toString(), "longitude" to location.longitude.toString()))
                            .onSuccess { remote -> messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: "")).distinctBy { it.id }.sortedBy { it.timestamp } }
                            .onFailure { networkError = "Location could not be sent yet. Check your connection and retry." }
                    }
                    sending = false
                }
            }) { Text("Share") } },
            dismissButton = { TextButton(onClick = { showLocationDialog = false }) { Text("Cancel") } })
    }
    if (showContactPreview) {
        AlertDialog(
            onDismissRequest = { showContactPreview = false },
            title = { Text("Share contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ContactPage, "Contact", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
                    Text(pendingContactName, style = MaterialTheme.typography.titleMedium)
                    Text(pendingContactPhone, style = MaterialTheme.typography.bodyMedium)
                    if (pendingContactUsername.isNotBlank()) {
                        Text("@" + pendingContactUsername.removePrefix("@"), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("This contact will be sent as a contact card to this chat.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = !sending, onClick = {
                    showContactPreview = false
                    conversationScope.launch {
                        sending = true
                        val payload = buildMap {
                            put("displayName", pendingContactName)
                            put("phone", pendingContactPhone)
                            if (pendingContactUsername.isNotBlank()) put("username", pendingContactUsername)
                        }
                        FynxProductionMessaging.sendStructuredMessage(context, chat.username, "contact", payload)
                            .onSuccess { remote ->
                                messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: ""))
                                    .distinctBy { it.id }.sortedBy { it.timestamp }
                                pendingContactName = ""
                                pendingContactPhone = ""
                                pendingContactUsername = ""
                            }
                            .onFailure { networkError = "Contact could not be sent yet. Please try again." }
                        sending = false
                    }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { showContactPreview = false }) { Text("Cancel") } }
        )
    }

    if (showPollDialog) {
        AlertDialog(onDismissRequest = { showPollDialog = false }, title = { Text("Create poll") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = pollQuestion, onValueChange = { pollQuestion = it }, label = { Text("Question") }, singleLine = true)
                pollOptions.forEachIndexed { optionIndex, option -> OutlinedTextField(value = option, onValueChange = { value -> pollOptions = pollOptions.mapIndexed { i, old -> if (i == optionIndex) value else old } }, label = { Text("Option " + (optionIndex + 1)) }, singleLine = true) }
                TextButton(onClick = { if (pollOptions.size < 5) pollOptions = pollOptions + "" }) { Text("Add option") }
            } },
            confirmButton = { TextButton(enabled = pollQuestion.isNotBlank() && pollOptions.count { it.isNotBlank() } >= 2 && !sending, onClick = {
                val cleanOptions = pollOptions.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(5)
                showPollDialog = false
                val question = pollQuestion.trim()
                pollQuestion = ""; pollOptions = listOf("", "")
                conversationScope.launch {
                    sending = true
                    FynxProductionMessaging.sendStructuredMessage(context, chat.username, "poll", mapOf("question" to question, "options" to cleanOptions.joinToString("\\u001F")))
                        .onSuccess { remote -> messages = (messages + FynxProductionMessaging.toChatMessage(remote, currentUserId ?: "")).distinctBy { it.id }.sortedBy { it.timestamp } }
                        .onFailure { networkError = "Poll could not be sent yet. Please try again." }
                    sending = false
                }
            }) { Text("Send poll") } },
            dismissButton = { TextButton(onClick = { showPollDialog = false }) { Text("Cancel") } })
    }

    pollVoteNotice?.let { notice ->
        LaunchedEffect(notice) { delay(1800L); pollVoteNotice = null }
        Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
    }

    if (showAttachmentSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachmentSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            val items = listOf(
                Triple("Camera", Icons.Default.CameraAlt) { showAttachmentSheet = false; cameraInitialMode = CameraMode.PHOTO; showCamera = true },
                Triple("Gallery", Icons.Default.PhotoLibrary) { showAttachmentSheet = false; galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                Triple("Files", Icons.Default.Description) { showAttachmentSheet = false; mediaPicker.launch(arrayOf("application/pdf", "text/plain", "application/zip", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation")) },
                Triple("Location", Icons.Default.LocationOn) { showAttachmentSheet = false; locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                Triple("Contact", Icons.Default.ContactPage) { showAttachmentSheet = false; contactPicker.launch(android.content.Intent(android.content.Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) },
                Triple("Poll", Icons.Default.Poll) { showAttachmentSheet = false; showPollDialog = true },
                Triple("Video note", Icons.Default.Videocam) { showAttachmentSheet = false; videoNoteMode = true; cameraInitialMode = CameraMode.VIDEO; showCamera = true }
            )
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items.chunked(4).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowItems.forEach { (label, icon, action) ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                val actionColor = when (label) {
                                    "Camera" -> Color(0xFFE85D75)
                                    "Gallery" -> Color(0xFF1685F8)
                                    "Files" -> Color(0xFF8B6FF7)
                                    "Location" -> Color(0xFF00A879)
                                    "Contact" -> Color(0xFF00A8E8)
                                    "Poll" -> Color(0xFFFFB938)
                                    "Video note" -> Color(0xFFEF6C35)
                                    else -> MaterialTheme.colorScheme.primary
                                }
                                Surface(onClick = action, modifier = Modifier.size(54.dp), shape = androidx.compose.foundation.shape.CircleShape, color = actionColor.copy(alpha = 0.16f), contentColor = actionColor) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(24.dp), tint = actionColor) }
                                }
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                        repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }

    if (showCamera) {
        Dialog(onDismissRequest = { videoNoteMode = false; showCamera = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().safeDrawingPadding()) { FynxCameraCapturePanel(initialMode = cameraInitialMode, videoNoteMode = videoNoteMode, onCaptured = { uri, type -> attachment = uri; attachmentType = if (videoNoteMode && type == "video") "video_note" else type; videoNoteMode = false; showCamera = false }, onDismiss = { videoNoteMode = false; showCamera = false }) } }
        }
    }

    if (showForwardDialog) {
        AlertDialog(
            onDismissRequest = { if (!sending) showForwardDialog = false },
            title = { Text("Forward message") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Text("Enter the FYNX username to receive this message.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = forwardUsername,
                        onValueChange = { forwardUsername = it.removePrefix("@").take(50) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Username") },
                        placeholder = { Text("@username") },
                        enabled = !sending
                    )
                }
            },
            dismissButton = { TextButton(onClick = { showForwardDialog = false }, enabled = !sending) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        val messageId = forwardMessageId
                        if (messageId == null || forwardUsername.isBlank() || sending) return@TextButton
                        sending = true
                        conversationScope.launch {
                            FynxProductionMessaging.forwardMessage(context, messageId, forwardUsername)
                                .onSuccess {
                                    networkError = null
                                    showForwardDialog = false
                                    forwardMessageId = null
                                    forwardUsername = ""
                                }
                                .onFailure { networkError = "Message could not be forwarded yet. Please try again." }
                            sending = false
                        }
                    },
                    enabled = forwardUsername.isNotBlank() && !sending
                ) { Text(if (sending) "Sending…" else "Forward") }
            }
        )
    }

    if (showCatchMeUp) {
        FynxCatchMeUpSheet(messages = messages, title = chat.name, onDismiss = { showCatchMeUp = false })
    }

    if (showGifts) {
        AlertDialog(onDismissRequest = { showGifts = false }, title = { Text("Send a gift") }, text = { Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) { GiftsPanel(recipientName = chat.name, onGiftSelected = { showGifts = false }) } }, confirmButton = { TextButton(onClick = { showGifts = false }) { Text("Close") } })
    }
}

private fun formatMessageClock(timestamp: Long): String {
    if (timestamp <= 0L) return "Now"
    return java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.getDefault()))
}

@Composable
private fun FynxFirstContactIntro(glassPalette: FynxGlassThemePalette, profile: FynxProfileRemoteClient.Profile?, createdAt: String?, fallbackName: String, fallbackUsername: String, fallbackAvatarUri: String?) {
    val displayName = profile?.displayName?.takeIf { it.isNotBlank() } ?: fallbackName
    val username = profile?.username?.takeIf { it.isNotBlank() } ?: fallbackUsername.removePrefix("@")
    val country = profile?.country?.trim().orEmpty()
    val joined = createdAt?.let(::formatJoinedMonth)
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FynxAvatar(displayName, profile?.profilePhotoMediaId ?: fallbackAvatarUri, Modifier.size(54.dp), ownerUsername = username)
        Spacer(Modifier.height(7.dp))
        Text(displayName, style = MaterialTheme.typography.titleSmall)
        Text("@$username", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (country.isNotBlank() || joined != null) {
            Spacer(Modifier.height(3.dp))
            Text(listOfNotNull(country.takeIf { it.isNotBlank() }, joined?.let { "Joined FYNX $it" }).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(Modifier.fillMaxWidth(0.72f), color = glassPalette.bubbleRim.copy(alpha = 0.55f))
        Spacer(Modifier.height(9.dp))
        Text("You’re starting a new conversation", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatJoinedMonth(createdAt: String): String? = runCatching {
    Instant.parse(createdAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
}.getOrNull()

private fun formatRecordingTime(milliseconds: Long): String {
    val totalSeconds = milliseconds / 1000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private fun formatChatTime(timestamp: Long): String {
    val elapsed = System.currentTimeMillis() - timestamp
    return when {
        elapsed < 60_000L -> "Now"
        elapsed < 3_600_000L -> "${elapsed / 60_000L}m"
        elapsed < 86_400_000L -> "${elapsed / 3_600_000L}h"
        else -> "${elapsed / 86_400_000L}d"
    }
}

@Suppress("DEPRECATION")
private fun createCompatibleMediaRecorder(context: android.content.Context): MediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FynxCatchMeUpSheet(
    messages: List<ChatMessage>,
    title: String,
    onDismiss: () -> Unit
) {
    val recent = messages.sortedByDescending { it.timestamp }.take(4)
    val mediaCount = messages.count { it.attachmentUri != null || it.attachmentType in setOf("image", "video", "video_note", "audio", "document") }
    val questionCount = messages.count { it.text.trim().endsWith("?") }
    val latestIncoming = messages.asReversed().firstOrNull { !it.fromMe && it.text.isNotBlank() }
    var waitingForReply = false
    messages.sortedBy { it.timestamp }.forEach { if (it.fromMe) waitingForReply = false else if (it.text.isNotBlank()) waitingForReply = true }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Catch Me Up", style = MaterialTheme.typography.titleLarge)
            Text("A quick view of the real conversation with $title", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FynxCatchUpStat("Messages", messages.size.toString(), Modifier.weight(1f))
                FynxCatchUpStat("Media", mediaCount.toString(), Modifier.weight(1f))
                FynxCatchUpStat("Questions", questionCount.toString(), Modifier.weight(1f))
            }
            if (waitingForReply && latestIncoming != null) {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("May need your reply", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(latestIncoming.text, style = MaterialTheme.typography.bodyLarge, maxLines = 4)
                    }
                }
            }
            Text("Recent activity", style = MaterialTheme.typography.titleSmall)
            if (recent.isEmpty()) Text("No messages yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else recent.forEach { message ->
                Text(
                    (if (message.fromMe) "You: " else "${message.senderName ?: message.senderUsername ?: "Member"}: ") +
                        (message.text.takeIf { it.isNotBlank() } ?: when (message.attachmentType) {
                            "video_note" -> "Video note"
                            "video" -> "Video"
                            "image" -> "Photo"
                            "audio" -> "Voice message"
                            "document" -> "Document"
                            else -> "Message"
                        }),
                    maxLines = 2,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Text("This summary uses only messages already in this conversation; it does not create sample content.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun FynxCatchUpStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@SuppressLint("MissingPermission")
private fun lastKnownLocationAfterPermissionCheck(manager: LocationManager, fineGranted: Boolean, coarseGranted: Boolean): android.location.Location? {
    if (!fineGranted && !coarseGranted) return null
    return runCatching {
        if (fineGranted) manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
    }.getOrNull() ?: runCatching {
        if (fineGranted || coarseGranted) manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) else null
    }.getOrNull()
}
