package com.fynx.app.ui

// Chat/Group badge checkpoint: Conversation Moments is wired into the real group conversation flow.
// Chat/Group recovery certification: unexpected entry/sync failures stay inside the screen.

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.provider.ContactsContract
import android.os.Build
import android.util.Base64
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.ContextCompat
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keep only group messages authorized by the current server history scope,
 * plus unsent local outbox entries. Cached delivered history is not authority.
 */
internal fun mergeGroupMessageRefresh(
    existing: List<ChatMessage>,
    latestRemote: List<ChatMessage>,
    authorizedMessageIds: Set<String>
): List<ChatMessage> {
    val now = System.currentTimeMillis()
    val refreshed = latestRemote.filter { it.expiresAt == null || it.expiresAt > now }
    val refreshedIds = refreshed.asSequence().map { it.id }.toSet()
    val retained = existing.filter {
        (it.expiresAt == null || it.expiresAt > now) &&
            it.id !in refreshedIds && (it.id in authorizedMessageIds || !it.delivered)
    }
    return (retained + refreshed).distinctBy { it.id }.sortedBy { it.timestamp }
}

private fun normalizedFynxGroupUsername(username: String): String =
    username.trim().removePrefix("@").trim().lowercase()

internal fun fynxGroupAttachmentMessageText(type: String): String = when (type) {
    "video_note" -> ""
    "audio" -> "Voice message"
    "document" -> "File"
    "video" -> "Video"
    "image" -> "Photo"
    else -> "Attachment"
}

