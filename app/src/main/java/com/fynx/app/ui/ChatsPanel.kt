package com.fynx.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import java.security.MessageDigest

@Composable
fun ChatsPanel(onOpenChat: (ChatPreview) -> Unit, onOpenGroup: (String) -> Unit = {}, onCreateGroup: () -> Unit = {}, onOpenContacts: () -> Unit = {}) {
    var section by remember { mutableStateOf("All") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Disk-backed stores must not be parsed inside composition. Load previews,
    // groups and list preferences in the IO-bound startup effect below.
    var chats by remember { mutableStateOf(emptyList<ChatPreview>()) }
    var groups by remember { mutableStateOf(emptyList<FynxGroup>()) }
    var selfUsername by remember { mutableStateOf("") }
    var listView by remember { mutableStateOf("Default") }
    var showArchived by remember { mutableStateOf(false) }
    var openMenuFor by remember { mutableStateOf<String?>(null) }
    var chatSearch by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var draftPreviews by remember { mutableStateOf(emptyMap<String, String>()) }
    var pendingRecipients by remember { mutableStateOf(emptySet<String>()) }
    var failedRecipients by remember { mutableStateOf(emptySet<String>()) }
    var manuallyUnreadRecipients by remember { mutableStateOf(emptySet<String>()) }
    val snackbarHostState = remember { SnackbarHostState() }
    val latestChats by rememberUpdatedState(chats)

    suspend fun refreshChatIndicators(sourceChats: List<ChatPreview>) {
        val snapshot = withContext(Dispatchers.IO) {
            val drafts = mutableMapOf<String, String>()
            val pending = mutableSetOf<String>()
            val failed = mutableSetOf<String>()
            val manualUnread = mutableSetOf<String>()
            sourceChats.forEach { preview ->
                val identity = chatListIdentity(preview.username)
                FynxChatDraftStore.load(context, preview.username)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { drafts[identity] = it }
                val messages = FynxChatStore.load(context, preview.username)
                if (hasPendingOutgoingChatMessage(messages)) pending += identity
                if (hasFailedOutgoingChatMessage(messages)) failed += identity
                if (loadChatListManualUnread(context, preview.username)) manualUnread += identity
            }
            ChatListIndicatorSnapshot(drafts, pending, failed, manualUnread)
        }
        draftPreviews = snapshot.drafts
        pendingRecipients = snapshot.pendingRecipients
        failedRecipients = snapshot.failedRecipients
        manuallyUnreadRecipients = snapshot.manuallyUnreadRecipients
    }

    suspend fun refreshChats() {
        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)
        val expectedRequestToken = FynxBackendClient.accessToken(context)
        val expectedAccountUsername = FynxAuthStore.storedUsername(context)?.trim()?.lowercase()
        val local = withContext(Dispatchers.IO) { FynxChatStore.loadPreviews(context) }
        val remote = FynxProductionMessaging.recentConversations(
            context, expectedAccountKey, expectedRequestToken
        ).getOrNull()
        if (remote != null) {
            if (!FynxBackendClient.isRequestSessionCurrent(
                    expectedAccountKey, FynxAuthStore.accountStorageKey(context),
                    expectedRequestToken, FynxBackendClient.accessToken(context)
                ) || FynxAuthStore.storedUsername(context)?.trim()?.lowercase() != expectedAccountUsername
            ) return
            val localHistories = withContext(Dispatchers.IO) {
                local.associateBy(
                    { it.username.removePrefix("@").trim().lowercase() },
                    { FynxChatStore.load(context, it.username) }
                )
            }
            val pendingLocal = local.filter { preview ->
                localHistories[preview.username.removePrefix("@").trim().lowercase()]
                    ?.let(::hasPendingOutgoingChatMessage) == true
            }
            // The server is authoritative for profile-photo removal. Do not retain
            // a stale cached avatar when a contact has removed their photo.
            val authoritativeRemote = remote.map { chat ->
                if (chat.avatarUri != null) chat else chat.copy(avatarUri = null)
            }
            val remoteByUsername = authoritativeRemote.associateBy { it.username.removePrefix("@").trim().lowercase() }
            val pendingMerged = pendingLocal.map { pending ->
                val serverPreview = remoteByUsername[pending.username.removePrefix("@").trim().lowercase()]
                if (serverPreview == null) pending else serverPreview.copy(
                    lastMessage = pending.lastMessage,
                    time = pending.time,
                    avatarUri = serverPreview.avatarUri
                )
            }
            val pendingUsernames = pendingLocal.mapTo(mutableSetOf()) { it.username.removePrefix("@").trim().lowercase() }
            val remoteUsernames = authoritativeRemote.mapTo(mutableSetOf()) { it.username.removePrefix("@").trim().lowercase() }
            val cachedLocalOnly = local.filter { preview ->
                val username = preview.username.removePrefix("@").trim().lowercase()
                username !in remoteUsernames && username !in pendingUsernames &&
                    localHistories[username].orEmpty().isNotEmpty()
            }
            val merged = pendingMerged + remote.filterNot {
                it.username.removePrefix("@").trim().lowercase() in pendingUsernames
            } + cachedLocalOnly
            withContext(Dispatchers.IO) { FynxChatStore.savePreviews(context, merged, expectedAccountUsername) }
            if (FynxAuthStore.storedUsername(context)?.trim()?.lowercase() != expectedAccountUsername) return
            chats = merged
            refreshChatIndicators(merged)
        } else {
            if (FynxAuthStore.storedUsername(context)?.trim()?.lowercase() != expectedAccountUsername) return
            val refreshed = withContext(Dispatchers.IO) {
                local.map { preview ->
                    val unread = FynxChatStore.load(context, preview.username).count { !it.fromMe && !it.read && !it.deleted }
                    preview.copy(unreadCount = unread)
                }
            }
            chats = refreshed
            refreshChatIndicators(refreshed)
        }
    }

    suspend fun markChatRead(chat: ChatPreview) {
        val messages = withContext(Dispatchers.IO) { FynxChatStore.load(context, chat.username) }
        val unreadMessages = messages.filter { !it.fromMe && !it.read && !it.deleted }
        val serverIds = unreadMessages.mapNotNull { it.id.toLongOrNull()?.toString() }.distinct()
        if (chat.unreadCount > 0 && serverIds.isEmpty()) {
            throw IllegalStateException("Open this conversation to refresh its unread messages before marking it read.")
        }
        if (chat.unreadCount > serverIds.size) {
            throw IllegalStateException("Open this conversation first so the full unread history can be refreshed.")
        }
        serverIds.chunked(100).forEach { batch ->
            val updated = FynxProductionMessaging.markRead(context, batch).getOrThrow()
            if (updated < batch.size) {
                throw IllegalStateException("Some messages could not be marked as read. Please try again.")
            }
        }
        withContext(Dispatchers.IO) {
            if (unreadMessages.isNotEmpty()) {
                FynxChatStore.save(
                    context,
                    chat.username,
                    messages.map { message ->
                        if (!message.fromMe && !message.deleted) message.copy(read = true) else message
                    }
                )
            }
            saveChatListManualUnread(context, chat.username, false)
        }
        manuallyUnreadRecipients = manuallyUnreadRecipients - chatListIdentity(chat.username)
        refreshChats()
    }

    suspend fun refreshGroups() {
        val local = withContext(Dispatchers.IO) { FynxGroupsStore.load(context) }
        val remote = FynxGroupRemoteClient.loadMyGroups(context).getOrNull()
        if (remote != null) {
            withContext(Dispatchers.IO) { FynxGroupsStore.save(context, remote) }
            groups = remote
        } else {
            groups = local
        }
    }

    LaunchedEffect(Unit) {
        val (initialListView, initialSelfUsername, stored) = withContext(Dispatchers.IO) {
            Triple(
                FynxPreferencesStore.loadChatListView(context),
                (FynxAuthStore.load(context).username ?: "").removePrefix("@").trim().lowercase(),
                FynxChatStore.loadPreviews(context)
            )
        }
        listView = initialListView
        selfUsername = initialSelfUsername
        val initialChats = withContext(Dispatchers.IO) {
            stored.map { preview ->
                val unread = FynxChatStore.load(context, preview.username).count { !it.fromMe && !it.read && !it.deleted }
                preview.copy(unreadCount = unread)
            }
        }
        chats = initialChats
        refreshChatIndicators(initialChats)
        refreshChats()
        refreshGroups()
    }

    LaunchedEffect(Unit) {
        FynxChatStore.previewUpdates.conflate().collectLatest {
            delay(700)
            refreshChats()
        }
    }

    LaunchedEffect(Unit) {
        FynxChatDraftStore.updates.conflate().collectLatest {
            delay(120)
            refreshChatIndicators(latestChats)
        }
    }

    LaunchedEffect(section) {
        if (section == "Groups") refreshGroups()
    }

    val rowSpacing = when (listView) { "Compact" -> 2.dp; "Large" -> 14.dp; else -> 8.dp }
    val avatarSize = when (listView) { "Compact" -> 38.dp; "Large" -> 54.dp; else -> 42.dp }
    val normalizedChatSearch = chatSearch.trim()
    val visibleChats = chats.filterNot { chat ->
        val candidate = chat.username.removePrefix("@").trim().lowercase()
        selfUsername.isNotBlank() && candidate == selfUsername
    }.filter { chat ->
        val archived = FynxPreferencesStore.isChatArchived(context, chat.username)
        archived == showArchived
    }.filter { chat ->
        normalizedChatSearch.isBlank() ||
            chat.name.contains(normalizedChatSearch, ignoreCase = true) ||
            chat.username.contains(normalizedChatSearch, ignoreCase = true) ||
            chat.lastMessage.contains(normalizedChatSearch, ignoreCase = true) ||
            draftPreviews[chatListIdentity(chat.username)]?.contains(normalizedChatSearch, ignoreCase = true) == true
    }.sortedWith(compareByDescending<ChatPreview> { FynxPreferencesStore.isChatPinned(context, it.username) })

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Chats", modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onCreateGroup, modifier = Modifier.semantics { contentDescription = "Create group" }) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Create group")
            }
            IconButton(
                onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) chatSearch = ""
                },
                modifier = Modifier.semantics { contentDescription = if (searchOpen) "Close chat search" else "Search chats" }
            ) {
                Icon(if (searchOpen) Icons.Default.Close else Icons.Default.Search, contentDescription = null)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(selected = section == "All", onClick = { section = "All"; showArchived = false }, label = { Text("All") })
            FilterChip(selected = section == "Chats", onClick = { section = "Chats"; showArchived = false }, label = { Text("Chats") })
            FilterChip(selected = section == "Groups", onClick = { section = "Groups"; showArchived = false }, label = { Text("Groups") })
        }
        if (section != "Groups") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showArchived = !showArchived }) {
                    Text(if (showArchived) "All chats" else "Archived")
                }
                if (showArchived) {
                    Text("Archived conversations", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (searchOpen) {
                OutlinedTextField(
                    value = chatSearch,
                    onValueChange = { chatSearch = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    singleLine = true,
                    shape = FynxDesign.ControlShape,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { chatSearch = "" }) { Icon(Icons.Default.Close, contentDescription = "Clear chat search") }
                    },
                    placeholder = { Text("Search names, usernames, drafts or messages") }
                )
            }
            Spacer(Modifier.height(8.dp))
            if (visibleChats.isEmpty() && !(section == "All" && !showArchived && normalizedChatSearch.isBlank() && groups.isNotEmpty())) {
                Card(Modifier.fillMaxWidth(), shape = FynxDesign.CardShape) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (showArchived) "No archived chats" else if (normalizedChatSearch.isNotBlank()) "No matching chats" else "Messages", style = MaterialTheme.typography.titleLarge)
                        Text(if (showArchived) "Chats you archive will stay here until you restore them." else if (normalizedChatSearch.isNotBlank()) "Try another name, username or latest message." else "Your private conversations will appear here. Start one with a real FYNX user.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(rowSpacing), contentPadding = PaddingValues(bottom = 12.dp + LocalFynxBottomBarSpace.current)) {
                    if (visibleChats.isNotEmpty()) {
                        item {
                            Text(
                                "Messages",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                            )
                        }
                    }
                    items(visibleChats, key = { it.username }) { chat ->
                        val identity = chatListIdentity(chat.username)
                        val pinned = FynxPreferencesStore.isChatPinned(context, chat.username)
                        val muted = FynxPreferencesStore.isChatMuted(context, chat.username)
                        val manuallyUnread = identity in manuallyUnreadRecipients
                        val unread = chat.unreadCount
                        val displayedUnread = chatListUnreadBadgeCount(unread, manuallyUnread)
                        val draft = draftPreviews[identity]
                        val pending = identity in pendingRecipients
                        val failed = identity in failedRecipients
                        val unreadMenuAction = chatListUnreadMenuAction(unread, manuallyUnread)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (manuallyUnread) {
                                        manuallyUnreadRecipients = manuallyUnreadRecipients - identity
                                        scope.launch(Dispatchers.IO) {
                                            saveChatListManualUnread(context, chat.username, false)
                                        }
                                    }
                                    onOpenChat(chat)
                                }
                                .semantics { contentDescription = "Open chat with ${chat.name}" }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FynxRemoteProfileAvatar(
                                mediaId = chat.avatarUri?.substringAfterLast("/api/media/")?.takeIf { it != chat.avatarUri },
                                contentDescription = chat.name,
                                modifier = Modifier.size(avatarSize),
                                ownerUsername = chat.username
                            )

                            Spacer(Modifier.width(12.dp))

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        chat.name,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        chat.time,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        chatListPreviewText(
                                            lastMessage = chat.lastMessage,
                                            draft = draft,
                                            pinned = pinned,
                                            muted = muted,
                                            pending = pending,
                                            failed = failed
                                        ),
                                        modifier = Modifier.weight(1f),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )

                                    if (displayedUnread > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            modifier = Modifier.size(22.dp),
                                            shape = androidx.compose.foundation.shape.CircleShape,
                                            color = Color(0xFF25D366),
                                            contentColor = Color.White
                                        ) {
                                            Box(
                                                modifier = Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    if (displayedUnread > 99) "99+" else displayedUnread.toString(),
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Box {
                                IconButton(
                                    onClick = { openMenuFor = chat.username },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "Chat options")
                                }
                                DropdownMenu(
                                    expanded = openMenuFor == chat.username,
                                    onDismissRequest = { openMenuFor = null }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(chatListUnreadMenuLabel(unreadMenuAction)) },
                                        onClick = {
                                            openMenuFor = null
                                            when (unreadMenuAction) {
                                                ChatListUnreadMenuAction.MARK_READ -> scope.launch {
                                                    try {
                                                        markChatRead(chat)
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (error: Exception) {
                                                        snackbarHostState.showSnackbar(error.message ?: "Could not mark conversation as read.")
                                                    }
                                                }
                                                ChatListUnreadMenuAction.CLEAR_LOCAL_REMINDER,
                                                ChatListUnreadMenuAction.MARK_UNREAD -> {
                                                    val markUnread = unreadMenuAction == ChatListUnreadMenuAction.MARK_UNREAD
                                                    scope.launch {
                                                        val saved = withContext(Dispatchers.IO) {
                                                            saveChatListManualUnread(context, chat.username, markUnread)
                                                        }
                                                        if (saved) {
                                                            manuallyUnreadRecipients = if (markUnread) {
                                                                manuallyUnreadRecipients + identity
                                                            } else {
                                                                manuallyUnreadRecipients - identity
                                                            }
                                                        } else {
                                                            snackbarHostState.showSnackbar(
                                                                if (markUnread) "Could not save the unread reminder."
                                                                else "Could not clear the unread reminder."
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (pinned) "Unpin" else "Pin") },
                                        onClick = {
                                            FynxPreferencesStore.setChatPinned(context, chat.username, !pinned)
                                            openMenuFor = null
                                            scope.launch { refreshChats() }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (muted) "Unmute" else "Mute") },
                                        onClick = {
                                            FynxPreferencesStore.setChatMuted(context, chat.username, !muted)
                                            openMenuFor = null
                                            scope.launch { refreshChats() }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (showArchived) "Unarchive" else "Archive") },
                                        onClick = {
                                            FynxPreferencesStore.setChatArchived(context, chat.username, !showArchived)
                                            openMenuFor = null
                                            scope.launch { refreshChats() }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (section == "All" && !showArchived && normalizedChatSearch.isBlank() && groups.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Groups",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                            )
                        }
                        items(groups, key = { "group:" + it.id }) { group ->
                            Card(
                                onClick = { onOpenGroup(group.id) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = FynxDesign.CardShape,
                            ) {
                                ListItem(
                                    headlineContent = {
                                        Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    leadingContent = {
                                        if (group.groupPhotoMediaId.isNullOrBlank()) FynxAvatar(group.name, modifier = Modifier.size(avatarSize)) else FynxRemoteProfileAvatar(group.groupPhotoMediaId, group.name, modifier = Modifier.size(avatarSize))
                                    },
                                    supportingContent = {
                                        Text(
                                            "${group.members.size} members" +
                                                (group.description.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (groups.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(start = 2.dp, top = 18.dp, end = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No groups yet", style = MaterialTheme.typography.titleLarge)
                    Text("Create a group to start a shared conversation.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(rowSpacing), contentPadding = PaddingValues(bottom = 12.dp + LocalFynxBottomBarSpace.current)) {
                    items(groups, key = { it.id }) { group ->
                        Card(onClick = { onOpenGroup(group.id) }, modifier = Modifier.fillMaxWidth(), shape = FynxDesign.CardShape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                            ListItem(
                                headlineContent = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { if (group.groupPhotoMediaId.isNullOrBlank()) FynxAvatar(group.name, modifier = Modifier.size(avatarSize)) else FynxRemoteProfileAvatar(group.groupPhotoMediaId, group.name, modifier = Modifier.size(avatarSize)) },
                                supportingContent = { Text("${group.members.size} members${group.description.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
                            )
                        }
                    }
                }
            }
        }
    }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(
                bottom = 76.dp + LocalFynxBottomBarSpace.current
            )
        )
        FloatingActionButton(
            onClick = onOpenContacts,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 22.dp + LocalFynxBottomBarSpace.current),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = Color.White
        ) {
            Icon(Icons.Default.Add, contentDescription = "Phone contacts")
        }
    }

}

private fun chatListIdentity(username: String): String =
    username.trim().removePrefix("@").lowercase()

private fun chatListManualUnreadKey(context: android.content.Context, username: String): String? {
    val account = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        ?: return null
    val identity = chatListIdentity(username).takeIf { it.isNotBlank() } ?: return null
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$account|$identity".toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
    return "manual_unread_$digest"
}

private fun loadChatListManualUnread(context: android.content.Context, username: String): Boolean {
    val key = chatListManualUnreadKey(context, username) ?: return false
    return context.getSharedPreferences("fynx_chat_list_unread_v1", android.content.Context.MODE_PRIVATE)
        .getBoolean(key, false)
}

private fun saveChatListManualUnread(
    context: android.content.Context,
    username: String,
    value: Boolean
): Boolean {
    val key = chatListManualUnreadKey(context, username) ?: return false
    val editor = context.getSharedPreferences("fynx_chat_list_unread_v1", android.content.Context.MODE_PRIVATE).edit()
    if (value) editor.putBoolean(key, true) else editor.remove(key)
    return editor.commit()
}
