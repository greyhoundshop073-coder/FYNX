package com.fynx.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.ContactsContract
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupChatPanel(
    group: GroupChat,
    currentUsername: String,
    onBack: () -> Unit,
    onGroupChanged: (GroupChat) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groupAppearance = FynxConversationPreferences.groupAppearance(context, group.id)
    val glassThemeId = FynxGlassThemeId.entries.firstOrNull { it.label == groupAppearance } ?: FynxGlassThemeId.PURE_BLACK
    val glassPalette = fynxGlassPalette(glassThemeId)
    var messageStyle by remember { mutableStateOf(FynxPreferencesStore.loadSettingsMessageStyle(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("fynx_preferences", Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "settings_message_style") messageStyle = FynxPreferencesStore.loadSettingsMessageStyle(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val messageHorizontalPadding = when (messageStyle) { "Compact" -> 7.dp; "Comfortable" -> 13.dp; else -> 10.dp }
    val messageVerticalPadding = when (messageStyle) { "Compact" -> 3.dp; "Comfortable" -> 8.dp; else -> 10.dp }
    val messageCornerRadius = when (messageStyle) { "Compact" -> 12.dp; "Comfortable" -> 21.dp; else -> 18.dp }
    val isAdmin = group.isAdmin(currentUsername)
    var newMember by remember { mutableStateOf("") }
    var description by remember { mutableStateOf(group.description) }
    var text by remember { mutableStateOf("") }
    var messages by remember(group.id) { mutableStateOf(loadGroupMessages(context, group.id)) }
    var isNewGroupConversation by remember(group.id) { mutableStateOf(false) }
    var attachment by remember { mutableStateOf<Uri?>(null) }
    var attachmentType by remember { mutableStateOf("image") }
    var attachmentName by remember { mutableStateOf<String?>(null) }
    var showCamera by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var showContactPreview by remember { mutableStateOf(false) }
    var pendingContactName by remember { mutableStateOf("") }
    var pendingContactPhone by remember { mutableStateOf("") }
    var pendingContactUsername by remember { mutableStateOf("") }
    var cameraInitialMode by remember { mutableStateOf(CameraMode.PHOTO) }
    var videoNoteMode by remember { mutableStateOf(false) }
    var composerVideoMode by remember { mutableStateOf(false) }
    var showWallpaper by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordingStarted by remember { mutableLongStateOf(0L) }
    var recordingPausedAt by remember { mutableLongStateOf(0L) }
    var recordingPausedTotalMs by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var stopGroupVoiceAction: (() -> Unit)? = null
    var syncing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sendingGroupMessageIds by remember(group.id) { mutableStateOf(emptySet<String>()) }
    var attachmentUploadProgress by remember(group.id) { mutableFloatStateOf(0f) }
    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<ChatMessage?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var showGroupMenu by remember { mutableStateOf(false) }
    var showEmojiPanel by remember { mutableStateOf(false) }

    val toneGenerator = remember { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60) }.getOrNull() }
    val latestRecorder by rememberUpdatedState(recording)
    val latestRecordingFile by rememberUpdatedState(recordingFile)
    DisposableEffect(group.id) {
        onDispose {
            runCatching { toneGenerator?.release() }
            val activeRecorder = latestRecorder
            if (activeRecorder != null) {
                runCatching { activeRecorder.stop() }
                runCatching { activeRecorder.release() }
            }
            latestRecordingFile?.delete()
            recording = null
            recordingFile = null
            isRecordingPaused = false
            isRecording = false
        }
    }
    fun feedback() {
        if (Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(35)
        }
        runCatching { toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 70) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri)?.trim()?.lowercase().orEmpty()
            val selectedType = when {
                mime.startsWith("image/") -> "image"
                mime.startsWith("video/") -> "video"
                else -> null
            }
            if (selectedType == null) {
                error = "Choose a photo or video from Gallery. Use the document or voice controls for other files."
            } else {
                attachment = uri
                attachmentType = selectedType
                attachmentName = null
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            attachment = uri
            attachmentType = "document"
            attachmentName = uri.lastPathSegment?.substringAfterLast("/")?.takeIf { it.isNotBlank() } ?: "Document"
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) showLocationDialog = true else error = "Location permission is needed to share your location. Allow it in Android Settings and try again."
    }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                var name = "Contact"
                var phone = ""
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
                    arrayOf(uri.lastPathSegment),
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        name = cursor.getString(0)?.trim().orEmpty().ifBlank { "Contact" }
                        phone = cursor.getString(1)?.trim().orEmpty()
                    }
                }
                if (phone.isBlank()) throw IllegalArgumentException("This contact has no phone number to share.")
                pendingContactName = name
                pendingContactPhone = phone
                pendingContactUsername = FynxSocialClient.searchUsers(context, FynxPeopleDiscovery.normalizePhone(phone), phoneSearch = true).getOrNull()?.firstOrNull()?.username.orEmpty()
                showContactPreview = true
            } catch (failure: Exception) {
                error = failure.message ?: "Contact could not be selected."
            }
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val file = File(context.filesDir, "fynx_group_voice_${System.currentTimeMillis()}.m4a")
            runCatching {
                createCompatibleMediaRecorder(context).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setOutputFile(file.absolutePath)
                    setMaxDuration(120_000)
                    setOnInfoListener { _, what, _ ->
                        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stopGroupVoiceAction?.invoke()
                    }
                    prepare()
                    start()
                    recording = this
                    recordingFile = file
                    recordingStarted = System.currentTimeMillis()
                    recordingPausedAt = 0L
                    recordingPausedTotalMs = 0L
                    elapsed = 0
                    isRecordingPaused = false
                    isRecording = true
                }
            }.onFailure { failure ->
                file.delete()
                error = failure.message ?: "Microphone unavailable. Check microphone permission and try again."
            }
        } else {
            error = "Microphone permission is needed to record a voice message. Allow it in app settings and try again."
        }
    }

    LaunchedEffect(isRecording, recordingStarted, recordingPausedAt, recordingPausedTotalMs, isRecordingPaused) {
        while (isRecording) {
            elapsed = groupVoiceRecordingDurationMs(recordingStarted, System.currentTimeMillis(), recordingPausedTotalMs, recordingPausedAt)
            if (elapsed >= MAX_GROUP_VOICE_DURATION_MS) {
                stopGroupVoiceAction?.invoke()
                break
            }
            kotlinx.coroutines.delay(150)
        }
    }

    LaunchedEffect(group.id) {
        if (!FynxBackendClient.hasAccessToken(context)) return@LaunchedEffect

        // Group chat does not have a websocket channel yet. Keep the existing
        // authoritative REST path, but refresh it while this screen is alive so
        // a group opened on one device can receive messages sent from another
        // without requiring the user to leave and re-enter the group.
        syncing = true
        if (isAdmin) {
            val remoteGroup = FynxGroup(
                group.id,
                group.name,
                group.description,
                FynxGroupVisibility.PRIVATE,
                group.adminUsernames.firstOrNull() ?: currentUsername,
                group.memberUsernames.map {
                    FynxGroupMember(it, if (it in group.adminUsernames) FynxGroupRole.ADMIN else FynxGroupRole.MEMBER)
                }
            )
            FynxGroupRemoteClient.syncGroup(context, remoteGroup).onFailure { error = it.message }
        }

        suspend fun refreshGroupMessages(showError: Boolean) {
            FynxGroupRemoteClient.loadMessages(context, group.id)
                .onSuccess { remote ->
                    val remoteMessages = remote.map {
                        FynxGroupRemoteClient.toChatMessage(
                            it,
                            currentUsername,
                            FynxBackendClient.baseUrl(context)
                        )
                    }
                    // Preserve an optimistic message until the server can see it,
                    // while replacing any message whose authoritative server row exists.
                    val remoteIds = remoteMessages.asSequence().map { it.id }.toSet()
                    val pendingLocal = messages.filter { it.id !in remoteIds }
                    messages = (remoteMessages + pendingLocal)
                        .distinctBy { it.id }
                        .sortedBy { it.timestamp }
                    saveGroupMessages(context, group.id, messages)
                    isNewGroupConversation = remoteMessages.isEmpty() && messages.isEmpty()
                    if (showError) error = null
                }
                .onFailure {
                    if (showError) {
                        error = it.message
                        isNewGroupConversation = false
                    }
                }
        }

        refreshGroupMessages(showError = true)
        syncing = false

        while (true) {
            kotlinx.coroutines.delay(10_000)
            refreshGroupMessages(showError = false)
        }
    }

    LaunchedEffect(group.id) {
        if (!FynxBackendClient.hasAccessToken(context)) return@LaunchedEffect
        val realtime = FynxRealtimeClient(
            context = context,
            onMessage = {},
            onEvent = { event ->
                if (event is FynxRealtimeClient.Event.GroupMessage && event.groupId == group.id) {
                    scope.launch {
                        FynxGroupRemoteClient.loadMessages(context, group.id)
                            .onSuccess { remote ->
                                val remoteMessages = remote.map {
                                    FynxGroupRemoteClient.toChatMessage(
                                        it,
                                        currentUsername,
                                        FynxBackendClient.baseUrl(context)
                                    )
                                }
                                val remoteIds = remoteMessages.asSequence().map { it.id }.toSet()
                                val pendingLocal = messages.filter { it.id !in remoteIds }
                                messages = (remoteMessages + pendingLocal)
                                    .distinctBy { it.id }
                                    .sortedBy { it.timestamp }
                                saveGroupMessages(context, group.id, messages)
                                error = null
                            }
                    }
                }
            }
        )
        realtime.connect()
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            realtime.close()
        }
    }

    fun sendMessage(message: ChatMessage) {
        if (message.id in sendingGroupMessageIds) return
        isNewGroupConversation = false
        sendingGroupMessageIds = sendingGroupMessageIds + message.id
        messages = (messages.filterNot { it.id == message.id } + message).sortedBy { it.timestamp }
        saveGroupMessages(context, group.id, messages)
        feedback()
        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
        val requestToken = FynxBackendClient.accessToken(context)
        scope.launch {
            attachmentUploadProgress = 0f
            val result = FynxGroupRemoteClient.sendMessage(
                context, group.id, message, expectedAccountKey, requestToken,
                onUploadProgress = { progress -> attachmentUploadProgress = progress.coerceIn(0f, 1f) }
            )
            if (FynxAuthStore.accountStorageKey(context) != expectedAccountKey) {
                sendingGroupMessageIds = sendingGroupMessageIds - message.id
                attachmentUploadProgress = 0f
                return@launch
            }
            result.onSuccess { server ->
                messages = messages.map {
                    if (it.id == message.id) FynxGroupRemoteClient.toChatMessage(server, currentUsername, FynxBackendClient.baseUrl(context)) else it
                }
                if (message.messagePayload["temporaryVoiceFile"] == "true" || message.messagePayload["stagedAttachmentFile"] == "true") {
                    runCatching { Uri.parse(message.attachmentUri.orEmpty()).path?.let(::File)?.delete() }
                }
                saveGroupMessages(context, group.id, messages)
                sendingGroupMessageIds = sendingGroupMessageIds - message.id
                attachmentUploadProgress = 0f
                error = null
            }.onFailure { failure ->
                messages = messages.map {
                    if (it.id == message.id) it.copy(messagePayload = it.messagePayload + ("deliveryState" to "failed"))
                    else it
                }
                saveGroupMessages(context, group.id, messages)
                sendingGroupMessageIds = sendingGroupMessageIds - message.id
                attachmentUploadProgress = 0f
                error = failure.message ?: "Message could not be sent. Your attachment is saved here; tap Retry to send it again."
            }
        }
    }

    fun pauseVoice() {
        val active = recording ?: return
        if (!isRecordingPaused) {
            runCatching { active.pause() }
                .onSuccess { recordingPausedAt = System.currentTimeMillis(); isRecordingPaused = true }
                .onFailure { error = "Voice recording could not be paused. Please try again." }
        }
    }

    fun resumeVoice() {
        val active = recording ?: return
        if (isRecordingPaused) {
            runCatching { active.resume() }
                .onSuccess {
                    recordingPausedTotalMs += (System.currentTimeMillis() - recordingPausedAt).coerceAtLeast(0L)
                    recordingPausedAt = 0L
                    isRecordingPaused = false
                }
                .onFailure { error = "Voice recording could not be resumed. Please try again." }
        }
    }

    fun cancelVoice() {
        val active = recording
        runCatching { active?.stop() }
        runCatching { active?.release() }
        recording = null
        recordingFile?.delete()
        recordingFile = null
        recordingStarted = 0L
        recordingPausedAt = 0L
        recordingPausedTotalMs = 0L
        isRecordingPaused = false
        isRecording = false
        elapsed = 0L
    }

    fun stopVoice() {
        val recorder = recording ?: return
        val file = recordingFile
        val now = System.currentTimeMillis()
        val duration = groupVoiceRecordingDurationMs(recordingStarted, now, recordingPausedTotalMs, recordingPausedAt)
        if (isRecordingPaused) runCatching { recorder.resume() }
        runCatching { recorder.stop() }
        recorder.release()
        recording = null
        recordingFile = null
        recordingStarted = 0L
        recordingPausedAt = 0L
        recordingPausedTotalMs = 0L
        isRecordingPaused = false
        isRecording = false
        elapsed = 0L
        if (file != null && file.exists() && file.length() > 0 && duration >= 300) {
            sendMessage(
                ChatMessage(
                    "Voice message",
                    true,
                    UUID.randomUUID().toString(),
                    delivered = true,
                    read = true,
                    replyToId = replyTo?.id,
                    attachmentUri = Uri.fromFile(file).toString(),
                    attachmentType = "audio",
                    messagePayload = mapOf("temporaryVoiceFile" to "true")
                )
            )
        } else {
            file?.delete()
        }
        replyTo = null
    }
    stopGroupVoiceAction = ::stopVoice

    fun send() {
        if (text.isBlank() && attachment == null) return
        val selected = attachment
        val messageText = text.trim().ifBlank { when (attachmentType) { "video_note" -> "Video note"; "video" -> "Video"; "document" -> "Document"; "audio" -> "Audio"; else -> "Photo" } }
        val replyId = replyTo?.id
        val selectedType = attachmentType
        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
        if (selected == null) {
            val message = ChatMessage(
                messageText, true, UUID.randomUUID().toString(), delivered = true, read = true,
                replyToId = replyId
            )
            text = ""
            replyTo = null
            composerVideoMode = false
            sendMessage(message)
            return
        }
        scope.launch {
            val mime = withContext(Dispatchers.IO) {
                fynxReadAttachmentMetadata(context, selected, selectedType).mimeType
            }
            val staged = stageFynxGroupAttachment(context, group.id, selected, mime, expectedAccountKey)
            if (FynxAuthStore.accountStorageKey(context) != expectedAccountKey) {
                error = "Your account changed. Switch back to the original account before retrying this attachment."
                return@launch
            }
            staged.onSuccess { saved ->
                val payload = saved.metadata.toMessagePayload() + mapOf("stagedAttachmentFile" to "true")
                val message = ChatMessage(
                    messageText, true, UUID.randomUUID().toString(), delivered = true, read = true,
                    replyToId = replyId,
                    attachmentUri = Uri.fromFile(saved.file).toString(),
                    attachmentType = selectedType,
                    messagePayload = payload
                )
                text = ""
                attachment = null
                attachmentName = null
                replyTo = null
                composerVideoMode = false
                sendMessage(message)
            }.onFailure { failure ->
                error = failure.message ?: "Attachment could not be saved on this device. Keep it selected and try again."
            }
        }
    }

    fun applyServer(updated: FynxGroupRemoteClient.RemoteMessage) {
        val mapped = FynxGroupRemoteClient.toChatMessage(updated, currentUsername, FynxBackendClient.baseUrl(context))
        messages = messages.map { if (it.id == updated.id) mapped else it }
        saveGroupMessages(context, group.id, messages)
    }

    val visibleMessages = remember(messages, searchQuery) {
        val query = searchQuery.trim().lowercase()
        if (query.isBlank()) messages else messages.filter { message ->
            message.text.lowercase().contains(query) || message.senderUsername.orEmpty().lowercase().contains(query) || message.senderName.orEmpty().lowercase().contains(query)
        }
    }

    FynxGroupWallpaperBackground(group.id, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = glassPalette.backgroundMid.copy(alpha = 0.98f), contentColor = glassPalette.messageText, tonalElevation = 0.dp, modifier = Modifier.statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.ArrowBack, "Back", tint = glassPalette.messageText) }
                    if (group.groupPhotoMediaId.isNullOrBlank()) FynxAvatar(group.name, Modifier.size(40.dp)) else FynxRemoteProfileAvatar(group.groupPhotoMediaId, group.name, Modifier.size(40.dp))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        if (searchQuery.isBlank()) {
                            Text(group.name, style = MaterialTheme.typography.titleMedium, color = glassPalette.messageText)
                            Text(
                                "${group.memberUsernames.size} members${if (syncing) " • Syncing…" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = glassPalette.messageMuted
                            )
                        } else {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text("Search messages…") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedTextColor = glassPalette.messageText,
                                    unfocusedTextColor = glassPalette.messageText,
                                    focusedPlaceholderColor = glassPalette.messageMuted,
                                    unfocusedPlaceholderColor = glassPalette.messageMuted,
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                    if (searchQuery.isBlank()) {
                        IconButton(onClick = { searchQuery = " " }) { Icon(Icons.Default.Search, "Search messages", tint = glassPalette.messageText) }
                    } else {
                        IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Default.Close, "Close message search", tint = glassPalette.messageText) }
                    }
                    Box {
                        IconButton(onClick = { showGroupMenu = true }) { Icon(Icons.Default.MoreVert, "Group menu", tint = glassPalette.messageText) }
                        DropdownMenu(expanded = showGroupMenu, onDismissRequest = { showGroupMenu = false }) {
                            DropdownMenuItem(text = { Text("Search messages") }, onClick = { searchQuery = " "; showGroupMenu = false })
                            DropdownMenuItem(text = { Text("Group wallpaper") }, onClick = { showWallpaper = true; showGroupMenu = false })
                            DropdownMenuItem(text = { Text("Group info") }, onClick = { showGroupMenu = false; error = "${group.memberUsernames.size} members • ${if (group.description.isBlank()) "No description" else group.description}" })
                        }
                    }
                }
            }

            error?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 10.dp)
            ) {
                if (isNewGroupConversation) {
                    item(key = "fynx-first-group-intro") {
                        FynxFirstGroupContactIntro(group)
                    }
                }
                items(visibleMessages, key = { it.id }) { message ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.fromMe) Arrangement.End else Arrangement.Start
                    ) {
                        Box {
                            Surface(
                                color = if (message.fromMe) glassPalette.outgoingStart.copy(alpha = 0.92f) else glassPalette.incomingGlass.copy(alpha = 0.96f),
                                contentColor = glassPalette.messageText,
                                shape = RoundedCornerShape(messageCornerRadius),
                                modifier = Modifier.widthIn(max = 330.dp).combinedClickable(
                                    onClick = { actionMessage = message },
                                    onLongClick = { actionMessage = message }
                                )
                            ) {
                                Column(Modifier.padding(horizontal = messageHorizontalPadding, vertical = messageVerticalPadding)) {
                                    if (message.replyToId != null) {
                                        val parent = messages.firstOrNull { it.id == message.replyToId }
                                        Text(
                                            "Reply to ${parent?.senderUsername?.let { "@$it" } ?: "message"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (message.messagePayload["deliveryState"] == "failed" && message.attachmentUri != null) {
                                        Text(
                                            if (message.attachmentType == "audio") "Voice message not sent yet"
                                            else "Attachment not sent yet",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    } else if (message.attachmentUri != null && message.attachmentType == "video_note") {
                                        Box(Modifier.size(170.dp).clip(CircleShape)) {
                                            FynxRemoteMedia(message.attachmentUri, "video", Modifier.fillMaxSize(), rounded = false, loopVideo = true, autoPlay = false)
                                            Surface(color = Color.Black.copy(alpha = 0.46f), shape = CircleShape, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                                                Text("Video note", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    } else if (message.messagePayload["stagedAttachmentFile"] == "true") {
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.AttachFile, null, Modifier.size(26.dp))
                                                Spacer(Modifier.width(8.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(message.messagePayload["attachmentFileName"] ?: "Attachment", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                                    val size = message.messagePayload["attachmentByteSize"]?.toLongOrNull()
                                                    Text(size?.let { android.text.format.Formatter.formatShortFileSize(context, it) } ?: "Saved on this device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    } else if (message.attachmentUri != null && message.attachmentType == "document") {
                                        FynxRemoteDocument(
                                            message.attachmentUri,
                                            Modifier.fillMaxWidth(),
                                            displayName = message.messagePayload["attachmentFileName"],
                                            mimeTypeHint = message.messagePayload["attachmentMimeType"],
                                            byteSizeHint = message.messagePayload["attachmentByteSize"]?.toLongOrNull()
                                        )
                                    } else if (message.attachmentUri != null && message.attachmentType != "audio") {
                                        FynxRemoteMedia(
                                            message.attachmentUri,
                                            message.attachmentType ?: "image",
                                            Modifier.sizeIn(maxWidth = 290.dp, maxHeight = 240.dp)
                                        )
                                    }
                                    if (message.messagePayload["deliveryState"] != "failed" && message.attachmentType == "audio") {
                                        FynxRemoteAudio(message.attachmentUri ?: message.voiceUri.orEmpty(), Modifier.fillMaxWidth())
                                    }
                                    if (message.messageType == "gif" && message.messagePayload["provider"] == "giphy") {
                                        val giphyId = message.messagePayload["giphyId"].orEmpty()
                                        if (giphyId.matches(Regex("^[A-Za-z0-9_-]{1,80}$"))) {
                                            FynxRemoteMedia("/api/gifs/media/$giphyId", "gif", Modifier.sizeIn(maxWidth = 290.dp, maxHeight = 240.dp), autoPlay = true, allowImagePreview = false, allowVideoPreview = false)
                                        }
                                    } else if (message.messageType == "sticker" && message.messagePayload["provider"] == "giphy" && message.messagePayload["mediaKind"] == "sticker") {
                                        val stickerId = message.messagePayload["giphyId"].orEmpty()
                                        if (stickerId.matches(Regex("^[A-Za-z0-9_-]{1,80}$"))) {
                                            FynxRemoteMedia("/api/stickers/media/$stickerId", "gif", Modifier.sizeIn(maxWidth = 220.dp, maxHeight = 220.dp), autoPlay = true, allowImagePreview = false, allowVideoPreview = false)
                                        }
                                    } else if (message.messageType == "sticker") {
                                        val stickerEmoji = message.messagePayload["emoji"].orEmpty()
                                        if (stickerEmoji.isNotBlank()) Text(stickerEmoji, style = MaterialTheme.typography.displayLarge)
                                    }
                                    if (message.messageType == "location") {
                                        val latitude = message.messagePayload["latitude"].orEmpty()
                                        val longitude = message.messagePayload["longitude"].orEmpty()
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(10.dp)) {
                                                Icon(Icons.Default.LocationOn, "Shared location", tint = MaterialTheme.colorScheme.primary)
                                                Text("Shared location", style = MaterialTheme.typography.titleSmall)
                                                Text("$latitude, $longitude", style = MaterialTheme.typography.bodySmall)
                                                TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$latitude,$longitude"))) }.onFailure { error = "Map could not be opened." } }) { Text("Open map") }
                                            }
                                        }
                                    } else if (message.messageType == "contact") {
                                        val name = message.messagePayload["displayName"].orEmpty().ifBlank { "FYNX contact" }
                                        val phone = message.messagePayload["phone"].orEmpty()
                                        val username = message.messagePayload["username"].orEmpty().removePrefix("@")
                                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(10.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(Icons.Default.ContactPage, "Shared contact", tint = MaterialTheme.colorScheme.primary)
                                                    Spacer(Modifier.width(8.dp))
                                                    Column(Modifier.weight(1f)) {
                                                        Text(name, style = MaterialTheme.typography.titleSmall)
                                                        Text(phone, style = MaterialTheme.typography.bodySmall)
                                                        if (username.isNotBlank()) Text("@$username", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                }
                                                Row {
                                                    TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone)))) }.onFailure { error = "Phone dialler could not be opened." } }) { Text("Call") }
                                                    if (username.isNotBlank()) TextButton(onClick = { error = "Open the member profile from the group member list." }) { Text("FYNX member") }
                                                }
                                            }
                                        }
                                    } else if (message.text.isNotBlank() && message.attachmentType != "audio") Text(message.text)
                                    if (message.messagePayload["deliveryState"] == "failed") {
                                        if (message.messagePayload["localFileMissing"] == "true") {
                                            Text("The saved attachment is no longer available on this device. Select it again to resend.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                        } else {
                                            TextButton(
                                                enabled = message.id !in sendingGroupMessageIds,
                                                onClick = { sendMessage(message.copy(messagePayload = message.messagePayload - "deliveryState" - "localFileMissing")) }
                                            ) {
                                                Text(if (message.id in sendingGroupMessageIds) "Retrying…" else "Retry sending")
                                            }
                                        }
                                    } else if (message.id in sendingGroupMessageIds) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                if (attachmentUploadProgress > 0f) "Uploading ${(attachmentUploadProgress * 100).toInt()}%" else "Sending…",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (message.attachmentUri != null && attachmentUploadProgress > 0f) {
                                                LinearProgressIndicator(progress = { attachmentUploadProgress }, modifier = Modifier.fillMaxWidth())
                                            }
                                        }
                                    }
                                    if (message.edited) Text("edited", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (message.reaction != null) Text(message.reaction!!, style = MaterialTheme.typography.labelSmall)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (message.pinned) Icon(Icons.Default.PushPin, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                        if (message.fromMe) Text("✓✓", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Surface(color = glassPalette.backgroundMid.copy(alpha = 0.98f), contentColor = glassPalette.messageText, tonalElevation = 0.dp, modifier = Modifier.navigationBarsPadding().imePadding()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                    replyTo?.let { replying ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Replying to @${replying.senderUsername ?: "member"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(replying.text.ifBlank { "Media message" }, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            IconButton(onClick = { replyTo = null }) { Icon(Icons.Default.Close, "Cancel reply") }
                        }
                    }
                    if (attachment != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
                            Icon(
                                when (attachmentType) {
                                    "video_note", "video" -> Icons.Default.Videocam
                                    "document" -> Icons.Default.Description
                                    else -> Icons.Default.Image
                                },
                                null
                            )
                            Text(
                                when (attachmentType) {
                                    "video_note" -> "Video note ready"
                                    "video" -> "Video ready"
                                    "document" -> (attachmentName ?: "Document ready")
                                    else -> "Photo ready"
                                },
                                Modifier.weight(1f)
                            )
                            IconButton(onClick = { attachment = null }) { Icon(Icons.Default.Close, "Remove") }
                        }
                    }
                    if (isRecording) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("●", color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(8.dp))
                                Text(if (isRecordingPaused) "Paused · ${elapsed / 1000}s" else "Recording · ${elapsed / 1000}s", Modifier.weight(1f))
                                TextButton(onClick = { cancelVoice() }) { Text("Cancel") }
                                TextButton(onClick = { if (isRecordingPaused) resumeVoice() else pauseVoice() }) {
                                    Text(if (isRecordingPaused) "Resume" else "Pause")
                                }
                                Button(onClick = { stopVoice() }) { Text("Send") }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showAttachmentSheet = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Add, "Attachments", tint = glassPalette.messageText)
                            }
                            IconButton(onClick = { documentPicker.launch(arrayOf("application/pdf", "text/plain", "application/zip", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation")) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Description, "Document", tint = glassPalette.messageText)
                            }
                            IconButton(onClick = { showCamera = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.CameraAlt, "Camera", tint = glassPalette.messageText)
                            }
                            IconButton(onClick = { showEmojiPanel = !showEmojiPanel }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Default.EmojiEmotions, "Emoji, stickers and GIFs", tint = glassPalette.messageText)
                            }
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it.take(4000) },
                                modifier = Modifier.weight(1f),
                                minLines = 1,
                                maxLines = 6,
                                shape = RoundedCornerShape(24.dp),
                                placeholder = { Text("Message group…") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = glassPalette.incomingGlass,
                                    unfocusedContainerColor = glassPalette.incomingGlass,
                                    focusedTextColor = glassPalette.messageText,
                                    unfocusedTextColor = glassPalette.messageText,
                                    focusedPlaceholderColor = glassPalette.messageMuted,
                                    unfocusedPlaceholderColor = glassPalette.messageMuted,
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent
                                ),
                                trailingIcon = {
                                    val voiceMode = text.isBlank() && attachment == null
                                    val recordingMode = voiceMode && composerVideoMode
                                    Box(
                                        Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(if (!voiceMode || recordingMode) glassPalette.outgoingStart else glassPalette.doodleSecondary)
                                            .semantics {
                                                contentDescription = when {
                                                    !voiceMode -> "Send message"
                                                    recordingMode -> "Hold to record video note"
                                                    else -> "Hold to record voice message"
                                                }
                                            }
                                            .pointerInput(voiceMode, recordingMode) {
                                                if (!voiceMode) return@pointerInput
                                                detectTapGestures(
                                                    onTap = { composerVideoMode = !composerVideoMode },
                                                    onLongPress = {
                                                        if (recordingMode) {
                                                            videoNoteMode = true
                                                            cameraInitialMode = CameraMode.VIDEO
                                                            showCamera = true
                                                        } else {
                                                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                                        }
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            when {
                                                !voiceMode -> Icons.Default.Send
                                                recordingMode -> Icons.Default.Videocam
                                                else -> Icons.Default.Mic
                                            },
                                            when {
                                                !voiceMode -> "Send message"
                                                recordingMode -> "Hold to record video note"
                                                else -> "Hold to record voice message"
                                            },
                                            tint = Color.White
                                        )
                                    }
                                },
                                singleLine = false
                            )
                        }
                    }
                    if (showEmojiPanel && !isRecording) {
                        FynxChatEmojiPanel(
                            onEmojiSelected = { emoji -> text += emoji; showEmojiPanel = false },
                            onClose = { showEmojiPanel = false },
                            onStickerSelected = { emoji ->
                                showEmojiPanel = false
                                sendMessage(ChatMessage(text = "Sticker", fromMe = true, id = UUID.randomUUID().toString(), messageType = "sticker", messagePayload = mapOf("emoji" to emoji, "pack" to "FYNX Essentials")))
                            },
                            onGifSelected = { giphyId, title ->
                                showEmojiPanel = false
                                sendMessage(ChatMessage(text = title.take(120).ifBlank { "GIF" }, fromMe = true, id = UUID.randomUUID().toString(), messageType = "gif", messagePayload = mapOf("provider" to "giphy", "giphyId" to giphyId, "title" to title.take(120))))
                            },
                            onGiphyStickerSelected = { stickerId, title ->
                                showEmojiPanel = false
                                sendMessage(ChatMessage(text = "Sticker", fromMe = true, id = UUID.randomUUID().toString(), messageType = "sticker", messagePayload = mapOf("provider" to "giphy", "mediaKind" to "sticker", "giphyId" to stickerId, "title" to title.take(120))))
                            }
                        )
                    }
                }
            }

            if (isAdmin) {
                Surface(tonalElevation = 1.dp) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(description, { description = it; onGroupChanged(group.copy(description = it)) }, Modifier.weight(1f), singleLine = true, label = { Text("Group description") })
                        OutlinedTextField(newMember, { newMember = it }, Modifier.weight(1f), singleLine = true, label = { Text("Add username") })
                        Button(enabled = newMember.isNotBlank(), onClick = { onGroupChanged(group.addMember(newMember.trim())); newMember = "" }) { Text("Add") }
                    }
                }
            }
        }
    }

    actionMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { actionMessage = null },
            title = { Text("Message actions") },
            text = {
                Column {
                    if (message.fromMe) {
                        TextButton(onClick = { editMessage = message; editText = message.text; actionMessage = null }, modifier = Modifier.fillMaxWidth()) { Text("Edit message") }
                    }
                    TextButton(onClick = { replyTo = message; actionMessage = null }, modifier = Modifier.fillMaxWidth()) { Text("Reply") }
                    TextButton(
                        enabled = message.text.isNotBlank(),
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FYNX message", message.text))
                            actionMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy") }
                    TextButton(
                        onClick = {
                            scope.launch {
                                val next = if (message.reaction == "👍") null else "👍"
                                FynxGroupRemoteClient.reactToMessage(context, group.id, message.id, next)
                                    .onSuccess { applyServer(it) }
                                    .onFailure { error = it.message ?: "Reaction failed." }
                                actionMessage = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (message.reaction == "👍") "Remove reaction" else "React 👍") }
                    if (isAdmin) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    FynxGroupRemoteClient.setPinned(context, group.id, message.id, !message.pinned)
                                        .onSuccess { applyServer(it) }
                                        .onFailure { error = it.message ?: "Pin failed." }
                                    actionMessage = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (message.pinned) "Unpin message" else "Pin message") }
                    }
                    if (message.fromMe || isAdmin) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    if (message.messagePayload["stagedAttachmentFile"] == "true" &&
                                        message.messagePayload["deliveryState"] == "failed"
                                    ) {
                                        val remoteResult = FynxGroupRemoteClient.loadMessages(context, group.id)
                                        val remote = remoteResult.getOrNull()?.firstOrNull { it.id == message.id }
                                        if (remote != null) {
                                            FynxGroupRemoteClient.deleteMessage(context, group.id, message.id)
                                                .onSuccess { applyServer(it) }
                                                .onFailure { error = it.message ?: "Delete failed." }
                                        } else if (FynxGroupRemoteClient.hasPendingAttachmentMedia(context, group.id, message.id)) {
                                            error = "The uploaded file may already be attached to a server message. Reconnect and retry delete so it is not left behind."
                                        } else {
                                            runCatching { Uri.parse(message.attachmentUri.orEmpty()).path?.let(::File)?.delete() }
                                            FynxGroupRemoteClient.clearPendingAttachmentMedia(context, group.id, message.id)
                                            messages = messages.filterNot { it.id == message.id }
                                            saveGroupMessages(context, group.id, messages)
                                        }
                                    } else {
                                        FynxGroupRemoteClient.deleteMessage(context, group.id, message.id)
                                            .onSuccess { applyServer(it) }
                                            .onFailure { error = it.message ?: "Delete failed." }
                                    }
                                    actionMessage = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Delete message") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionMessage = null }) { Text("Close") } }
        )
    }

    editMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { editMessage = null },
            title = { Text("Edit message") },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it.take(4000) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 5
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            FynxGroupRemoteClient.editMessage(context, group.id, message.id, editText.trim())
                                .onSuccess { applyServer(it); editMessage = null }
                                .onFailure { error = it.message ?: "Edit failed." }
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editMessage = null }) { Text("Cancel") } }
        )
    }

    if (showLocationDialog) {
        AlertDialog(
            onDismissRequest = { showLocationDialog = false },
            title = { Text("Share location") },
            text = { Text("Share your current location with this group?") },
            confirmButton = {
                TextButton(onClick = {
                    showLocationDialog = false
                    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (!fine && !coarse) { error = "Location permission is required."; return@TextButton }
                    scope.launch {
                        val location = getFynxCurrentLocation(context, fine, coarse)
                        if (location == null) {
                            error = "FYNX could not get a current location fix. Turn on device location and try again."
                            return@launch
                        }
                        val message = ChatMessage(
                            text = "Location",
                            fromMe = true,
                            id = UUID.randomUUID().toString(),
                            messageType = "location",
                            messagePayload = mapOf("latitude" to location.latitude.toString(), "longitude" to location.longitude.toString())
                        )
                        sendMessage(message)
                    }
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { showLocationDialog = false }) { Text("Cancel") } }
        )
    }
    if (showContactPreview) {
        AlertDialog(
            onDismissRequest = { showContactPreview = false },
            title = { Text("Share contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.ContactPage, "Contact", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
                    Text(pendingContactName, style = MaterialTheme.typography.titleMedium)
                    Text(pendingContactPhone, style = MaterialTheme.typography.bodyMedium)
                    if (pendingContactUsername.isNotBlank()) Text("@${pendingContactUsername.removePrefix("@")}", style = MaterialTheme.typography.bodySmall)
                    Text("This contact card will be visible to group members.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showContactPreview = false
                    val payload = buildMap {
                        put("displayName", pendingContactName)
                        put("phone", pendingContactPhone)
                        if (pendingContactUsername.isNotBlank()) put("username", pendingContactUsername.removePrefix("@"))
                    }
                    sendMessage(ChatMessage(
                        text = "Shared contact",
                        fromMe = true,
                        id = UUID.randomUUID().toString(),
                        messageType = "contact",
                        messagePayload = payload
                    ))
                    pendingContactName = ""; pendingContactPhone = ""; pendingContactUsername = ""
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { showContactPreview = false }) { Text("Cancel") } }
        )
    }
    if (showAttachmentSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachmentSheet = false }) {
            val actions = listOf(
                Triple("Camera", Icons.Default.CameraAlt) { showAttachmentSheet = false; cameraInitialMode = CameraMode.PHOTO; showCamera = true },
                Triple("Gallery", Icons.Default.PhotoLibrary) { showAttachmentSheet = false; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                Triple("Files", Icons.Default.Description) { showAttachmentSheet = false; documentPicker.launch(arrayOf("application/pdf", "text/plain", "application/zip", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation")) },
                Triple("Location", Icons.Default.LocationOn) { showAttachmentSheet = false; locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                Triple("Contact", Icons.Default.ContactPage) { showAttachmentSheet = false; contactPicker.launch(null) },
                Triple("Video note", Icons.Default.Videocam) { showAttachmentSheet = false; videoNoteMode = true; cameraInitialMode = CameraMode.VIDEO; showCamera = true }
            )
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                actions.chunked(3).forEach { rowActions ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        rowActions.forEach { (label, icon, action) ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Surface(onClick = action, modifier = Modifier.size(54.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(icon, label) }
                                }
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        repeat(3-rowActions.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    if (showCamera) {
        Dialog(
            onDismissRequest = { videoNoteMode = false; showCamera = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                FynxCameraCapturePanel(
                    initialMode = cameraInitialMode,
                    videoNoteMode = videoNoteMode,
                    onCaptured = { uri, type ->
                        attachment = uri
                        attachmentType = if (videoNoteMode && type == "video") "video_note" else type
                        videoNoteMode = false
                        showCamera = false
                    },
                    onDismiss = {
                        videoNoteMode = false
                        showCamera = false
                    }
                )
                }
            }
        }
    }
    if (showWallpaper) FynxGroupWallpaperDialog(group.id) { showWallpaper = false }
}

@Composable
private fun FynxFirstGroupContactIntro(group: GroupChat) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (group.groupPhotoMediaId.isNullOrBlank()) FynxAvatar(group.name, Modifier.size(58.dp)) else FynxRemoteProfileAvatar(group.groupPhotoMediaId, group.name, Modifier.size(58.dp))
            Spacer(Modifier.height(8.dp))
            Text(group.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "${group.memberUsernames.size} members",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (group.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    group.description.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3
                )
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))
            Text(
                "You're starting a new group conversation",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

private fun groupMessagesPrefs(context: Context) = context.getSharedPreferences(
    "fynx_group_messages_${FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() }?.let(::fynxAccountCacheSegment) ?: "signed_out"}",
    Context.MODE_PRIVATE
)

private fun saveGroupMessages(context: Context, groupId: String, messages: List<ChatMessage>) {
    val array = org.json.JSONArray()
    messages.takeLast(100).forEach { message ->
        array.put(org.json.JSONObject().apply {
            put("id", message.id)
            put("text", message.text)
            put("fromMe", message.fromMe)
            put("timestamp", message.timestamp)
            put("delivered", message.delivered)
            put("read", message.read)
            put("replyToId", message.replyToId ?: "")
            put("reaction", message.reaction ?: "")
            put("edited", message.edited)
            put("pinned", message.pinned)
            put("attachmentUri", message.attachmentUri ?: "")
            put("attachmentType", message.attachmentType ?: "")
            put("voiceUri", message.voiceUri ?: "")
            put("voiceDurationMs", message.voiceDurationMs)
            put("senderName", message.senderName ?: "")
            put("senderUsername", message.senderUsername ?: "")
            put("messageType", message.messageType)
            put("messagePayload", org.json.JSONObject(message.messagePayload))
        })
    }
    groupMessagesPrefs(context).edit().putString(groupId, array.toString()).apply()
}

private fun loadGroupMessages(context: Context, groupId: String): List<ChatMessage> {
    val raw = groupMessagesPrefs(context).getString(groupId, null) ?: return emptyList()
    return runCatching {
        val array = org.json.JSONArray(raw)
        List(array.length()) { index ->
            val objectValue = array.getJSONObject(index)
            ChatMessage(
                objectValue.optString("text"),
                objectValue.optBoolean("fromMe"),
                objectValue.optString("id"),
                objectValue.optLong("timestamp"),
                objectValue.optBoolean("delivered"),
                objectValue.optBoolean("read"),
                replyToId = objectValue.optString("replyToId").ifBlank { null },
                reaction = objectValue.optString("reaction").ifBlank { null },
                edited = objectValue.optBoolean("edited"),
                attachmentUri = objectValue.optString("attachmentUri").ifBlank { null },
                attachmentType = objectValue.optString("attachmentType").ifBlank { null },
                voiceUri = objectValue.optString("voiceUri").ifBlank { null },
                voiceDurationMs = objectValue.optLong("voiceDurationMs"),
                senderName = objectValue.optString("senderName").ifBlank { null },
                senderUsername = objectValue.optString("senderUsername").ifBlank { null },
                pinned = objectValue.optBoolean("pinned"),
                messageType = objectValue.optString("messageType", "text").takeIf { it in setOf("text", "location", "contact", "gif", "sticker") } ?: "text",
                messagePayload = recoverGroupAttachmentRetryPayload(
                    recoverGroupVoiceRetryPayload(
                        objectValue.optJSONObject("messagePayload")?.let { payload ->
                            buildMap {
                                val keys = payload.keys()
                                while (keys.hasNext()) {
                                    val key = keys.next()
                                    val value = payload.opt(key)
                                    if (value != null && value != org.json.JSONObject.NULL) put(key, value.toString())
                                }
                            }
                        } ?: emptyMap(),
                        objectValue.optString("attachmentUri").takeIf { it.isNotBlank() }?.let { uri ->
                            runCatching { Uri.parse(uri).path?.let(::File)?.isFile == true }.getOrDefault(false)
                        } == true
                    ),
                    (objectValue.optString("attachmentUri").takeIf { it.isNotBlank() }?.let { uri ->
                        runCatching { Uri.parse(uri).path?.let(::File)?.isFile == true }.getOrDefault(false)
                    } == true) || FynxGroupRemoteClient.hasPendingAttachmentMedia(
                        context, groupId, objectValue.optString("id")
                    )
                )
            )
        }
    }.getOrElse { emptyList() }
}

private fun createCompatibleMediaRecorder(context: Context): MediaRecorder =
    if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()