@Composable
fun FynxGroupsPanel(currentUsername: String = "@preview", onOpenGroup: (String) -> Unit = {}) {
    val context = LocalContext.current
    val accountKey = FynxAuthStore.accountStorageKey(context)
    val glassThemeId = FynxGlassThemeId.entries.firstOrNull { it.label == FynxPreferencesStore.loadChatWallpaper(context) } ?: FynxGlassThemeId.PURE_BLACK
    val glassPalette = fynxGlassPalette(glassThemeId)
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var groups by remember { mutableStateOf(emptyList<FynxGroup>()) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    val visible = groups.filter { it.name.contains(query, true) || it.description.contains(query, true) }

    LaunchedEffect(currentUsername, accountKey) {
        val expectedAccountKey = accountKey
        val requestToken = FynxBackendClient.accessToken(context)
        fun sessionIsCurrent(): Boolean = if (expectedAccountKey.isNullOrBlank()) {
            FynxAuthStore.accountStorageKey(context).isNullOrBlank() &&
                FynxBackendClient.accessToken(context) == requestToken
        } else {
            FynxBackendClient.isRequestSessionCurrent(
                expectedAccountKey,
                FynxAuthStore.accountStorageKey(context),
                requestToken,
                FynxBackendClient.accessToken(context)
            )
        }

        val localGroups = withContext(Dispatchers.IO) { FynxGroupsStore.load(context, expectedAccountKey) }
        if (!sessionIsCurrent()) return@LaunchedEffect
        groups = localGroups
        if (!expectedAccountKey.isNullOrBlank() && !requestToken.isNullOrBlank()) {
            // Reconcile locally-created groups and queued group messages before
            // refreshing the remote list. This is the cold-start/reopen recovery
            // path for a group whose first sync was interrupted by force-stop.
            runCatching {
                withContext(Dispatchers.IO) {
                    FynxGroupRemoteClient.drainPendingWork(context)
                }
            }
            if (!sessionIsCurrent()) return@LaunchedEffect
            // Capture the account-scoped rows, pending-sync IDs and store revision
            // after pending work drains and immediately before the remote request.
            // The guard saves through saveIfRevisionMatches only while this session
            // is current, so a stale response cannot overwrite a local mutation.
            val requestedSnapshot = withContext(Dispatchers.IO) {
                synchronized(FynxGroupsStore) {
                    val pendingSyncGroupsForAccount =
                        FynxGroupsStore.pendingSyncGroups(context, expectedAccountKey)
                    FynxGroupListRefreshGuard.capture(
                        context,
                        expectedAccountKey,
                        pendingSyncGroupsForAccount
                    )
                }
            }
            FynxGroupRemoteClient.loadMyGroups(context, expectedAccountKey, requestToken).onSuccess { remoteGroups ->
                if (sessionIsCurrent()) {
                    val pendingIds = requestedSnapshot.pendingSyncGroupIds
                    val unsyncedLocalGroups = requestedSnapshot.groups.filter {
                        it.id in pendingIds && remoteGroups.none { remote -> remote.id == it.id }
                    }
                    val reconciled = (remoteGroups + unsyncedLocalGroups).distinctBy { it.id }
                    val saved = withContext(Dispatchers.IO) {
                        FynxGroupListRefreshGuard.saveIfUnchanged(
                            context,
                            expectedAccountKey,
                            requestedSnapshot,
                            reconciled
                        )
                    }
                    if (sessionIsCurrent()) {
                        // A changed local snapshot wins over this older response.
                        // Reload the current account's latest state rather than
                        // showing or persisting a stale remote replacement.
                        groups = if (saved) reconciled else withContext(Dispatchers.IO) {
                            FynxGroupsStore.load(context, expectedAccountKey)
                        }
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF000000)).padding(horizontal = 20.dp, vertical = 18.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = { createError = null; showCreateDialog = true },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = Color(0xFF007FFF),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.Add, "Create group")
                Spacer(Modifier.width(8.dp))
                Text("Create group")
            }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, "Search groups") },
            placeholder = { Text("Search groups…") },
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFF007FFF),
                unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                focusedContainerColor = Color(0xCC12161F),
                unfocusedContainerColor = Color(0xCC12161F),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedPlaceholderColor = Color(0xFF9EADBD),
                unfocusedPlaceholderColor = Color(0xFF9EADBD),
                cursorColor = Color(0xFF007FFF)
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search)
        )
        createError?.let {
            Text(it, modifier = Modifier.padding(top = 7.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        if (visible.isEmpty()) {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC12161F),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            ) {
                Text("No groups found. Try another search or create a group.", Modifier.padding(16.dp), color = Color(0xFFB8C4D0))
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(visible, key = { it.id }) { group ->
                    Card(
                        onClick = { onOpenGroup(group.id) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xCC12161F)),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                    ) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                                if (group.groupPhotoMediaId.isNullOrBlank()) {
                                    Box(
                                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Group, "Group", tint = MaterialTheme.colorScheme.primary)
                                    }
                                } else {
                                    FynxRemoteProfileAvatar(
                                        mediaId = group.groupPhotoMediaId,
                                        contentDescription = group.name,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(group.name, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                Text("${group.members.size} members • ${group.visibility.name.lowercase().replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EADBD))
                                Spacer(Modifier.height(3.dp))
                                Text(group.description, maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFCAD4DF))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        FynxCreateGroupDialog({ showCreateDialog = false }) { name, description, visibility ->
            val expectedAccountKey = accountKey
            val requestToken = FynxBackendClient.accessToken(context)
            fun sessionIsCurrent(): Boolean = if (expectedAccountKey.isNullOrBlank()) {
                FynxAuthStore.accountStorageKey(context).isNullOrBlank() &&
                    FynxBackendClient.accessToken(context) == requestToken
            } else {
                FynxBackendClient.isRequestSessionCurrent(
                    expectedAccountKey,
                    FynxAuthStore.accountStorageKey(context),
                    requestToken,
                    FynxBackendClient.accessToken(context)
                )
            }
            val group = FynxGroup(
                UUID.randomUUID().toString(),
                name.trim(),
                description.trim(),
                visibility,
                currentUsername,
                listOf(FynxGroupMember(currentUsername, FynxGroupRole.ADMIN))
            )
            scope.launch {
                createError = null
                if (!sessionIsCurrent()) return@launch
                val savedLocally = withContext(Dispatchers.IO) {
                    val added = FynxGroupsStore.add(context, group, expectedAccountKey)
                    if (added) FynxGroupsStore.markPendingSync(context, group.id, expectedAccountKey)
                    added to FynxGroupsStore.load(context, expectedAccountKey)
                }
                if (!sessionIsCurrent()) return@launch
                if (!savedLocally.first) {
                    createError = "A group with this name already exists, or its details could not be saved."
                    return@launch
                }
                groups = savedLocally.second
                showCreateDialog = false
                if (expectedAccountKey.isNullOrBlank() || requestToken.isNullOrBlank()) {
                    createError = "Group saved on this device. Sign in to sync it with your account."
                    return@launch
                }
                FynxGroupRemoteClient.syncGroup(context, group, expectedAccountKey, requestToken)
                    .onSuccess {
                        if (sessionIsCurrent()) FynxGroupsStore.markSynced(context, group.id, expectedAccountKey)
                    }
                    .onFailure {
                        if (sessionIsCurrent()) {
                            createError = "Group saved on this device. It will sync automatically when the connection returns."
                        }
                    }
            }
        }
        }
    }

@Composable
private fun FynxCreateGroupDialog(onDismiss: () -> Unit, onCreate: (String, String, FynxGroupVisibility) -> Unit) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf(FynxGroupVisibility.PRIVATE) }
    val canCreate = name.trim().length >= 2 && description.trim().length >= 2
    FynxPlainDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create group", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Group name") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next))
                OutlinedTextField(description, { description = it }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth(), label = { Text("Description") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Default))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(visibility == FynxGroupVisibility.PRIVATE, { visibility = FynxGroupVisibility.PRIVATE }); Text("Private")
                    Spacer(Modifier.width(8.dp))
                    RadioButton(visibility == FynxGroupVisibility.PUBLIC, { visibility = FynxGroupVisibility.PUBLIC }); Text("Public")
                }
            }
        },
        confirmButton = { TextButton(enabled = canCreate, onClick = { onCreate(name, description, visibility) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FynxGroupPulseSheet(
    group: FynxGroup,
    messages: List<ChatMessage>,
    onDismiss: () -> Unit,
    onOpenPinned: () -> Unit
) {
    val latest = messages.lastOrNull()
    val pinned = messages.lastOrNull { it.pinned }
    val activePeople = messages.mapNotNull { it.senderUsername?.trim()?.takeIf { name -> name.isNotBlank() } }.distinct().size
    val sharedMedia = messages.count { it.attachmentUri != null || it.attachmentType in setOf("image", "video", "video_note", "audio", "document") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Group, "Group Pulse", tint = MaterialTheme.colorScheme.primary) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Group Pulse", style = MaterialTheme.typography.titleLarge)
                    Text("\${group.name} • live from this conversation", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FynxPulseStat("Members", group.members.size.toString(), Modifier.weight(1f))
                FynxPulseStat("Active", activePeople.toString(), Modifier.weight(1f))
                FynxPulseStat("Media", sharedMedia.toString(), Modifier.weight(1f))
            }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Latest activity", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        latest?.text?.takeIf { it.isNotBlank() } ?: when (latest?.attachmentType) {
                            "video_note" -> "Video note"
                            "video" -> "Video"
                            "image" -> "Photo"
                            "audio" -> "Voice message"
                            "document" -> "Document"
                            else -> "No messages yet"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 3
                    )
                    latest?.senderUsername?.let {
                        Text("@${it.removePrefix("@")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (pinned != null) {
                Surface(onClick = onOpenPinned, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PushPin, "Pinned", tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Pinned message", style = MaterialTheme.typography.labelLarge)
                            Text(pinned.text.ifBlank { "Media message" }, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                        }
                        Icon(Icons.Default.ChevronRight, "Open pinned message", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Text("Nothing is pinned yet. Pin an important message so the group can find it quickly.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Pulse uses the group's real members and conversation activity; it does not create sample content.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun FynxPulseStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun FynxGroupConversationPanel(groupId: String, currentUsername: String = "@preview", onBack: () -> Unit, onOpenProfile: (String) -> Unit = {}, externalMessageListState: LazyListState? = null, externalInitialPositionHandled: MutableState<Boolean>? = null) {
    val context = LocalContext.current
    val groupAccountKey = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "signed_out"
    fun isCurrentGroupAccount(expected: String): Boolean {
        val active = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "signed_out"
        return active == expected
    }
    val groupAppearance = FynxConversationPreferences.groupAppearance(context, groupId)
    val glassThemeId = if (groupAppearance.equals("Light", true)) FynxGlassThemeId.LIGHT else FynxGlassThemeId.PURE_BLACK
    val glassPalette = fynxGlassPalette(glassThemeId)
    val screenWidthDp = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
    val messageBubbleMaxWidth = (screenWidthDp.dp * 0.82f).coerceAtMost(360.dp)
    val messageTextSizeSp = FynxConversationPreferences.chatTextSizeSp(context, "group_$groupId")
    val bubbleTransparency = FynxConversationPreferences.chatBubbleTransparency(context, "group_$groupId")
    val bubbleLighting = FynxConversationPreferences.chatBubbleLighting(context, "group_$groupId")
    val bubbleGradient = FynxConversationPreferences.chatBubbleGradient(context, "group_$groupId")
    val scope = rememberCoroutineScope()
    var text by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var groupDraftLoaded by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    val groupDraftKey = remember(groupId) { "group_$groupId" }
    var mentionQuery by remember { mutableStateOf<String?>(null) }
    var currentGroup by remember(groupId, groupAccountKey) { mutableStateOf<FynxGroup?>(null) }
    var groupLoadComplete by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    val groupTitle = currentGroup?.name ?: "Group"
    var messages by remember(groupId, groupAccountKey) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var authorizedOlderGroupMessageIds by remember(groupId, groupAccountKey) { mutableStateOf<Set<String>>(emptySet()) }
    var authorizedGroupHistoryScope by remember(groupId, groupAccountKey) { mutableStateOf<String?>(null) }
    var hasMoreGroupHistory by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var loadingOlderGroupHistory by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    LaunchedEffect(groupId, groupAccountKey) {
        groupDraftLoaded = false
        val savedDraft = withContext(Dispatchers.IO) { FynxChatDraftStore.load(context, groupDraftKey) }
        if (text.isBlank()) text = savedDraft.orEmpty()
        groupDraftLoaded = true
    }
    LaunchedEffect(groupId, groupAccountKey, text, groupDraftLoaded) {
        if (!groupDraftLoaded) return@LaunchedEffect
        delay(450L)
        withContext(Dispatchers.IO) { FynxChatDraftStore.save(context, groupDraftKey, text) }
    }
    LaunchedEffect(groupId, groupAccountKey) {
        currentGroup = null
        messages = emptyList()
        groupLoadComplete = false
        if (!isCurrentGroupAccount(groupAccountKey)) return@LaunchedEffect
        val local = withContext(Dispatchers.IO) {
            FynxGroupsStore.load(context, groupAccountKey.takeUnless { it == "signed_out" }).firstOrNull { it.id == groupId } to
                FynxChatStore.load(context, "group_$groupId", null)
        }
        if (!isCurrentGroupAccount(groupAccountKey)) return@LaunchedEffect
        currentGroup = local.first
        // Delivered cached history must be re-authorized by the server for this membership.
        // Keep only local unsent outbox messages while offline or reconnecting.
        messages = local.second.filterNot { it.delivered }
        groupLoadComplete = true
    }
    val latestMessages by rememberUpdatedState(messages)
    val latestAuthorizedOlderGroupMessageIds by rememberUpdatedState(authorizedOlderGroupMessageIds)
    var showMembers by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var showInvitesDirectly by remember { mutableStateOf(false) }
    var showPollsDirectly by remember { mutableStateOf(false) }
    var showContactShare by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var showLocationShare by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var pendingGroupLatitude by remember(groupId, groupAccountKey) { mutableStateOf<Double?>(null) }
    var pendingGroupLongitude by remember(groupId, groupAccountKey) { mutableStateOf<Double?>(null) }
    var pendingContactName by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var pendingContactPhone by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var pendingContactUsername by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var showMore by remember { mutableStateOf(false) }
    var showLeaveGroupDialog by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var leaveGroupBusy by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var leaveGroupError by remember(groupId, groupAccountKey) { mutableStateOf<String?>(null) }
    var transferTargetUsername by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var transferTargetsExpanded by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var showPulse by remember { mutableStateOf(false) }
    var showCatchMeUp by remember { mutableStateOf(false) }
    var showConversationMoments by remember { mutableStateOf(false) }
    var groupNotificationsEnabled by remember(groupId, groupAccountKey) { mutableStateOf(FynxConversationPreferences.groupNotifications(context, groupId)) }
    var groupMuted by remember(groupId, groupAccountKey) { mutableStateOf(FynxConversationPreferences.groupMuted(context, groupId)) }
    var showEmojiPanel by remember { mutableStateOf(false) }
    var showAttachmentMenu by remember { mutableStateOf(false) }
    var reactionMessageId by remember { mutableStateOf<String?>(null) }
    var replyToId by remember { mutableStateOf<String?>(null) }
    var editingMessageId by remember { mutableStateOf<String?>(null) }
    val replySwipeOffsets = remember { mutableStateMapOf<String, Float>() }
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var remotePermissions by remember(groupId, groupAccountKey) { mutableStateOf<FynxGroupRemoteClient.RemotePermissions?>(null) }
    var permissionLoadError by remember(groupId, groupAccountKey) { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var voiceRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    var voiceRecordingStartedAt by remember { mutableLongStateOf(0L) }
    var voiceRecordingElapsed by remember { mutableLongStateOf(0L) }
    var voiceRecording by remember { mutableStateOf(false) }
    var voiceRecordingPaused by remember { mutableStateOf(false) }
    var voiceRecordingPausedAt by remember { mutableLongStateOf(0L) }
    var voiceRecordingPausedTotalMs by remember { mutableLongStateOf(0L) }
    var searchOpen by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var searchQuery by remember(groupId, groupAccountKey) { mutableStateOf("") }
    var remoteGroupSearchResults by remember(groupId, groupAccountKey) { mutableStateOf<List<ChatMessage>?>(null) }
    var remoteGroupSearchHasMore by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var remoteGroupSearchCursor by remember(groupId, groupAccountKey) { mutableStateOf<FynxGroupRemoteClient.RemoteMessage?>(null) }
    var remoteGroupSearchLoading by remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var remoteGroupSearchError by remember(groupId, groupAccountKey) { mutableStateOf<String?>(null) }
    val selectedGroup = currentGroup
    val isGroupOwner = selectedGroup?.ownerUsername?.removePrefix("@")?.equals(currentUsername.removePrefix("@"), true) == true
    val transferCandidates = selectedGroup?.members?.filterNot {
        it.username.removePrefix("@").equals(currentUsername.removePrefix("@"), true)
    }.orEmpty()
    val myRole = selectedGroup?.members?.firstOrNull { normalizedFynxGroupUsername(it.username) == normalizedFynxGroupUsername(currentUsername) }?.role ?: FynxGroupRole.MEMBER
    val isAdmin = myRole == FynxGroupRole.ADMIN
    val canManageGroup = FynxGroupsBatch3.canManage(myRole)
    val prefs = remember(groupId, groupAccountKey) { FynxConversationPreferences.group(context, groupId) }
    val hasRemoteAccessToken = FynxBackendClient.hasAccessToken(context)
    val canSendMessages = canManageGroup || if (hasRemoteAccessToken) remotePermissions?.sendMessages == true else prefs.getBoolean("send_messages", true)
    val canSendMedia = canManageGroup || if (hasRemoteAccessToken) remotePermissions?.sendMedia == true else prefs.getBoolean("send_media", true)

    LaunchedEffect(groupId, groupAccountKey, searchQuery, hasRemoteAccessToken) {
        val normalizedQuery = searchQuery.trim().replace(Regex("\\s+")," ")
        remoteGroupSearchResults = null
        remoteGroupSearchHasMore = false
        remoteGroupSearchCursor = null
        remoteGroupSearchError = null
        remoteGroupSearchLoading = false
        if (normalizedQuery.isBlank()) return@LaunchedEffect
        if (normalizedQuery.length < 2) {
            remoteGroupSearchResults = emptyList()
            remoteGroupSearchError = "Enter at least two characters to search group history."
            return@LaunchedEffect
        }
        if (!hasRemoteAccessToken) {
            remoteGroupSearchError = "Offline: showing only messages already loaded on this device."
            return@LaunchedEffect
        }
        delay(300L)
        remoteGroupSearchLoading = true
        try {
            FynxGroupRemoteClient.loadMessagePage(
                context = context,
                groupId = groupId,
                limit = 50,
                query = normalizedQuery
            ).onSuccess { page ->
                if (searchQuery.trim().replace(Regex("\\s+")," ") == normalizedQuery) {
                    if (page.supportsServerSearch) {
                        remoteGroupSearchResults = page.messages.map {
                            FynxGroupRemoteClient.toChatMessage(it, currentUsername, FynxBackendClient.baseUrl(context))
                        }
                        remoteGroupSearchCursor = page.messages.firstOrNull()
                        remoteGroupSearchHasMore = page.hasMore
                    } else {
                        remoteGroupSearchResults = messages.filter {
                            it.text.contains(normalizedQuery, ignoreCase = true) ||
                                it.senderUsername?.contains(normalizedQuery, ignoreCase = true) == true
                        }
                        remoteGroupSearchCursor = null
                        remoteGroupSearchHasMore = false
                        remoteGroupSearchError = "Full group history search needs backend support. Showing matches from messages already loaded on this device."
                    }
                }
            }.onFailure {
                if (searchQuery.trim().replace(Regex("\\s+")," ") == normalizedQuery) {
                    remoteGroupSearchResults = messages.filter {
                        it.text.contains(normalizedQuery, ignoreCase = true) ||
                            it.senderUsername?.contains(normalizedQuery, ignoreCase = true) == true
                    }
                    remoteGroupSearchError = "Full group history search is unavailable. Showing matches from messages already loaded on this device."
                }
            }
        } finally {
            remoteGroupSearchLoading = false
        }
    }

    fun loadOlderGroupSearchResults() {
        val normalizedQuery = searchQuery.trim().replace(Regex("\\s+")," ")
        val before = remoteGroupSearchCursor ?: return
        if (remoteGroupSearchLoading || normalizedQuery.length !in 2..100 || !hasRemoteAccessToken) return
        remoteGroupSearchLoading = true
        scope.launch {
            FynxGroupRemoteClient.loadMessagePage(
                context = context,
                groupId = groupId,
                before = before,
                limit = 50,
                query = normalizedQuery
            ).onSuccess { page ->
                if (searchQuery.trim().replace(Regex("\\s+")," ") == normalizedQuery) {
                    val older = page.messages.map {
                        FynxGroupRemoteClient.toChatMessage(it, currentUsername, FynxBackendClient.baseUrl(context))
                    }
                    remoteGroupSearchResults = (older + remoteGroupSearchResults.orEmpty()).distinctBy { it.id }.sortedBy { it.timestamp }
                    remoteGroupSearchCursor = page.messages.firstOrNull() ?: before
                    remoteGroupSearchHasMore = page.hasMore
                }
            }.onFailure {
                remoteGroupSearchError = "More matching messages could not be loaded. Try again."
            }
            remoteGroupSearchLoading = false
        }
    }

    fun shareGroupTextMessage(
        content: String,
        replyTarget: String? = null,
        messageType: String = "text",
        messagePayload: Map<String, String> = emptyMap()
    ) {
        val normalized = content.trim()
        if (!canSendMessages) { syncMessage = "Sending messages is disabled in Group Settings."; return }
        if (normalized.isBlank() || sending || selectedGroup == null) return
        if (messages.any { it.fromMe && !it.delivered && it.messageType == messageType && it.text.trim() == normalized }) {
            syncMessage = "This message is already saved for retry. Use Retry instead of sending it again."
            return
        }
        val requestAccountKey = groupAccountKey
        val requestToken = FynxBackendClient.accessToken(context)
        val chatKey = "group_$groupId"
        val message = ChatMessage(
            text = normalized,
            fromMe = true,
            id = UUID.randomUUID().toString(),
            delivered = false,
            read = false,
            replyToId = replyTarget,
            messageType = messageType,
            messagePayload = messagePayload + mapOf("deliveryState" to "pending")
        )
        val updatedMessages = messages + message
        messages = updatedMessages
        replyToId = null
        sending = true
        scope.launch {
            if (!isCurrentGroupAccount(requestAccountKey)) return@launch
            val persisted = withContext(Dispatchers.IO) {
                FynxChatStore.saveDurably(context, chatKey, updatedMessages)
            }
            if (!persisted) {
                if (isCurrentGroupAccount(requestAccountKey)) {
                    messages = messages.filterNot { it.id == message.id }
                    syncMessage = "Message could not be saved locally. It remains in the composer; try again."
                    sending = false
                }
                return@launch
            }
            if (messageType == "text") {
                withContext(Dispatchers.IO) { FynxChatDraftStore.save(context, groupDraftKey, normalized) }
            }
            messages = messages.map {
                if (it.id == message.id) it.copy(messagePayload = it.messagePayload + ("deliveryState" to "sending"))
                else it
            }
            FynxGroupRemoteClient.sendMessage(context, groupId, message, requestAccountKey, requestToken)
                .onSuccess { remote ->
                    if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                    val serverMessage = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                    val committed = withContext(Dispatchers.IO) {
                        FynxChatStore.replaceMessageDurably(context, chatKey, message.id, serverMessage)
                    }
                    if (committed) {
                        messages = messages.map { if (it.id == message.id) serverMessage else it }
                        if (messageType == "text" && text.trim() == normalized) {
                            text = ""
                            withContext(Dispatchers.IO) { FynxChatDraftStore.clear(context, groupDraftKey) }
                        }
                        syncMessage = null
                    } else {
                        val pending = message.copy(messagePayload = message.messagePayload + ("deliveryState" to "pending"))
                        messages = messages.map { if (it.id == message.id) pending else it }
                        syncMessage = "Message was accepted but local confirmation is pending. It will reconcile safely."
                    }
                }
                .onFailure { error ->
                    if (!isCurrentGroupAccount(requestAccountKey)) return@onFailure
                    val state = if (FynxBackendClient.isOfflineQueueableFailure(error)) "pending" else "failed"
                    val failedOrPending = message.copy(messagePayload = message.messagePayload + ("deliveryState" to state))
                    val next = messages.map { if (it.id == message.id) failedOrPending else it }
                    messages = next
                    withContext(Dispatchers.IO) { FynxChatStore.saveDurably(context, chatKey, next) }
                    syncMessage = if (state == "failed") {
                        "Message failed to send. Tap Retry after checking the message."
                    } else {
                        "Message not sent yet. It is saved; tap Retry to try again."
                    }
                }
            if (isCurrentGroupAccount(requestAccountKey)) sending = false
        }
    }

    fun submitGroupEdit() {
        val messageId = editingMessageId ?: return
        val updatedText = text.trim()
        if (updatedText.isBlank()) { syncMessage = "Edited message cannot be empty."; return }
        if (sending) return
        val requestAccountKey = groupAccountKey
        sending = true
        scope.launch {
            if (!isCurrentGroupAccount(requestAccountKey)) return@launch
            FynxGroupRemoteClient.editMessage(context, groupId, messageId, updatedText)
                .onSuccess { remote ->
                    if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                    val mapped = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                    messages = messages.map { if (it.id == mapped.id) mapped else it }
                    FynxChatStore.save(context, "group_$groupId", messages)
                    text = ""
                    editingMessageId = null
                    syncMessage = null
                }
                .onFailure { if (isCurrentGroupAccount(requestAccountKey)) syncMessage = "Message edit could not be saved. Your text is still here; try again." }
            if (isCurrentGroupAccount(requestAccountKey)) sending = false
        }
    }
    fun sendGroupAttachment(uri: android.net.Uri, type: String, voiceDurationMs: Long = 0L) {
        val requestAccountKey = groupAccountKey
        val requestToken = FynxBackendClient.accessToken(context)
        if (!isCurrentGroupAccount(requestAccountKey)) return
        if (!canSendMedia) {
            syncMessage = "Sending media and files is disabled in Group Settings."
            return
        }
        if (sending) return
        val optimistic = ChatMessage(
            text = fynxGroupAttachmentMessageText(type),
            fromMe = true,
            id = UUID.randomUUID().toString(),
            delivered = false,
            read = false,
            attachmentUri = uri.toString(),
            attachmentType = type,
            voiceDurationMs = voiceDurationMs.coerceIn(0L, 120_000L),
            messagePayload = mapOf("pendingLocalUpload" to "true", "deliveryState" to "pending")
        )
        messages = messages + optimistic
        sending = true
        scope.launch {
            if (!isCurrentGroupAccount(requestAccountKey)) return@launch
            val stagedResult = runCatching { stagePendingGroupAttachment(context, uri, type) }
            val durableUri = stagedResult.getOrElse {
                if (isCurrentGroupAccount(requestAccountKey)) {
                    messages = messages.filterNot { it.id == optimistic.id }
                    syncMessage = "Attachment could not be saved for retry. Please choose it again."
                    sending = false
                }
                return@launch
            }
            if (!isCurrentGroupAccount(requestAccountKey)) {
                deletePendingGroupAttachment(context, durableUri.toString())
                return@launch
            }

            val chatKey = "group_$groupId"
            val stagedMessage = optimistic.copy(
                attachmentUri = durableUri.toString(),
                messagePayload = optimistic.messagePayload + ("deliveryState" to "pending")
            )
            val stagedSnapshot = messages.map { if (it.id == optimistic.id) stagedMessage else it }
            messages = stagedSnapshot
            val persisted = withContext(Dispatchers.IO) {
                FynxChatStore.saveDurably(context, chatKey, stagedSnapshot)
            }
            if (!persisted) {
                messages = messages.filterNot { it.id == optimistic.id }
                deletePendingGroupAttachment(context, durableUri.toString())
                syncMessage = "Attachment could not be saved locally. Please choose it again."
                sending = false
                return@launch
            }

            messages = messages.map {
                if (it.id == optimistic.id) it.copy(messagePayload = it.messagePayload + ("deliveryState" to "sending"))
                else it
            }
            FynxGroupRemoteClient.sendMessage(context, groupId, stagedMessage, requestAccountKey, requestToken)
                .onSuccess { remote ->
                    if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                    val serverMessage = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                    val committed = withContext(Dispatchers.IO) {
                        FynxChatStore.replaceMessageDurably(context, chatKey, optimistic.id, serverMessage)
                    }
                    if (committed) {
                        messages = messages.map { if (it.id == optimistic.id) serverMessage else it }
                        deletePendingGroupAttachment(context, durableUri.toString())
                        if (uri.scheme == "file") runCatching { File(uri.path.orEmpty()).takeIf { it.name.startsWith("fynx_group_voice_") }?.delete() }
                        syncMessage = null
                    } else {
                        val pending = stagedMessage.copy(messagePayload = stagedMessage.messagePayload + ("deliveryState" to "pending"))
                        messages = messages.map { if (it.id == optimistic.id) pending else it }
                        syncMessage = "Attachment was accepted but local confirmation is pending. It will reconcile safely."
                    }
                }
                .onFailure { error ->
                    if (!isCurrentGroupAccount(requestAccountKey)) return@onFailure
                    val state = if (FynxBackendClient.isOfflineQueueableFailure(error)) "pending" else "failed"
                    val failedOrPending = stagedMessage.copy(messagePayload = stagedMessage.messagePayload + ("deliveryState" to state))
                    val next = messages.map { if (it.id == optimistic.id) failedOrPending else it }
                    messages = next
                    withContext(Dispatchers.IO) { FynxChatStore.saveDurably(context, chatKey, next) }
                    syncMessage = if (state == "failed") {
                        "Attachment failed to send. Tap Retry after checking the file."
                    } else {
                        "Attachment not sent yet. It is saved for retry; try again when the connection is ready."
                    }
                }
            if (isCurrentGroupAccount(requestAccountKey)) sending = false
        }
    }

    fun beginGroupVoiceRecording() {
        if (!canSendMedia) {
            syncMessage = "Sending voice messages is disabled in Group Settings."
            return
        }
        val file = File(context.cacheDir, "fynx_group_voice_${System.currentTimeMillis()}.m4a")
        runCatching {
            val recorder = createGroupVoiceMediaRecorder(context)
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setOutputFile(file.absolutePath)
            recorder.prepare()
            recorder.start()
            voiceRecorder = recorder
            voiceFile = file
            voiceRecordingStartedAt = System.currentTimeMillis()
            voiceRecordingElapsed = 0L
            voiceRecordingPausedAt = 0L
            voiceRecordingPausedTotalMs = 0L
            voiceRecordingPaused = false
            voiceRecording = true
            syncMessage = "Recording voice message — tap Stop to send."
        }.onFailure { error ->
            voiceRecorder?.let { runCatching { it.release() } }
            voiceRecorder = null
            voiceFile = null
            voiceRecording = false
            file.delete()
            syncMessage = "Could not start voice recording. Check microphone permission and try again."
        }
    }

    fun pauseGroupVoiceRecording() {
        val recorder = voiceRecorder ?: return
        if (voiceRecordingPaused) return
        runCatching { recorder.pause() }.onSuccess {
            voiceRecordingPausedAt = System.currentTimeMillis()
            voiceRecordingPaused = true
        }.onFailure { syncMessage = "Voice recording could not be paused. Please try again." }
    }

    fun resumeGroupVoiceRecording() {
        val recorder = voiceRecorder ?: return
        if (!voiceRecordingPaused) return
        runCatching { recorder.resume() }.onSuccess {
            voiceRecordingPausedTotalMs += (System.currentTimeMillis() - voiceRecordingPausedAt).coerceAtLeast(0L)
            voiceRecordingPausedAt = 0L
            voiceRecordingPaused = false
        }.onFailure { syncMessage = "Voice recording could not be resumed. Please try again." }
    }

    fun cancelGroupVoiceRecording() {
        voiceRecorder?.let { runCatching { it.stop() }; runCatching { it.release() } }
        voiceRecorder = null
        voiceFile?.delete()
        voiceFile = null
        voiceRecording = false
        voiceRecordingPaused = false
        voiceRecordingPausedAt = 0L
        voiceRecordingPausedTotalMs = 0L
        voiceRecordingElapsed = 0L
        syncMessage = "Voice recording discarded."
    }

    fun finishGroupVoiceRecording() {
        val recorder = voiceRecorder ?: return
        val file = voiceFile
        val now = System.currentTimeMillis()
        val pausedNow = if (voiceRecordingPaused && voiceRecordingPausedAt > 0L) now - voiceRecordingPausedAt else 0L
        val duration = (now - voiceRecordingStartedAt - voiceRecordingPausedTotalMs - pausedNow).coerceAtLeast(0L)
        if (voiceRecordingPaused) runCatching { recorder.resume() }
        val stopped = runCatching { recorder.stop() }
        runCatching { recorder.release() }
        voiceRecorder = null
        voiceFile = null
        voiceRecording = false
        voiceRecordingPaused = false
        voiceRecordingPausedAt = 0L
        voiceRecordingPausedTotalMs = 0L
        voiceRecordingElapsed = 0L
        if (stopped.isFailure || file == null || !file.exists() || file.length() <= 0L || duration < 500L) {
            file?.delete()
            syncMessage = "Voice recording was too short or could not be saved. Try again."
            return
        }
        sendGroupAttachment(Uri.fromFile(file), "audio", duration.coerceAtMost(120_000L))
    }

    val groupVoicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginGroupVoiceRecording()
        else syncMessage = "Microphone permission is required to record a voice message."
    }

    LaunchedEffect(voiceRecording, voiceRecordingStartedAt) {
        while (voiceRecording) {
            val now = System.currentTimeMillis()
            val pausedNow = if (voiceRecordingPaused && voiceRecordingPausedAt > 0L) now - voiceRecordingPausedAt else 0L
            val elapsed = (now - voiceRecordingStartedAt - voiceRecordingPausedTotalMs - pausedNow).coerceAtLeast(0L)
            voiceRecordingElapsed = elapsed
            if (elapsed >= 120_000L) {
                finishGroupVoiceRecording()
                break
            }
            kotlinx.coroutines.delay(250L)
        }
    }
    val activeVoiceRecorder by rememberUpdatedState(voiceRecorder)
    val activeVoiceFile by rememberUpdatedState(voiceFile)
    val activeVoicePaused by rememberUpdatedState(voiceRecordingPaused)
    DisposableEffect(groupId) {
        onDispose {
            activeVoiceRecorder?.let { recorder ->
                // A paused MediaRecorder must be resumed before stop on supported Android versions.
                if (activeVoicePaused) runCatching { recorder.resume() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
            activeVoiceFile?.delete()
        }
    }

    val groupMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val type = when {
                mime.startsWith("video/") -> "video"
                mime.startsWith("image/") -> "image"
                else -> ""
            }
            if (type.isBlank()) syncMessage = "Choose a photo or video from Gallery."
            else sendGroupAttachment(uri, type)
        }
    }
    val groupDocumentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sendGroupAttachment(uri, "document")
    }
    val groupContactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (uri == null) return@rememberLauncherForActivityResult
        val expectedAccountKey = groupAccountKey
        scope.launch {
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
                if (!isCurrentGroupAccount(expectedAccountKey)) return@launch
                val (displayName, phone) = contact
                require(phone.isNotBlank()) { "This contact has no phone number to share." }
                val normalized = FynxPeopleDiscovery.normalizePhone(phone)
                val matchedUsername = FynxSocialClient.searchUsers(context, normalized, phoneSearch = true)
                    .getOrNull()?.firstOrNull()?.username.orEmpty()
                if (!isCurrentGroupAccount(expectedAccountKey)) return@launch
                pendingContactName = displayName
                pendingContactPhone = phone
                pendingContactUsername = matchedUsername
                showContactShare = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrentGroupAccount(expectedAccountKey)) {
                    syncMessage = "Contact could not be selected. Check that it has a phone number and try again."
                }
            }
        }
    }
    val groupLocationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) {
            syncMessage = "Location permission is required to share your current location."
        } else {
            val expectedAccountKey = groupAccountKey
            scope.launch {
                val location = getFynxCurrentLocation(context, fineGranted, coarseGranted)
                if (!isCurrentGroupAccount(expectedAccountKey)) return@launch
                if (location == null) {
                    syncMessage = "FYNX could not get a current location fix. Turn on device location and try again."
                    return@launch
                }
                pendingGroupLatitude = location.latitude
                pendingGroupLongitude = location.longitude
                showLocationShare = true
            }
        }
    }
    val canAddMembers = canManageGroup || if (hasRemoteAccessToken) {
        remotePermissions?.addMembers == true && remotePermissions?.approveNewMembers != true
    } else {
        prefs.getBoolean("add_members", true)
    }
    LaunchedEffect(groupId, groupAccountKey, currentUsername) {
        if (!FynxBackendClient.hasAccessToken(context)) {
            remotePermissions = null
            permissionLoadError = null
            return@LaunchedEffect
        }
        val permissionsAccountKey = groupAccountKey
        FynxGroupRemoteClient.loadPermissions(context, groupId)
            .onSuccess { if (isCurrentGroupAccount(permissionsAccountKey)) { remotePermissions = it; permissionLoadError = null } }
            .onFailure {
                if (!isCurrentGroupAccount(permissionsAccountKey)) return@onFailure
                remotePermissions = null
                permissionLoadError = "Group permissions could not be loaded. Reconnect and retry."
            }
    }
    val senderAvatarUris = remember(groupId, groupAccountKey) { mutableStateMapOf<String, String?>() }
    val messageListState = externalMessageListState ?: rememberLazyListState()
    var observedGroupMessageIds by remember(groupId, groupAccountKey) { mutableStateOf<Set<String>>(emptySet()) }
    var observedGroupMessages by remember(groupId, groupAccountKey) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    val initialGroupPositionHandledState = externalInitialPositionHandled ?: remember(groupId, groupAccountKey) { mutableStateOf(false) }
    var initialGroupMessagePositionHandled by initialGroupPositionHandledState
    var unreadIncomingCount by remember(groupId, groupAccountKey) { mutableIntStateOf(0) }
    val isNearLatestGroupMessage by remember(messageListState) {
        derivedStateOf {
            val total = messageListState.layoutInfo.totalItemsCount
            val lastVisible = messageListState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
            total == 0 || lastVisible >= total - 2
        }
    }
    val senderUsernames = remember(messages) { messages.mapNotNull { it.senderUsername?.trim()?.takeIf { name -> name.isNotBlank() } }.distinct() }
    LaunchedEffect(groupId, groupAccountKey, senderUsernames) {
        senderUsernames.forEach { username ->
            if (!senderAvatarUris.containsKey(username)) {
                FynxProfileRemoteClient.get(context, username).onSuccess { profile ->
                    senderAvatarUris[username] = profile.profilePhotoMediaId?.takeIf { it.isNotBlank() }?.let { "/api/media/$it" }
                }.onFailure {
                    senderAvatarUris[username] = null
                }
            }
        }
    }
    LaunchedEffect(groupId, groupAccountKey, currentGroup?.id) {
        val selected = currentGroup ?: return@LaunchedEffect
        if (!isCurrentGroupAccount(groupAccountKey)) return@LaunchedEffect
        runCatching {
            suspend fun refreshGroupMessages(showError: Boolean) {
                FynxGroupRemoteClient.loadMessagePage(context, groupId)
                    .onSuccess { page ->
                        if (!isCurrentGroupAccount(groupAccountKey)) return@onSuccess
                        val mappedRemoteMessages = page.messages.mapIndexedNotNull { index, item ->
                            runCatching {
                                FynxGroupRemoteClient.toChatMessage(item, currentUsername, FynxBackendClient.baseUrl(context))
                            }.getOrNull()?.let { message ->
                                if (message.id.isBlank()) message.copy(id = "group-remote-" + index + "-" + message.timestamp) else message
                            }
                        }
                        val remoteMessages = if (page.supportsReadReceipts) {
                            applyGroupReadReceiptUpdates(mappedRemoteMessages, page.messages.associate { it.id to it.readBy })
                        } else mappedRemoteMessages.map { it.copy(readBy = emptyList()) }
                        val pageHistoryScope = page.historyScope
                        val authorizedIdsForScope = if (
                            authorizedGroupHistoryScope != null && pageHistoryScope != "UNKNOWN" &&
                            authorizedGroupHistoryScope != pageHistoryScope
                        ) emptySet() else latestAuthorizedOlderGroupMessageIds
                        if (pageHistoryScope != "UNKNOWN") authorizedGroupHistoryScope = pageHistoryScope
                        val authorizedIdsIncludingCurrentPage = authorizedIdsForScope + remoteMessages.map { it.id }
                        authorizedOlderGroupMessageIds = authorizedIdsIncludingCurrentPage
                        // This effect outlives multiple recompositions. Read the latest
                        // snapshot so an in-flight refresh cannot drop a newly queued message.
                        val mergedMessages = mergeGroupMessageRefresh(
                            latestMessages,
                            remoteMessages,
                            authorizedIdsIncludingCurrentPage
                        )
                        messages = mergedMessages
                        hasMoreGroupHistory = page.hasMore
                        val incomingIds = remoteMessages.filter { !it.fromMe }.map { it.id }.takeLast(100)
                        if (page.supportsReadReceipts && incomingIds.isNotEmpty()) {
                            FynxGroupRemoteClient.markMessagesRead(context, groupId, incomingIds).onSuccess { readUpdates ->
                                if (!isCurrentGroupAccount(groupAccountKey)) return@onSuccess
                                val withReceipts = applyGroupReadReceiptUpdates(latestMessages, readUpdates.associate { it.id to it.readBy })
                                messages = withReceipts
                                withContext(Dispatchers.IO) { if (isCurrentGroupAccount(groupAccountKey)) FynxChatStore.save(context, "group_$groupId", withReceipts) }
                            }
                        }
                        if (showError) syncMessage = null
                        runCatching {
                            withContext(Dispatchers.IO) {
                                FynxChatStore.save(context, "group_$groupId", mergedMessages)
                            }
                        }.onFailure { if (showError) syncMessage = "Your group messages could not be saved locally. Please try again." }
                    }
                    .onFailure { error ->
                        if (!isCurrentGroupAccount(groupAccountKey)) return@onFailure
                        if (FynxBackendClient.isAccessDeniedOrMissing(error)) {
                            withContext(Dispatchers.IO) {
                                if (isCurrentGroupAccount(groupAccountKey)) {
                                    FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                }
                            }
                            if (!isCurrentGroupAccount(groupAccountKey)) return@onFailure
                            messages = emptyList()
                            android.widget.Toast.makeText(
                                context,
                                "You no longer have access to this group.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            onBack()
                        } else if (showError && FynxBackendClient.hasAccessToken(context)) {
                            syncMessage = "Group messages could not sync yet. Check your connection and retry."
                        }
                    }
            }

            FynxGroupRemoteClient.syncGroup(context, selected)
                .onFailure {
                    if (FynxBackendClient.hasAccessToken(context)) syncMessage = "Group messages could not sync yet. Check your connection and retry."
                }

            refreshGroupMessages(showError = true)

            while (true) {
                kotlinx.coroutines.delay(10_000)
                if (FynxBackendClient.hasAccessToken(context)) {
                    refreshGroupMessages(showError = false)
                    if (FynxBackendClient.hasAccessToken(context)) {
                        FynxGroupRemoteClient.loadPermissions(context, groupId)
                            .onSuccess { remotePermissions = it; permissionLoadError = null }
                            .onFailure {
                                remotePermissions = null
                                permissionLoadError = "Group permissions could not be loaded. Reconnect and retry."
                            }
                    }
                }
            }
        }.onFailure {
            if (FynxBackendClient.hasAccessToken(context)) {
                syncMessage = "This group conversation could not load yet. Check your connection and retry."
            }
        }
    }
    // Realtime is the fast path; the periodic REST refresh above remains a recovery path.
    LaunchedEffect(groupId, groupAccountKey, currentUsername) {
        if (!FynxBackendClient.hasAccessToken(context) || !isCurrentGroupAccount(groupAccountKey)) return@LaunchedEffect
        val realtime = FynxRealtimeClient(
            context = context,
            onMessage = {},
            onEvent = { event ->
                if (isCurrentGroupAccount(groupAccountKey) && event is FynxRealtimeClient.Event.GroupMessage && event.groupId == groupId) {
                    val remote = FynxGroupRemoteClient.fromRealtimeMessage(event.messageJson)
                    if (remote != null) {
                        scope.launch {
                            if (!isCurrentGroupAccount(groupAccountKey)) return@launch
                            val incoming = FynxGroupRemoteClient.toChatMessage(
                                remote,
                                currentUsername,
                                FynxBackendClient.baseUrl(context)
                            )
                            val now = System.currentTimeMillis()
                            val unexpiredCurrent = latestMessages.filter { it.expiresAt == null || it.expiresAt > now }
                            if (incoming.expiresAt != null && incoming.expiresAt <= now) {
                                messages = unexpiredCurrent
                                withContext(Dispatchers.IO) {
                                    if (isCurrentGroupAccount(groupAccountKey)) FynxChatStore.save(context, "group_$groupId", unexpiredCurrent)
                                }
                                return@launch
                            }
                            val isNewIncoming = !incoming.fromMe && unexpiredCurrent.none { it.id == incoming.id }
                            val merged = (unexpiredCurrent.filterNot { it.id == incoming.id } + incoming)
                                .distinctBy { it.id }
                                .sortedBy { it.timestamp }
                            if (!isCurrentGroupAccount(groupAccountKey)) return@launch
                            messages = merged
                            withContext(Dispatchers.IO) {
                                if (isCurrentGroupAccount(groupAccountKey)) FynxChatStore.save(context, "group_$groupId", merged)
                            }
                            if (!incoming.fromMe) {
                                FynxGroupRemoteClient.markMessagesRead(context, groupId, listOf(incoming.id)).onSuccess { readUpdates ->
                                    if (!isCurrentGroupAccount(groupAccountKey)) return@onSuccess
                                    val byId = readUpdates.associateBy { it.id }
                                    val withReceipts = messages.map { message -> byId[message.id]?.let { message.copy(readBy = it.readBy) } ?: message }
                                    messages = withReceipts
                                    withContext(Dispatchers.IO) { if (isCurrentGroupAccount(groupAccountKey)) FynxChatStore.save(context, "group_$groupId", withReceipts) }
                                }
                            }
                            if (isNewIncoming && groupNotificationsEnabled && !groupMuted) {
                                FynxInteractionSound.play(context, FynxInteractionSound.Event.GROUP_MESSAGE_RECEIVED)
                            }
                            syncMessage = null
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

    LaunchedEffect(messages, groupLoadComplete, searchQuery) {
        if (!groupLoadComplete) return@LaunchedEffect
        val currentIds = messages.mapTo(mutableSetOf()) { it.id }
        val newlyObserved = messages.filter { it.id !in observedGroupMessageIds }
        val ackIds = newlyObserved.mapNotNull { findFynxAcknowledgedPendingMessageId(observedGroupMessages, it, currentIds) }.toSet()
        val latestPriorTimestamp = observedGroupMessages.maxOfOrNull { it.timestamp } ?: Long.MIN_VALUE
        val liveArrivals = if (observedGroupMessageIds.isEmpty()) emptyList() else newlyObserved.filter {
            it.id !in ackIds && it.timestamp > latestPriorTimestamp
        }
        observedGroupMessageIds = currentIds
        observedGroupMessages = messages
        kotlinx.coroutines.delay(60L)
        if (searchQuery.isNotBlank()) {
            liveArrivals.filter { !it.fromMe }.forEach {
                unreadIncomingCount += decideFynxConversationScroll(
                    FynxConversationListMutation.INCOMING_MESSAGE, isNearLatestGroupMessage, true, true
                ).unreadMessageDelta
            }
            if (messageListState.layoutInfo.totalItemsCount > 0) messageListState.scrollToItem(0)
            return@LaunchedEffect
        }
        if (!initialGroupMessagePositionHandled) {
            if (messages.isNotEmpty()) {
                val decision = decideFynxConversationScroll(FynxConversationListMutation.INITIAL_LOAD, false, false, false)
                if (decision.action == FynxConversationScrollAction.FOLLOW_LATEST) {
                    val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
                    if (lastIndex >= 0) messageListState.scrollToItem(lastIndex)
                }
                if (decision.clearUnreadCount) unreadIncomingCount = 0
                initialGroupMessagePositionHandled = true
            }
            return@LaunchedEffect
        }
        if (liveArrivals.isEmpty()) return@LaunchedEffect
        val totalItems = messageListState.layoutInfo.totalItemsCount
        val lastVisible = messageListState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
        val nearLatestBeforeAppend = totalItems == 0 || lastVisible >= totalItems - liveArrivals.size - 2
        var shouldFollowLatest = false
        liveArrivals.sortedBy { it.timestamp }.forEach { arrival ->
            val mutation = if (arrival.fromMe) FynxConversationListMutation.OUTGOING_MESSAGE else FynxConversationListMutation.INCOMING_MESSAGE
            val decision = decideFynxConversationScroll(mutation, nearLatestBeforeAppend, true, false)
            unreadIncomingCount += decision.unreadMessageDelta
            if (decision.clearUnreadCount) unreadIncomingCount = 0
            if (decision.action == FynxConversationScrollAction.FOLLOW_LATEST) shouldFollowLatest = true
        }
        if (shouldFollowLatest) {
            val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) messageListState.animateScrollToItem(lastIndex)
        }
    }
    LaunchedEffect(isNearLatestGroupMessage, searchQuery) {
        if (shouldClearFynxUnreadCount(isNearLatestGroupMessage, searchQuery.isNotBlank())) {
            unreadIncomingCount = 0
        }
    }

    if (!groupLoadComplete || selectedGroup == null) {
        FynxTheme {
            Column(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        if (!groupLoadComplete) "Opening group…" else "Group unavailable",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        if (!groupLoadComplete) "Loading group conversation…" else "No messages here yet",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
                if (groupLoadComplete) {
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Message…") },
                        singleLine = true
                    )
                }
            }
        }
        return
    }

    if (showPulse && selectedGroup != null) {
        FynxGroupPulseSheet(group = selectedGroup, messages = messages, onDismiss = { showPulse = false }) {
            showPulse = false
            val pinned = messages.lastOrNull { it.pinned }
            val index = pinned?.let { p -> messages.indexOfFirst { it.id == p.id } } ?: -1
            if (index >= 0) scope.launch { messageListState.animateScrollToItem(index) }
        }
    }

    if (showSettings && selectedGroup != null) { FynxGroupSettingsPanel(groupId = selectedGroup.id, groupName = selectedGroup.name, isAdmin = isAdmin, onBack = { currentGroup = FynxGroupsStore.load(context, groupAccountKey.takeUnless { it == "signed_out" }).firstOrNull { it.id == groupId }; groupNotificationsEnabled = FynxConversationPreferences.groupNotifications(context, groupId); groupMuted = FynxConversationPreferences.groupMuted(context, groupId); showSettings = false }, onClearHistory = { messages = emptyList() }); return }
    FynxGroupWallpaperBackground(groupId = groupId, modifier = Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            color = glassPalette.backgroundMid.copy(alpha = 0.78f),
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(1.dp, glassPalette.bubbleRim.copy(alpha = 0.42f)),
            tonalElevation = 0.dp
        ) {
            Row(
                Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.ArrowBack, "Back", tint = glassPalette.messageText, modifier = Modifier.size(22.dp))
                }
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Open group info") { showGroupInfo = true },
                    contentAlignment = Alignment.Center
                ) {
                    if (selectedGroup?.groupPhotoMediaId.isNullOrBlank()) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF007FFF)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Group, "Group", tint = Color.White)
                        }
                    } else {
                        FynxRemoteProfileAvatar(selectedGroup?.groupPhotoMediaId, groupTitle, Modifier.fillMaxSize())
                    }
                }
                Column(
                    Modifier.weight(1f).padding(start = 9.dp)
                        .clickable(role = Role.Button, onClickLabel = "Open group info") { showGroupInfo = true }
                ) {
                    Text(groupTitle, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = glassPalette.messageText, maxLines = 1)
                    Text("${selectedGroup?.members?.size ?: 0} members", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted, maxLines = 1)
                }
                IconButton(
                    onClick = { searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(if (searchOpen) Icons.Default.Close else Icons.Default.Search, contentDescription = if (searchOpen) "Close group search" else "Search group messages", tint = glassPalette.messageText, modifier = Modifier.size(21.dp))
                }
                Box {
                    IconButton(onClick = { showMore = true }, enabled = selectedGroup != null, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.MoreVert, "More", tint = glassPalette.messageText, modifier = Modifier.size(21.dp))
                    }
                    DropdownMenu(
                        expanded = showMore,
                        onDismissRequest = { showMore = false },
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xF212161F))
                    ) {
                        DropdownMenuItem(text = { Text("Catch Me Up") }, onClick = { showMore = false; showCatchMeUp = true }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                        DropdownMenuItem(text = { Text("Conversation Moments") }, onClick = { showMore = false; showConversationMoments = true }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                        DropdownMenuItem(text = { Text("Group Pulse") }, onClick = { showMore = false; showPulse = true }, leadingIcon = { Icon(Icons.Default.Group, null) })
                        DropdownMenuItem(text = { Text("Members") }, onClick = { showMore = false; showMembers = true }, leadingIcon = { Icon(Icons.Default.Group, null) })
                        DropdownMenuItem(text = { Text("Group tools") }, onClick = { showMore = false; showTools = true }, leadingIcon = { Icon(Icons.Default.Build, null) })
                        DropdownMenuItem(text = { Text("Group settings") }, onClick = { showMore = false; showSettings = true }, leadingIcon = { Icon(Icons.Default.Settings, null) })
                        HorizontalDivider(color = Color.White.copy(alpha = .12f))
                        DropdownMenuItem(text = { Text(if (groupNotificationsEnabled) "Mute notifications" else "Turn on notifications") }, onClick = { groupNotificationsEnabled = !groupNotificationsEnabled; FynxConversationPreferences.setGroupNotifications(context, groupId, groupNotificationsEnabled); showMore = false }, leadingIcon = { Icon(Icons.Default.Notifications, null) })
                        DropdownMenuItem(text = { Text(if (groupMuted) "Unmute this group" else "Mute this group") }, onClick = { groupMuted = !groupMuted; FynxConversationPreferences.setGroupMuted(context, groupId, groupMuted); showMore = false }, leadingIcon = { Icon(Icons.Default.Notifications, null) })
                        HorizontalDivider(color = Color.White.copy(alpha = .12f))
                        DropdownMenuItem(
                            text = { Text(if (isGroupOwner) "Transfer ownership & leave" else "Leave group") },
                            onClick = {
                                showMore = false
                                leaveGroupError = null
                                transferTargetUsername = ""
                                showLeaveGroupDialog = true
                            },
                            leadingIcon = { Icon(Icons.Default.ArrowBack, null, tint = Color(0xFFFF8A8A)) }
                        )
                    }
                }
            }
        }
        val normalizedGroupSearchQuery = searchQuery.trim().replace(Regex("\\s+")," ")
        val visibleMessages = when {
            normalizedGroupSearchQuery.isBlank() -> messages
            normalizedGroupSearchQuery.length < 2 -> emptyList()
            remoteGroupSearchResults != null -> remoteGroupSearchResults.orEmpty()
            else -> messages.filter { it.text.contains(normalizedGroupSearchQuery, true) }
        }
        val pinnedMessage = messages.lastOrNull { it.pinned }
        if (searchOpen) OutlinedTextField(
            value = searchQuery,
            onValueChange = { if (it.length <= 100) searchQuery = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            placeholder = { Text("Search group messages…") }
        )
        if (searchOpen && remoteGroupSearchError != null) {
            Text(remoteGroupSearchError.orEmpty(), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (searchOpen && remoteGroupSearchLoading && remoteGroupSearchResults == null) {
            Text("Searching group history…", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        pinnedMessage?.let { pinned ->
            Surface(onClick = { searchQuery = ""; val index = messages.indexOfFirst { it.id == pinned.id }; if (index >= 0) scope.launch { messageListState.animateScrollToItem(index) } }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = Color(0xCC12161F), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Color.White.copy(alpha = .12f)) ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PushPin, "Pinned message", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) { Text("Pinned message", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary); Text(pinned.text.ifBlank { "Media message" }, maxLines = 1, style = MaterialTheme.typography.bodySmall) }
                    Icon(Icons.Default.ChevronRight, "Open pinned message", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        permissionLoadError?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        syncMessage?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        val unsentCount = messages.count { it.fromMe && !it.delivered }
        if (unsentCount > 0) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (unsentCount == 1) "1 group message is still unsent." else "$unsentCount group messages are still unsent.",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                TextButton(enabled = !sending, onClick = {
                    if (!sending) {
                        sending = true
                        scope.launch {
                            val pendingMessages = messages.filter { it.fromMe && !it.delivered }
                            var failedCount = 0
                            var lastError: String? = null
                            val requestAccountKey = groupAccountKey
                            val requestToken = FynxBackendClient.accessToken(context)
                            val chatKey = "group_$groupId"
                            for (failedMessage in pendingMessages) {
                                if (!isCurrentGroupAccount(requestAccountKey)) break
                                val sendingMessage = failedMessage.copy(
                                    messagePayload = failedMessage.messagePayload + ("deliveryState" to "sending")
                                )
                                messages = messages.map { if (it.id == failedMessage.id) sendingMessage else it }
                                val markedSending = withContext(Dispatchers.IO) {
                                    FynxChatStore.updateDeliveryStateDurably(context, chatKey, failedMessage.id, "sending", sendingMessage)
                                }
                                if (!markedSending) {
                                    failedCount += 1
                                    lastError = "A saved message could not be prepared for retry. It remains in the conversation."
                                    continue
                                }
                                FynxGroupRemoteClient.sendMessage(context, groupId, sendingMessage, requestAccountKey, requestToken)
                                    .onSuccess { remote ->
                                        if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                                        val serverMessage = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                                        val committed = withContext(Dispatchers.IO) {
                                            FynxChatStore.replaceMessageDurably(context, chatKey, failedMessage.id, serverMessage)
                                        }
                                        if (committed) {
                                            messages = messages.map { if (it.id == failedMessage.id) serverMessage else it }
                                            failedMessage.attachmentUri?.let { deletePendingGroupAttachment(context, it) }
                                        } else {
                                            val pending = failedMessage.copy(messagePayload = failedMessage.messagePayload + ("deliveryState" to "pending"))
                                            messages = messages.map { if (it.id == failedMessage.id) pending else it }
                                            withContext(Dispatchers.IO) {
                                                FynxChatStore.updateDeliveryStateDurably(context, chatKey, failedMessage.id, "pending", pending)
                                            }
                                            failedCount += 1
                                            lastError = "A message was accepted but its local confirmation is still pending."
                                        }
                                    }
                                    .onFailure { error ->
                                        if (!isCurrentGroupAccount(requestAccountKey)) return@onFailure
                                        val state = if (FynxBackendClient.isOfflineQueueableFailure(error)) "pending" else "failed"
                                        val failedOrPending = failedMessage.copy(messagePayload = failedMessage.messagePayload + ("deliveryState" to state))
                                        val next = messages.map { if (it.id == failedMessage.id) failedOrPending else it }
                                        messages = next
                                        withContext(Dispatchers.IO) { FynxChatStore.saveDurably(context, chatKey, next) }
                                        failedCount += 1
                                        lastError = if (state == "failed") {
                                            "Some messages failed permanently. Correct the issue and tap Retry again."
                                        } else {
                                            "Some messages are still offline. Your saved messages remain here; reconnect and retry."
                                        }
                                    }
                            }
                            if (!isCurrentGroupAccount(requestAccountKey)) return@launch
                            syncMessage = if (failedCount == 0) null else
                                lastError ?: "${failedCount} group message(s) are still unsent. Check your connection and retry."
                            sending = false
                        }
                    }
                }) { Text(if (unsentCount == 1) "Retry" else "Retry all") }
            }
        }
        if (!canSendMessages) Text("Only admins can send messages in this group.", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = messageListState, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (normalizedGroupSearchQuery.isNotBlank() && remoteGroupSearchHasMore && remoteGroupSearchResults != null) {
                item(key = "group-search-load-older") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(enabled = !remoteGroupSearchLoading, onClick = { loadOlderGroupSearchResults() }) {
                            Text(if (remoteGroupSearchLoading) "Loading more matches…" else "Load older matching messages")
                        }
                    }
                }
            }
            if (normalizedGroupSearchQuery.isNotBlank() && visibleMessages.isEmpty() && !remoteGroupSearchLoading) {
                item(key = "group-search-no-results") {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (normalizedGroupSearchQuery.length < 2) "Enter at least two characters to search."
                            else "No matching messages found in this group.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            if (hasMoreGroupHistory && normalizedGroupSearchQuery.isBlank()) {
                item(key = "group-load-older") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(
                            enabled = !loadingOlderGroupHistory,
                            onClick = {
                                val oldest = messages.firstOrNull { it.delivered } ?: return@TextButton
                                loadingOlderGroupHistory = true
                                scope.launch {
                                    val requestAccountKey = groupAccountKey
                                    if (!isCurrentGroupAccount(requestAccountKey)) return@launch
                                    FynxGroupRemoteClient.loadMessagePage(context, groupId, oldest.let {
                                        FynxGroupRemoteClient.RemoteMessage(
                                            it.id,it.text,it.senderUsername.orEmpty(),it.timestamp,it.mediaId,it.attachmentType,it.attachmentUri,
                                            it.replyToId,it.reaction,it.edited,false,it.pinned
                                        )
                                    }).onSuccess { page ->
                                        if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                                        val mappedOlder = page.messages.map { FynxGroupRemoteClient.toChatMessage(it,currentUsername,FynxBackendClient.baseUrl(context)) }
                                        val older = if (page.supportsReadReceipts) applyGroupReadReceiptUpdates(mappedOlder, page.messages.associate { it.id to it.readBy })
                                            else mappedOlder.map { it.copy(readBy = emptyList()) }
                                        val pageHistoryScope = page.historyScope
                                        val authorizedIdsForScope = if (
                                            authorizedGroupHistoryScope != null && pageHistoryScope != "UNKNOWN" &&
                                            authorizedGroupHistoryScope != pageHistoryScope
                                        ) emptySet() else latestAuthorizedOlderGroupMessageIds
                                        if (pageHistoryScope != "UNKNOWN") authorizedGroupHistoryScope = pageHistoryScope
                                        val nowAuthorized = authorizedIdsForScope + older.map { it.id }
                                        authorizedOlderGroupMessageIds = nowAuthorized
                                        messages = mergeGroupMessageRefresh(messages, older, nowAuthorized)
                                        hasMoreGroupHistory = page.hasMore
                                        val incomingOlderIds = older.filter { !it.fromMe }.map { it.id }.takeLast(100)
                                        if (incomingOlderIds.isNotEmpty()) {
                                            FynxGroupRemoteClient.markMessagesRead(context, groupId, incomingOlderIds).onSuccess { readUpdates ->
                                                if (!isCurrentGroupAccount(requestAccountKey)) return@onSuccess
                                                val byId = readUpdates.associateBy { it.id }
                                                messages = messages.map { message -> byId[message.id]?.let { message.copy(readBy = it.readBy) } ?: message }
                                            }
                                        }
                                        withContext(Dispatchers.IO) { if (isCurrentGroupAccount(requestAccountKey)) FynxChatStore.save(context,"group_$groupId",messages) }
                                    }.onFailure { if (isCurrentGroupAccount(requestAccountKey)) syncMessage = "Older group messages could not load. Reconnect and try again." }
                                    if (isCurrentGroupAccount(requestAccountKey)) loadingOlderGroupHistory = false
                                }
                            }
                        ) { Text(if (loadingOlderGroupHistory) "Loading older messages…" else "Load older messages") }
                    }
                }
            }
            if (visibleMessages.isEmpty() && searchQuery.isBlank()) {
                item(key = "fynx-empty-group") {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 340.dp)) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) { Icon(Icons.Default.Group, "Group", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)) }
                                Spacer(Modifier.height(14.dp))
                                Text("No messages here yet…", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.height(5.dp))
                                Text("Start the conversation in " + groupTitle + ".", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(visibleMessages, key = { _, item -> item.id }) { messageIndex, message ->
                    val previousVisibleMessage = visibleMessages.getOrNull(messageIndex - 1)
                    val showSenderHeader = shouldShowGroupSenderHeader(previousVisibleMessage, message)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.fromMe) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
                        if (!message.fromMe) {
                            if (showSenderHeader) {
                                FynxAvatar(
                                    message.senderName?.takeIf { it.isNotBlank() } ?: message.senderUsername ?: "Group member",
                                    Modifier.size(32.dp).clickable(role = Role.Button, onClickLabel = "Open group member profile") {
                                        message.senderUsername?.takeIf { it.isNotBlank() }?.let(onOpenProfile)
                                    },
                                    ownerUsername = message.senderUsername
                                )
                            } else {
                                Spacer(Modifier.width(32.dp))
                            }
                        }
                        Column(horizontalAlignment = if (message.fromMe) Alignment.End else Alignment.Start) {
                            if (!message.fromMe && showSenderHeader) {
                                Text(
                                    message.senderName?.takeIf { it.isNotBlank() } ?: message.senderUsername?.let { "@${it.removePrefix("@")}" } ?: "Group member",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                    color = glassPalette.messageMuted,
                                    modifier = Modifier.padding(start = 3.dp, bottom = 2.dp).clickable(
                                        enabled = !message.senderUsername.isNullOrBlank(),
                                        role = Role.Button,
                                        onClickLabel = "Open group member profile"
                                    ) { message.senderUsername?.takeIf { it.isNotBlank() }?.let(onOpenProfile) }
                                )
                            }
                            Box {
                            val mediaOnly = message.attachmentUri != null && message.text.isBlank() && message.attachmentType in setOf("image", "video", "video_note")
                            val bubbleShape = RoundedCornerShape(15.dp)
                            val bubbleBrush = fynxGlassMessageBubbleBrush(glassPalette, message.fromMe, bubbleTransparency, bubbleGradient)
                            Surface(
                                color = Color.Transparent,
                                contentColor = glassPalette.messageText,
                                shape = if (mediaOnly) RoundedCornerShape(0.dp) else bubbleShape,
                                border = if (mediaOnly) null else BorderStroke(0.7.dp, glassPalette.bubbleRim.copy(alpha = (bubbleLighting * bubbleTransparency).coerceIn(0f, 1f))),
                                tonalElevation = 0.dp,
                                modifier = Modifier.widthIn(max = messageBubbleMaxWidth)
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
                                    .combinedClickable(onClick = { /* Ordinary taps do not open the message action menu. */ }, onLongClick = { reactionMessageId = message.id })
                            ) {
                                Column(Modifier.padding(horizontal = if (mediaOnly) 0.dp else 7.dp, vertical = if (mediaOnly) 0.dp else 4.dp)) {
                                    if (message.replyToId != null) {
                                        val replied = messages.firstOrNull { it.id == message.replyToId }
                                        Column(
                                            Modifier
                                                .padding(bottom = 5.dp)
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                        ) {
                                            Text(
                                                replied?.senderUsername?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "Original message",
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
                                if (message.attachmentUri != null && message.attachmentType == "gif") {
                                    FynxRemoteMedia(
                                        mediaUrl = message.attachmentUri,
                                        type = "gif",
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                                        autoPlay = true,
                                        allowImagePreview = true,
                                        allowVideoPreview = false,
                                        expiresAt = message.expiresAt
                                    )
                                } else if (message.messageType == "sticker" && message.messagePayload["emoji"] != null) {
                                    Surface(color = Color.Transparent) {
                                        Text(
                                            message.messagePayload["emoji"].orEmpty(),
                                            style = MaterialTheme.typography.displayMedium,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                }
                                if (message.attachmentUri != null && message.attachmentType != "gif") {
                                    if (message.attachmentType == "audio") FynxRemoteAudio(
                                        message.attachmentUri,
                                        Modifier.fillMaxWidth(),
                                        message.voiceDurationMs.takeIf { it > 0L }
                                    )
                                    else if (message.attachmentType == "video_note") {
                                        Box(Modifier.size(170.dp).clip(CircleShape)) {
                                            FynxRemoteMedia(message.attachmentUri, "video", Modifier.fillMaxSize(), rounded = false, loopVideo = true, autoPlay = false, allowImagePreview = true, allowVideoPreview = true, autoSaveToGallery = FynxConversationPreferences.groupSaveMedia(context, groupId) && !message.fromMe, expiresAt = message.expiresAt)
                                            Surface(color = Color.Black.copy(alpha = 0.46f), shape = CircleShape, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) { Text("Video note", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
                                        }
                                    } else if (message.attachmentType == "document") {
                                        FynxRemoteDocument(
                                            message.attachmentUri,
                                            Modifier.padding(bottom = if (message.text.isBlank()) 0.dp else 5.dp)
                                        )
                                    } else FynxRemoteMedia(message.attachmentUri, message.attachmentType ?: "image", Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(bottom = if (message.text.isBlank()) 0.dp else 5.dp), autoPlay = false, autoSaveToGallery = FynxConversationPreferences.groupSaveMedia(context, groupId) && !message.fromMe, expiresAt = message.expiresAt)
                                }
                                if (message.messageType == "gif" && message.messagePayload["provider"] == "giphy") {
                                    val giphyId = message.messagePayload["giphyId"].orEmpty()
                                    if (giphyId.matches(Regex("^[A-Za-z0-9_-]{1,80}$")) && message.attachmentUri == null) {
                                        FynxRemoteMedia(
                                            mediaUrl = "/api/gifs/media/$giphyId",
                                            type = "gif",
                                            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                                            autoPlay = true,
                                            allowImagePreview = true,
                                            allowVideoPreview = false,
                                            expiresAt = message.expiresAt
                                        )
                                    }
                                } else if (message.messageType == "location") {
                                    val latitude = message.messagePayload["latitude"]?.toDoubleOrNull()
                                    val longitude = message.messagePayload["longitude"]?.toDoubleOrNull()
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.LocationOn, "Location", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                                                Spacer(Modifier.width(10.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text("Current location", style = MaterialTheme.typography.titleSmall)
                                                    if (latitude != null && longitude != null) {
                                                        Text(String.format(java.util.Locale.US, "%.5f, %.5f", latitude, longitude), style = MaterialTheme.typography.bodySmall)
                                                    } else {
                                                        Text("Location details unavailable", style = MaterialTheme.typography.bodySmall)
                                                    }
                                                }
                                            }
                                            if (latitude != null && longitude != null && latitude.isFinite() && longitude.isFinite() && kotlin.math.abs(latitude) <= 90.0 && kotlin.math.abs(longitude) <= 180.0) {
                                                TextButton(onClick = {
                                                    val mapUri = Uri.parse("geo:$latitude,$longitude?q=$latitude,$longitude")
                                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, mapUri)) }
                                                        .onFailure { syncMessage = "No map app could open this location." }
                                                }, modifier = Modifier.fillMaxWidth()) { Text("Open map") }
                                            }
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
                                                Icon(Icons.Default.Contacts, "Contact", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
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
                                                onError = { syncMessage = it }
                                            )
                                        }
                                    }
                                } else if (message.text.isNotBlank() && message.attachmentType != "audio") {
                                    val mentionText = buildFynxGroupMentionAnnotatedString(
                                        message.text,
                                        selectedGroup?.members?.map { it.username }.orEmpty(),
                                        MaterialTheme.colorScheme.primary
                                    )
                                    ClickableText(
                                        text = mentionText,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = glassPalette.messageText,
                                            fontSize = messageTextSizeSp.sp
                                        ),
                                        onClick = { offset ->
                                            mentionText.getStringAnnotations("fynx_group_mention", offset, offset)
                                                .firstOrNull()?.let { annotation -> onOpenProfile(annotation.item) }
                                        }
                                    )
                                }
                                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                    FynxConversationMessageMetadata(
                                        timestamp = formatMessageClock(message.timestamp),
                                        deliveryState = message.fynxDeliveryState(),
                                        timestampColor = glassPalette.messageMuted,
                                        deliveryColor = glassPalette.messageMuted,
                                        readColor = Color(0xFF007FFF),
                                        failedColor = MaterialTheme.colorScheme.error
                                    )
                                    if (message.fromMe && message.readBy.isNotEmpty()) {
                                        Spacer(Modifier.width(5.dp))
                                        Text("Seen by ${message.readBy.size}", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted)
                                    }
                                }
                                }
                            }
                            }
                            DropdownMenu(expanded = reactionMessageId == message.id, onDismissRequest = { reactionMessageId = null }) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    listOf("❤️","😂","👍","🙏","🔥","😮","😢","👏").forEach { emoji ->
                                        TextButton(onClick = {
                                            reactionMessageId = null
                                            scope.launch {
                                                FynxGroupRemoteClient.reactToMessage(context, groupId, message.id, if (message.reaction == emoji) null else emoji)
                                                    .onSuccess { remote -> val mapped = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context)); messages = messages.map { if (it.id == mapped.id) mapped else it }; FynxChatStore.save(context, "group_$groupId", messages) }
                                                    .onFailure { syncMessage = "Reaction could not be saved yet. Please try again." }
                                            }
                                        }, modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp)) { Text(emoji, style = MaterialTheme.typography.titleMedium) }
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                DropdownMenuItem(text = { Text("Reply") }, onClick = { replyToId = message.id; editingMessageId = null; reactionMessageId = null }, leadingIcon = { Icon(Icons.Default.Reply, null) })
                                if (message.fromMe && message.text.isNotBlank() && !message.deleted) {
                                    DropdownMenuItem(text = { Text("Edit") }, onClick = {
                                        editingMessageId = message.id
                                        replyToId = null
                                        text = message.text
                                        reactionMessageId = null
                                    }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                                }
                                DropdownMenuItem(text = { Text("Copy") }, enabled = message.text.isNotBlank(), onClick = {
                                    val clip = android.content.ClipData.newPlainText("FYNX message", message.text)
                                    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
                                    reactionMessageId = null
                                }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                                
                                DropdownMenuItem(text = { Text(if (message.pinned) "Unpin" else "Pin") }, onClick = {
                                    scope.launch {
                                        FynxGroupRemoteClient.setPinned(context, groupId, message.id, !message.pinned)
                                            .onSuccess { remote -> val mapped = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context)); messages = messages.map { if (it.id == mapped.id) mapped else it }; FynxChatStore.save(context, "group_$groupId", messages); reactionMessageId = null }
                                            .onFailure { syncMessage = "Message pin could not be updated yet. Please try again." }
                                    }
                                }, leadingIcon = { Icon(Icons.Default.PushPin, null) })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = {
                                    scope.launch {
                                        FynxGroupRemoteClient.deleteMessage(context, groupId, message.id)
                                            .onSuccess { remote -> val mapped = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context)); messages = messages.map { if (it.id == mapped.id) mapped else it }; FynxChatStore.save(context, "group_$groupId", messages); reactionMessageId = null }
                                            .onFailure { syncMessage = "Message could not be deleted yet. Please try again." }
                                    }
                                }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                            }
                        }
                    }                }
            }
        }
        val lastMessageIndex = messageListState.layoutInfo.totalItemsCount - 1
        val lastVisibleMessageIndex = messageListState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
        if (lastMessageIndex > 0 && lastVisibleMessageIndex < lastMessageIndex - 1) {
            Surface(
                onClick = { scope.launch { messageListState.animateScrollToItem(lastMessageIndex) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp).size(46.dp),
                shape = CircleShape,
                color = Color(0xE612161F),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                shadowElevation = 8.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.KeyboardArrowDown, "Scroll to latest messages", tint = Color.White, modifier = Modifier.size(27.dp))
                }
            }
        }
        }
        if (unreadIncomingCount > 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = {
                    searchOpen = false
                    searchQuery = ""
                    unreadIncomingCount = 0
                    scope.launch {
                        val lastIndex = messageListState.layoutInfo.totalItemsCount - 1
                        if (lastIndex >= 0) messageListState.animateScrollToItem(lastIndex)
                    }
                }) { Text("$unreadIncomingCount new messages · Jump to latest") }
            }
        }
        if (showEmojiPanel && canSendMessages) {
            FynxChatEmojiPanel(
                onEmojiSelected = { emoji -> text += emoji; showEmojiPanel = false },
                onStickerSelected = { sticker ->
                    showEmojiPanel = false
                    val stickerMessage = ChatMessage(
                        text = "Sticker",
                        fromMe = true,
                        id = UUID.randomUUID().toString(),
                        delivered = false,
                        read = false,
                        messageType = "sticker",
                        messagePayload = mapOf("emoji" to sticker, "pack" to "FYNX Essentials")
                    )
                    val accountKey = groupAccountKey
                    val token = FynxBackendClient.accessToken(context)
                    val optimistic = messages + stickerMessage.copy(messagePayload = stickerMessage.messagePayload + ("deliveryState" to "pending"))
                    messages = optimistic
                    sending = true
                    scope.launch {
                        val persisted = withContext(Dispatchers.IO) {
                            isCurrentGroupAccount(accountKey) && FynxChatStore.saveDurably(context, "group_$groupId", optimistic)
                        }
                        if (!persisted) {
                            if (isCurrentGroupAccount(accountKey)) {
                                messages = messages.filterNot { it.id == stickerMessage.id }
                                syncMessage = "Sticker could not be saved for retry. Please try again."
                                sending = false
                            }
                            return@launch
                        }
                        FynxGroupRemoteClient.sendMessage(context, groupId, stickerMessage, accountKey, token)
                            .onSuccess { remote ->
                                if (!isCurrentGroupAccount(accountKey)) return@onSuccess
                                val sent = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                                FynxChatStore.replaceMessageDurably(context, "group_$groupId", stickerMessage.id, sent)
                                messages = messages.map { if (it.id == stickerMessage.id) sent else it }
                            }
                            .onFailure {
                                if (isCurrentGroupAccount(accountKey)) {
                                    syncMessage = "Sticker not sent yet. It is saved; tap Retry to try again."
                                }
                            }
                        if (isCurrentGroupAccount(accountKey)) sending = false
                    }
                },
                onGifSelected = { giphyId, title ->
                    showEmojiPanel = false
                    val gifMessage = ChatMessage(
                        text = title.take(120).ifBlank { "GIF" },
                        fromMe = true,
                        id = UUID.randomUUID().toString(),
                        delivered = false,
                        read = false,
                        messageType = "gif",
                        messagePayload = mapOf("provider" to "giphy", "giphyId" to giphyId, "title" to title.take(120))
                    )
                    val accountKey = groupAccountKey
                    val token = FynxBackendClient.accessToken(context)
                    val optimistic = messages + gifMessage.copy(messagePayload = gifMessage.messagePayload + ("deliveryState" to "pending"))
                    messages = optimistic
                    sending = true
                    scope.launch {
                        val persisted = withContext(Dispatchers.IO) {
                            isCurrentGroupAccount(accountKey) && FynxChatStore.saveDurably(context, "group_$groupId", optimistic)
                        }
                        if (!persisted) {
                            if (isCurrentGroupAccount(accountKey)) {
                                messages = messages.filterNot { it.id == gifMessage.id }
                                syncMessage = "GIF could not be saved for retry. Please try again."
                                sending = false
                            }
                            return@launch
                        }
                        FynxGroupRemoteClient.sendMessage(context, groupId, gifMessage, accountKey, token)
                            .onSuccess { remote ->
                                if (!isCurrentGroupAccount(accountKey)) return@onSuccess
                                val sent = FynxGroupRemoteClient.toChatMessage(remote, currentUsername, FynxBackendClient.baseUrl(context))
                                FynxChatStore.replaceMessageDurably(context, "group_$groupId", gifMessage.id, sent)
                                messages = messages.map { if (it.id == gifMessage.id) sent else it }
                                syncMessage = null
                            }
                            .onFailure {
                                if (isCurrentGroupAccount(accountKey)) {
                                    syncMessage = "GIF not sent yet. It is saved; tap Retry to try again."
                                }
                            }
                        if (isCurrentGroupAccount(accountKey)) sending = false
                    }
                }
            )
        }
        val mentionSuggestions = remember(text, selectedGroup?.members) {
            val match = Regex("""(?:^|\s)@([A-Za-z0-9_.-]*)$""").find(text)
            val query = match?.groupValues?.getOrNull(1)?.lowercase()
            mentionQuery = query
            if (query == null || selectedGroup == null) emptyList()
            else selectedGroup.members
                .map { it.username.removePrefix("@").trim() }
                .filter { it.isNotBlank() && it.lowercase().contains(query) }
                .distinct()
                .take(6)
        }
        if (canSendMessages && mentionSuggestions.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                color = glassPalette.backgroundMid.copy(alpha = 0.98f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("Mention a member", modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp), color = glassPalette.doodleSecondary, style = MaterialTheme.typography.labelMedium)
                    mentionSuggestions.forEach { username ->
                        TextButton(
                            onClick = {
                                val current = text
                                val match = Regex("""(?:^|\s)@[A-Za-z0-9_.-]*$""").find(current)
                                text = if (match != null) current.removeRange(match.range).trimEnd() + " @$username " else current + " @$username "
                                mentionQuery = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                FynxAvatar(username, senderAvatarUris[username], Modifier.size(30.dp), ownerUsername = username)
                                Spacer(Modifier.width(8.dp))
                                Text("@$username", color = glassPalette.messageText, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        if (voiceRecording) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Recording voice message", tint = MaterialTheme.colorScheme.error)
                    Column(Modifier.weight(1f)) {
                        Text(if (voiceRecordingPaused) "Recording paused" else "Recording voice message", style = MaterialTheme.typography.labelMedium)
                        Text(formatFynxAudioTime(voiceRecordingElapsed), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { if (voiceRecordingPaused) resumeGroupVoiceRecording() else pauseGroupVoiceRecording() }) {
                        Text(if (voiceRecordingPaused) "Resume" else "Pause")
                    }
                    TextButton(onClick = { cancelGroupVoiceRecording() }) { Text("Cancel") }
                    Button(onClick = { finishGroupVoiceRecording() }, enabled = !sending) { Text("Send") }
                }
            }
        }
        Surface(color = glassPalette.backgroundMid.copy(alpha = 0.80f), contentColor = glassPalette.messageText, tonalElevation = 0.dp, shape = RoundedCornerShape(32.dp), border = BorderStroke(1.dp, glassPalette.bubbleRim.copy(alpha = 0.38f)), modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Column(Modifier.fillMaxWidth()) {
                if (showAttachmentMenu && canSendMessages) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color(0xF212161F),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = .12f))
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Share in group", style = MaterialTheme.typography.labelLarge, color = glassPalette.messageMuted)
                            // Two-column actions keep every label on one line on narrow phones.
                            // The previous three-column rows squeezed Gallery, Location and Contact.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    FynxGroupCameraPicker(context, onMediaSelected = { uri, type -> showAttachmentMenu = false; sendGroupAttachment(uri, type) })
                                    Text("Camera", style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                                }
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    FynxGroupCameraPicker(context, videoNoteMode = true, onMediaSelected = { uri, type -> showAttachmentMenu = false; sendGroupAttachment(uri, type) })
                                    Text("Video note", style = MaterialTheme.typography.labelMedium, color = Color(0xFFEF6C35), maxLines = 1)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showAttachmentMenu = false; groupMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, null, tint = Color(0xFF1685F8)); Spacer(Modifier.width(5.dp)); Text("Gallery", maxLines = 1, softWrap = false)
                                }
                                OutlinedButton(
                                    onClick = { showAttachmentMenu = false; groupDocumentPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    Icon(Icons.Default.AttachFile, null, tint = Color(0xFF8B6FF7)); Spacer(Modifier.width(5.dp)); Text("Files", maxLines = 1, softWrap = false)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showAttachmentMenu = false; groupLocationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    Icon(Icons.Default.LocationOn, null, tint = Color(0xFF00C99A)); Spacer(Modifier.width(5.dp)); Text("Location", maxLines = 1, softWrap = false)
                                }
                                OutlinedButton(
                                    onClick = { showAttachmentMenu = false; groupContactPicker.launch(android.content.Intent(android.content.Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    Icon(Icons.Default.Contacts, null, tint = Color(0xFF00A8E8)); Spacer(Modifier.width(5.dp)); Text("Contact", maxLines = 1, softWrap = false)
                                }
                            }
                            OutlinedButton(
                                onClick = { showAttachmentMenu = false; showPollsDirectly = true; showTools = true },
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Default.Poll, null, tint = Color(0xFFFFB938)); Spacer(Modifier.width(8.dp)); Text("Create poll", maxLines = 1)
                            }
                            Text("Group-specific sharing stays organized here so the message box remains simple.", style = MaterialTheme.typography.labelSmall, color = glassPalette.messageMuted)
                        }
                    }
                }
                if (editingMessageId != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Editing message", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = glassPalette.doodleSecondary)
                        TextButton(enabled = !sending, onClick = { editingMessageId = null; text = "" }) { Text("Cancel") }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(enabled = canSendMessages, onClick = { showAttachmentMenu = !showAttachmentMenu; showEmojiPanel = false }, modifier = Modifier.size(50.dp)) {
                        Icon(if (showAttachmentMenu) Icons.Default.Close else Icons.Default.Add, if (showAttachmentMenu) "Close attachments" else "Add attachment", Modifier.size(25.dp))
                    }
                    IconButton(enabled = canSendMessages, onClick = { showEmojiPanel = !showEmojiPanel; showAttachmentMenu = false }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.EmojiEmotions, "Emoji", Modifier.size(23.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        enabled = canSendMessages,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(if (canSendMessages) "Message..." else "Messaging is restricted") },
                        maxLines = 6,
                        singleLine = false,
                        shape = RoundedCornerShape(24.dp),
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
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (editingMessageId != null) submitGroupEdit()
                            else shareGroupTextMessage(text, replyToId)
                        })
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Color(0xFF007FFF)),
                        contentAlignment = Alignment.Center
                    ) {
                        IconButton(
                            enabled = canSendMessages && !voiceRecording,
                            onClick = {
                                when {
                                    editingMessageId != null -> submitGroupEdit()
                                    text.isNotBlank() -> shareGroupTextMessage(text, replyToId)
                                    !canSendMedia -> syncMessage = "Sending voice messages is disabled in Group Settings."
                                    else -> groupVoicePermission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                when {
                                    editingMessageId != null || text.isNotBlank() -> Icons.Default.Send
                                    else -> Icons.Default.Mic
                                },
                                when {
                                    editingMessageId != null -> "Save edited message"
                                    text.isNotBlank() -> "Send group message"
                                    else -> "Record voice message"
                                },
                                modifier = Modifier.size(23.dp),
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }
    }

    }
    if (showLeaveGroupDialog && selectedGroup != null) {
        AlertDialog(
            onDismissRequest = { if (!leaveGroupBusy) showLeaveGroupDialog = false },
            title = { Text(if (isGroupOwner) "Transfer ownership & leave" else "Leave group?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isGroupOwner) {
                        Text("As the group owner, transfer ownership to another current member before leaving.")
                        if (transferCandidates.isEmpty()) {
                            Text("Add another member before leaving this group.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Box {
                                OutlinedButton(
                                    enabled = !leaveGroupBusy,
                                    onClick = { transferTargetsExpanded = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(transferTargetUsername.ifBlank { "Choose the new owner" })
                                }
                                DropdownMenu(
                                    expanded = transferTargetsExpanded,
                                    onDismissRequest = { transferTargetsExpanded = false }
                                ) {
                                    transferCandidates.forEach { candidate ->
                                        DropdownMenuItem(
                                            text = { Text(candidate.username) },
                                            onClick = {
                                                transferTargetUsername = candidate.username.removePrefix("@")
                                                transferTargetsExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text("You will leave this group and it will be removed from your group list on this device.")
                    }
                    if (!hasRemoteAccessToken) {
                        Text("Connect to FYNX before changing group membership.", color = MaterialTheme.colorScheme.error)
                    }
                    leaveGroupError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = hasRemoteAccessToken && !leaveGroupBusy &&
                        (!isGroupOwner || transferCandidates.any { it.username.removePrefix("@").equals(transferTargetUsername.removePrefix("@"), true) }),
                    onClick = {
                        if (leaveGroupBusy) return@TextButton
                        leaveGroupBusy = true
                        leaveGroupError = null
                        scope.launch {
                            if (isGroupOwner) {
                                FynxGroupRemoteClient.transferOwnership(context, groupId, transferTargetUsername)
                                    .onSuccess { confirmedOwner ->
                                        val updatedGroup = selectedGroup.copy(
                                            ownerUsername = confirmedOwner,
                                            members = selectedGroup.members.map { member ->
                                                when {
                                                    member.username.removePrefix("@").equals(currentUsername.removePrefix("@"), true) ->
                                                        member.copy(role = FynxGroupRole.MODERATOR)
                                                    member.username.removePrefix("@").equals(confirmedOwner.removePrefix("@"), true) ->
                                                        member.copy(role = FynxGroupRole.ADMIN)
                                                    else -> member
                                                }
                                            }
                                        )
                                        currentGroup = updatedGroup
                                        FynxGroupsStore.updateGroup(context, updatedGroup, groupAccountKey.takeUnless { it == "signed_out" })
                                        FynxGroupsStore.markSynced(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                        FynxGroupRemoteClient.leaveGroup(context, groupId)
                                            .onSuccess {
                                                FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                                FynxGroupsStore.markSynced(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                                showLeaveGroupDialog = false
                                                onBack()
                                            }
                                            .onFailure {
                                                leaveGroupError = "Ownership transferred successfully, but leaving failed. You are now a moderator; tap Leave group to retry."
                                            }
                                    }
                                    .onFailure { error ->
                                        leaveGroupError = "Ownership could not be transferred. Please try again."
                                    }
                            } else {
                                FynxGroupRemoteClient.leaveGroup(context, groupId)
                                    .onSuccess {
                                        FynxGroupsStore.removeGroup(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                        FynxGroupsStore.markSynced(context, groupId, groupAccountKey.takeUnless { it == "signed_out" })
                                        showLeaveGroupDialog = false
                                        onBack()
                                    }
                                    .onFailure { error ->
                                        leaveGroupError = "Could not leave this group. Please try again."
                                    }
                            }
                            leaveGroupBusy = false
                        }
                    }
                ) {
                    Text(
                        when {
                            leaveGroupBusy -> "Working…"
                            isGroupOwner -> "Transfer & leave"
                            else -> "Leave group"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !leaveGroupBusy, onClick = { showLeaveGroupDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    selectedGroup?.let { groupForDialogs ->
        if (showGroupInfo) FynxGroupInfoDialog(
            group = groupForDialogs,
            messages = messages,
            canInvite = canAddMembers && hasRemoteAccessToken,
            onDismiss = { showGroupInfo = false },
            onManageMembers = { showGroupInfo = false; showMembers = true },
            onInvite = { showGroupInfo = false; showInvitesDirectly = true; showTools = true },
            onOpenTools = { showGroupInfo = false; showTools = true },
            onOpenSettings = { showGroupInfo = false; showSettings = true },
            onOpenProfile = onOpenProfile
        )
        if (showMembers) FynxGroupMembersDialog(
            group = groupForDialogs,
            currentUsername = currentUsername,
            canAddMembers = canAddMembers,
            hasServerAccess = hasRemoteAccessToken,
            onDismiss = { showMembers = false },
            onOpenProfile = onOpenProfile,
            onGroupChanged = { updated ->
                if (FynxGroupsStore.updateGroup(context, updated, groupAccountKey.takeUnless { it == "signed_out" })) {
                    currentGroup = updated
                    FynxGroupsStore.markSynced(context, updated.id, groupAccountKey.takeUnless { it == "signed_out" })
                }
            }
        )
        if (showCatchMeUp) FynxCatchMeUpSheet(messages = messages, title = groupForDialogs.name, onDismiss = { showCatchMeUp = false })
        if (showConversationMoments) FynxConversationMomentsSheet(messages = messages, title = groupForDialogs.name, onDismiss = { showConversationMoments = false })
        if (showTools) FynxGroupSocialDialog(groupForDialogs, { showTools = false; showPollsDirectly = false; showInvitesDirectly = false }, currentUsername = currentUsername, onInvite = { username ->
            val cleanUsername = username.trim().removePrefix("@")
            when {
                !canAddMembers -> Result.failure(IllegalStateException("Adding members is disabled in Group Settings."))
                groupForDialogs.members.any { it.username.equals(cleanUsername, true) } ->
                    Result.failure(IllegalStateException("@$cleanUsername is already in this group."))
                !FynxBackendClient.hasAccessToken(context) ->
                    Result.failure(IllegalStateException("Connect to FYNX before inviting group members. Offline membership changes are not supported."))
                else -> FynxGroupRemoteClient.addMember(context, groupId, cleanUsername).map { remoteMember ->
                    val base = currentGroup ?: groupForDialogs
                    val updated = if (base.members.any { it.username.equals(remoteMember.username, true) }) base
                        else base.copy(members = base.members + FynxGroupMember(remoteMember.username, FynxGroupRole.MEMBER))
                    if (FynxGroupsStore.updateGroup(context, updated, groupAccountKey.takeUnless { it == "signed_out" })) currentGroup = updated
                    else syncMessage = "Member was added on the server, but the local list could not refresh. Reopen the group."
                    Unit
                }
            }
        }, onMedia = { uri, type ->
            sendGroupAttachment(uri, type)
        }, openContentInitially = showPollsDirectly, openInvitesInitially = showInvitesDirectly)
        if (showLocationShare && pendingGroupLatitude != null && pendingGroupLongitude != null) {
            AlertDialog(
                onDismissRequest = { showLocationShare = false },
                title = { Text("Share current location") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.LocationOn, "Location", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
                        Text("Send your current location to this group?", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            String.format(java.util.Locale.US, "%.5f, %.5f", pendingGroupLatitude, pendingGroupLongitude),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = canSendMessages && !sending, onClick = {
                        val latitude = pendingGroupLatitude ?: return@TextButton
                        val longitude = pendingGroupLongitude ?: return@TextButton
                        shareGroupTextMessage(
                            content = "Shared location",
                            messageType = "location",
                            messagePayload = mapOf(
                                "latitude" to latitude.toString(),
                                "longitude" to longitude.toString()
                            )
                        )
                        showLocationShare = false
                        pendingGroupLatitude = null
                        pendingGroupLongitude = null
                    }) { Text("Send location") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showLocationShare = false
                        pendingGroupLatitude = null
                        pendingGroupLongitude = null
                    }) { Text("Cancel") }
                }
            )
        }
        if (showContactShare) {
            AlertDialog(
                onDismissRequest = { showContactShare = false },
                title = { Text("Share contact") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Contacts, "Contact", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
                        Text(pendingContactName, style = MaterialTheme.typography.titleMedium)
                        Text(pendingContactPhone, style = MaterialTheme.typography.bodyMedium)
                        if (pendingContactUsername.isNotBlank()) {
                            Text("@${pendingContactUsername.removePrefix("@")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("This contact will be sent as a contact card to the group.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(enabled = canSendMessages && !sending && pendingContactName.isNotBlank() && pendingContactPhone.isNotBlank(), onClick = {
                        val payload = buildMap {
                            put("displayName", pendingContactName)
                            put("phone", pendingContactPhone)
                            if (pendingContactUsername.isNotBlank()) put("username", pendingContactUsername)
                        }
                        shareGroupTextMessage(
                            content = "Shared contact: $pendingContactName",
                            messageType = "contact",
                            messagePayload = payload
                        )
                        showContactShare = false
                        pendingContactName = ""
                        pendingContactPhone = ""
                        pendingContactUsername = ""
                    }) { Text("Send") }
                },
                dismissButton = { TextButton(onClick = { showContactShare = false }) { Text("Cancel") } }
            )
        }
    }
}

private fun formatMessageClock(timestamp: Long): String {
    if (timestamp <= 0L) return "Now"
    return java.time.Instant.ofEpochMilli(timestamp).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.getDefault()))
}

@Composable
private fun FynxGroupMembersDialog(
    group: FynxGroup,
    currentUsername: String,
    canAddMembers: Boolean,
    hasServerAccess: Boolean,
    onDismiss: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onGroupChanged: (FynxGroup) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember(group.id) { mutableStateOf(group) }
    var memberUserIds by remember(group.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var blockedMemberIds by remember(group.id) { mutableStateOf<Set<String>>(emptySet()) }
    var username by remember { mutableStateOf("") }
    var memberSearch by remember(group.id) { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var reportMemberUsername by remember(group.id) { mutableStateOf<String?>(null) }
    var confirmRemoveMember by remember(group.id) { mutableStateOf<String?>(null) }
    var reportReason by remember(group.id) { mutableStateOf("") }
    var reportMessage by remember(group.id) { mutableStateOf<String?>(null) }
    var reportBusy by remember(group.id) { mutableStateOf(false) }
    var busyMemberAction by remember(group.id) { mutableStateOf<String?>(null) }
    val myRole = current.members.firstOrNull { normalizedFynxGroupUsername(it.username) == normalizedFynxGroupUsername(currentUsername) }?.role ?: FynxGroupRole.MEMBER
    val canManage = FynxGroupsBatch3.canManage(myRole)
    val isAdmin = myRole == FynxGroupRole.ADMIN
    val memberPhotoIds = remember(current.members) { mutableStateMapOf<String, String?>() }
    val memberAccountKey = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()
    val memberRequestToken = FynxBackendClient.accessToken(context)
    LaunchedEffect(group.id, hasServerAccess, memberAccountKey, memberRequestToken) {
        current = group
        memberUserIds = emptyMap()
        blockedMemberIds = emptySet()
        val expectedAccountKey = memberAccountKey
        val expectedToken = memberRequestToken
        if (hasServerAccess && !expectedAccountKey.isNullOrBlank() && !expectedToken.isNullOrBlank()) {
            fun sessionIsCurrent() = FynxBackendClient.isRequestSessionCurrent(
                expectedAccountKey,
                FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
                expectedToken,
                FynxBackendClient.accessToken(context)
            )
            FynxGroupRemoteClient.loadMembers(context, group.id).onSuccess { remoteMembers ->
                if (!sessionIsCurrent()) return@onSuccess
                memberUserIds = remoteMembers.associate {
                    normalizedFynxGroupUsername(it.username) to it.userId
                }.filterValues { it.isNotBlank() }
                val members = remoteMembers.map { remote ->
                    val role = runCatching { FynxGroupRole.valueOf(remote.role.uppercase()) }.getOrDefault(FynxGroupRole.MEMBER)
                    FynxGroupMember(remote.username, role)
                }
                val updated = current.copy(members = members)
                if (FynxGroupsBatch1.validate(updated).isEmpty()) {
                    current = updated
                    onGroupChanged(updated)
                } else {
                    message = "The server member list could not be reconciled with this group."
                }
            }.onFailure {
                if (sessionIsCurrent()) message = "Could not refresh group members. Showing the last saved list."
            }
            FynxGroupRemoteClient.loadBlockedMembers(context, group.id).onSuccess { blockedMembers ->
                if (sessionIsCurrent()) blockedMemberIds = blockedMembers.map { it.userId }.toSet()
            }.onFailure {
                if (sessionIsCurrent()) message = "Group block status could not be refreshed."
            }
        }
    }
    LaunchedEffect(current.members.map { it.username }) {
        current.members.forEach { member ->
            val normalized = member.username.removePrefix("@").trim()
            if (normalized.isNotBlank() && !memberPhotoIds.containsKey(normalized)) {
                memberPhotoIds[normalized] = FynxProfileRemoteClient.get(context, normalized).getOrNull()?.profilePhotoMediaId
            }
        }
    }
    FynxPlainDialog(onDismissRequest = onDismiss, title = { Text("Members • ${current.members.size}", style = MaterialTheme.typography.headlineSmall) }, text = {
        Column {
            if (canManage && canAddMembers && hasServerAccess) Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    modifier = Modifier.weight(1f),
                    enabled = busyMemberAction == null,
                    singleLine = true,
                    label = { Text("Username") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done)
                )
                IconButton(enabled = busyMemberAction == null, onClick = {
                    val clean = username.trim().removePrefix("@")
                    if (clean.isBlank() || current.members.any { it.username.equals(clean, true) }) {
                        message = "Enter a new username"
                    } else {
                        busyMemberAction = "add"
                        scope.launch {
                            FynxGroupRemoteClient.addMember(context, current.id, clean)
                                .onSuccess { remote ->
                                    val role = runCatching { FynxGroupRole.valueOf(remote.role.uppercase()) }.getOrDefault(FynxGroupRole.MEMBER)
                                    val updated = current.copy(
                                        members = current.members.filterNot { it.username.equals(remote.username, true) } +
                                            FynxGroupMember(remote.username, role)
                                    )
                                    current = updated
                                    onGroupChanged(updated)
                                    username = ""
                                    message = "Member added to this group."
                                }
                                .onFailure { message = "Member could not be added. Check group permissions and try again." }
                            busyMemberAction = null
                        }
                    }
                }) {
                    if (busyMemberAction == "add") CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Add, "Add member")
                }
            } else if (!hasServerAccess) {
                Text("Connect to FYNX to manage group membership.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (!canAddMembers) {
                Text("Adding members is disabled in Group Settings.", style = MaterialTheme.typography.bodySmall)
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = memberSearch,
                onValueChange = { memberSearch = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search members") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
            )
            val filteredMembers = current.members.filter { member ->
                member.username.contains(memberSearch.trim().removePrefix("@"), ignoreCase = true) ||
                    member.role.name.contains(memberSearch.trim(), ignoreCase = true)
            }
            if (filteredMembers.isEmpty()) {
                Text(if (current.members.isEmpty()) "No members to show." else "No members match your search.", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filteredMembers, key = { it.username }) { member ->
                    val normalizedUsername = member.username.removePrefix("@").trim()
                    val targetUserId = memberUserIds[normalizedFynxGroupUsername(normalizedUsername)].orEmpty()
                    val blocked = targetUserId.isNotBlank() && targetUserId in blockedMemberIds
                    val isOwnerMember = normalizedUsername.equals(current.ownerUsername.removePrefix("@").trim(), true)
                    val isSelfMember = normalizedUsername.equals(currentUsername.removePrefix("@").trim(), true)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        FynxRemoteProfileAvatar(
                            mediaId = memberPhotoIds[member.username.removePrefix("@").trim()],
                            contentDescription = member.username,
                            modifier = Modifier.size(38.dp).clickable(role = Role.Button, onClickLabel = "Open member profile") {
                                onOpenProfile(member.username)
                            },
                            ownerUsername = member.username
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                member.username,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Open member profile") {
                                    onOpenProfile(member.username)
                                }
                            )
                            Text(if (blocked) "Blocked for you" else member.role.name.lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!isSelfMember) {
                                    TextButton(enabled = !reportBusy, onClick = {
                                        reportMemberUsername = member.username
                                        reportReason = ""
                                        reportMessage = null
                                    }) { Text("Report") }
                                }
                                if (canManage && !isOwnerMember && !isSelfMember && isAdmin) {
                                    TextButton(enabled = busyMemberAction == null && hasServerAccess, onClick = {
                                        val demoting = member.role == FynxGroupRole.MODERATOR
                                        busyMemberAction = normalizedUsername
                                        scope.launch {
                                            val result = if (demoting) {
                                                FynxGroupRemoteClient.demoteMember(context, current.id, normalizedUsername)
                                            } else {
                                                FynxGroupRemoteClient.promoteMember(context, current.id, normalizedUsername)
                                            }
                                            result.onSuccess {
                                                val role = if (demoting) FynxGroupRole.MEMBER else FynxGroupRole.MODERATOR
                                                val updated = current.copy(members = current.members.map {
                                                    if (it.username.equals(member.username, true)) it.copy(role = role) else it
                                                })
                                                current = updated
                                                onGroupChanged(updated)
                                                message = if (demoting) "Moderator role removed." else "Moderator role saved."
                                            }.onFailure {
                                                message = "Member role could not be updated. Please try again."
                                            }
                                            busyMemberAction = null
                                        }
                                    }) {
                                        Text(if (busyMemberAction == normalizedUsername) "Saving…" else if (member.role == FynxGroupRole.MODERATOR) "Demote" else "Mod")
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (canManage && !isOwnerMember && !isSelfMember) {
                                    val canRemove = hasServerAccess && (isAdmin || member.role == FynxGroupRole.MEMBER)
                                    if (canRemove) TextButton(enabled = busyMemberAction == null, onClick = { confirmRemoveMember = normalizedUsername }) { Text("Remove") }
                                }
                                if (!isSelfMember) {
                                    val unblock = blocked
                                    TextButton(
                                        enabled = busyMemberAction == null && hasServerAccess && targetUserId.isNotBlank(),
                                        onClick = {
                                            val expectedAccountKey = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()
                                            val expectedToken = FynxBackendClient.accessToken(context)
                                            busyMemberAction = normalizedUsername
                                            scope.launch {
                                                try {
                                                    val sessionBeforeRequest = FynxBackendClient.isRequestSessionCurrent(
                                                        expectedAccountKey,
                                                        FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
                                                        expectedToken,
                                                        FynxBackendClient.accessToken(context)
                                                    )
                                                    if (!sessionBeforeRequest) {
                                                        message = "Your account changed. Reopen the group before changing block settings."
                                                        return@launch
                                                    }
                                                    val result = if (unblock) {
                                                        FynxGroupRemoteClient.unblockMember(context, current.id, targetUserId)
                                                    } else {
                                                        FynxGroupRemoteClient.blockMember(context, current.id, targetUserId)
                                                    }
                                                    val sessionCurrent = FynxBackendClient.isRequestSessionCurrent(
                                                        expectedAccountKey,
                                                        FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
                                                        expectedToken,
                                                        FynxBackendClient.accessToken(context)
                                                    )
                                                    if (!sessionCurrent) {
                                                        message = "Your account changed. Reopen the group before changing block settings."
                                                    } else {
                                                        result.onSuccess {
                                                            blockedMemberIds = if (unblock) blockedMemberIds - targetUserId else blockedMemberIds + targetUserId
                                                            message = if (unblock) "Member unblocked for your account." else "Member blocked for your account."
                                                        }.onFailure {
                                                            message = if (unblock) "Member could not be unblocked. Please try again." else "Member could not be blocked. Please try again."
                                                        }
                                                    }
                                                } finally {
                                                    busyMemberAction = null
                                                }
                                            }
                                        }
                                    ) { Text(if (blocked) "Unblock for me" else "Block for me") }
                                }
                            }
                        }
                    }
                    if (confirmRemoveMember == normalizedUsername && canManage && !isOwnerMember && !isSelfMember) {
                        AlertDialog(
                            onDismissRequest = { if (busyMemberAction == null) confirmRemoveMember = null },
                            title = { Text("Remove member?") },
                            text = { Text("Remove @$normalizedUsername from this group? This does not block the person from FYNX.") },
                            confirmButton = {
                                TextButton(enabled = busyMemberAction == null, onClick = {
                                    busyMemberAction = normalizedUsername
                                    scope.launch {
                                        FynxGroupRemoteClient.removeMember(context, current.id, normalizedUsername)
                                            .onSuccess {
                                                val updated = current.copy(members = current.members.filterNot { it.username.equals(normalizedUsername, true) })
                                                current = updated
                                                onGroupChanged(updated)
                                                message = "Member removed from the group."
                                                confirmRemoveMember = null
                                            }
                                            .onFailure { message = "Member could not be removed. Please try again." }
                                        busyMemberAction = null
                                    }
                                }) { Text(if (busyMemberAction == normalizedUsername) "Removing…" else "Remove") }
                            },
                            dismissButton = { TextButton(enabled = busyMemberAction == null, onClick = { confirmRemoveMember = null }) { Text("Cancel") } }
                        )
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })

    if (reportMemberUsername != null) AlertDialog(
        onDismissRequest = { if (!reportBusy) reportMemberUsername = null },
        title = { Text("Report member") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Report @${reportMemberUsername?.removePrefix("@")} to FYNX for review.")
                reportMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = reportReason,
                    onValueChange = { reportReason = it.take(500) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                    label = { Text("Reason") }
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !reportBusy && reportReason.isNotBlank(), onClick = {
                val target = reportMemberUsername ?: return@TextButton
                reportBusy = true
                scope.launch {
                    FynxGroupRemoteClient.reportGroup(context, current.id, reportReason, target)
                        .onSuccess {
                            reportMemberUsername = null
                            reportReason = ""
                            reportMessage = null
                            message = "Member report submitted to FYNX."
                        }
                        .onFailure { reportMessage = "Member report could not be submitted. Please try again." }
                    reportBusy = false
                }
            }) { Text(if (reportBusy) "Submitting…" else "Submit report") }
        },
        dismissButton = {
            TextButton(enabled = !reportBusy, onClick = { reportMemberUsername = null }) { Text("Cancel") }
        }
    )
}

@Composable
private fun FynxGroupSettingsDialog(groupId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var data by remember(groupId) { mutableStateOf(FynxGroupManagementStore.load(context, groupId)) }
    fun save(next: FynxGroupManagementStore.GroupManagementData) { data = next; FynxGroupManagementStore.save(context, next) }
    FynxPlainDialog(onDismissRequest = onDismiss, title = { Text("Group settings", style = MaterialTheme.typography.headlineSmall) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Permissions", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Member posts", Modifier.weight(1f)); Switch(data.settings.allowMemberPosts, { save(data.copy(settings = data.settings.copy(allowMemberPosts = it))) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Member invites", Modifier.weight(1f)); Switch(data.settings.allowMemberInvites, { save(data.copy(settings = data.settings.copy(allowMemberInvites = it))) }) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Marketplace shares", Modifier.weight(1f)); Switch(data.settings.allowMarketplaceShares, { save(data.copy(settings = data.settings.copy(allowMarketplaceShares = it))) }) }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Group notifications", Modifier.weight(1f)); Switch(data.settings.notificationsEnabled, { save(data.copy(settings = data.settings.copy(notificationsEnabled = it))) }) }
            if (data.state.moderatorUsernames.isNotEmpty()) Text("Moderators: ${data.state.moderatorUsernames.joinToString()}", style = MaterialTheme.typography.bodySmall)
            if (data.state.blockedUsernames.isNotEmpty()) Text("Blocked: ${data.state.blockedUsernames.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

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
                FynxPulseStat("Messages", messages.size.toString(), Modifier.weight(1f))
                FynxPulseStat("Media", mediaCount.toString(), Modifier.weight(1f))
                FynxPulseStat("Questions", questionCount.toString(), Modifier.weight(1f))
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


@Suppress("DEPRECATION")
private fun createGroupVoiceMediaRecorder(context: android.content.Context): MediaRecorder =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()


private const val MAX_STAGED_GROUP_ATTACHMENT_BYTES = 12L * 1024 * 1024
private const val MAX_STAGED_GROUP_IMAGE_BYTES = 12L * 1024 * 1024

private suspend fun stagePendingGroupAttachment(context: android.content.Context, uri: Uri, type: String): Uri =
    withContext(Dispatchers.IO) {
        val accountKey = FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() }
            ?: error("Sign in again before saving a group attachment.")
        val accountSuffix = Base64.encodeToString(
            accountKey.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val directory = File(context.filesDir, "fynx_group_pending_media_$accountSuffix")
            .apply { check(isDirectory || mkdirs()) { "Could not save attachment for retry." } }
        val originalName = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty()
        val sourceExtension = originalName.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(10)
        val mimeExtension = when (context.contentResolver.getType(uri)?.substringAfter('/')?.lowercase()) {
            "jpeg", "jpg" -> "jpg"; "png" -> "png"; "gif" -> "gif"; "webp" -> "webp"; "heic" -> "heic"
            "mp4" -> if (type == "audio") "m4a" else "mp4"; "quicktime" -> "mov"; "mpeg" -> "mp3"; "wav" -> "wav"
            "pdf" -> "pdf"; "plain" -> "txt"; "zip" -> "zip"; "msword" -> "doc"
            "vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "vnd.ms-excel" -> "xls"; "vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
            "vnd.ms-powerpoint" -> "ppt"; "vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
            else -> null
        }
        val extension = when (type) {
            "audio" -> "m4a"
            "video", "video_note" -> "mp4"
            "document" -> sourceExtension.ifBlank { mimeExtension ?: "bin" }
            else -> sourceExtension.ifBlank { mimeExtension ?: "jpg" }
        }
        val destination = File(directory, "${UUID.randomUUID()}.$extension")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Could not read attachment. Choose it again.")
            input.use { source ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    val maxBytes = if (type == "image") MAX_STAGED_GROUP_IMAGE_BYTES else MAX_STAGED_GROUP_ATTACHMENT_BYTES
                    var totalBytes = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        totalBytes += read
                        require(totalBytes <= maxBytes) {
                            if (type == "image") "Image is too large to send. Maximum size is 12 MB."
                            else "Attachment is too large. Maximum size is 12 MB."
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (destination.length() <= 0L) error("Attachment is empty. Choose it again.")
            if(FynxAuthStore.accountStorageKey(context)!=accountKey) error("Your FYNX account changed while the attachment was being saved. Choose it again.")
            Uri.fromFile(destination)
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

private fun deletePendingGroupAttachment(context: android.content.Context, uriText: String) {
    runCatching {
        val uri = Uri.parse(uriText)
        if (uri.scheme != "file") return@runCatching
        val filesDirectory = context.filesDir.canonicalFile
        val candidate = File(uri.path.orEmpty()).canonicalFile
        val accountScopedDirectory = candidate.parentFile ?: return@runCatching
        // Staged files live in fynx_group_pending_media_<account-key>. Match the
        // actual account-scoped directory while refusing paths outside filesDir.
        if (accountScopedDirectory.parentFile == filesDirectory &&
            accountScopedDirectory.name.startsWith("fynx_group_pending_media_") &&
            candidate.isFile
        ) {
            candidate.delete()
        }
    }
}
