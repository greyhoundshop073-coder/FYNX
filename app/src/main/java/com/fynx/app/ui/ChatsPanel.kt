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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate

@Composable
fun ChatsPanel(onOpenChat: (ChatPreview) -> Unit, onOpenGroup: (String) -> Unit = {}, onCreateGroup: () -> Unit = {}, onOpenContacts: () -> Unit = {}) {
    var section by remember { mutableStateOf("Chats") }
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
                localHistories[preview.username.removePrefix("@").trim().lowercase()]?.any { !it.delivered } == true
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
        } else {
            if (FynxAuthStore.storedUsername(context)?.trim()?.lowercase() != expectedAccountUsername) return
            chats = withContext(Dispatchers.IO) {
                local.map { preview ->
                    val unread = FynxChatStore.load(context, preview.username).count { !it.fromMe && !it.read }
                    preview.copy(unreadCount = unread)
                }
            }
        }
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
        chats = withContext(Dispatchers.IO) {
            stored.map { preview ->
                val unread = FynxChatStore.load(context, preview.username).count { !it.fromMe && !it.read }
                preview.copy(unreadCount = unread)
            }
        }
        refreshChats()
        refreshGroups()
    }

    LaunchedEffect(Unit) {
        FynxChatStore.previewUpdates.conflate().collectLatest {
            delay(700)
            refreshChats()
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
            chat.lastMessage.contains(normalizedChatSearch, ignoreCase = true)
    }.sortedWith(compareByDescending<ChatPreview> { FynxPreferencesStore.isChatPinned(context, it.username) })

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(if (section == "Chats") "Chats" else "Groups", style = MaterialTheme.typography.headlineSmall)
                Text(if (showArchived) "Archived conversations" else "Messages and groups in one place", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { section = if (section == "Chats") "Groups" else "Chats" }) {
                Text(if (section == "Chats") "Groups" else "Chats")
            }
        }
        Spacer(Modifier.height(12.dp))
        if (section == "Chats") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showArchived = !showArchived }) { Text(if (showArchived) "All chats" else "Archived") }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = chatSearch,
                onValueChange = { chatSearch = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                singleLine = true,
                shape = FynxDesign.ControlShape,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search chats") },
                placeholder = { Text("Search names, usernames or latest message") },
            )
            Spacer(Modifier.height(14.dp))
            if (visibleChats.isEmpty()) {
                FynxSurface(Modifier.fillMaxWidth(), style = FynxSurfaceStyle.GLASS, shape = FynxDesign.CardShape) {
                    Column(Modifier.fillMaxWidth().padding(FynxVisualMetrics.cardContentInset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        val pinned = FynxPreferencesStore.isChatPinned(context, chat.username)
                        val muted = FynxPreferencesStore.isChatMuted(context, chat.username)
                        val unread = chat.unreadCount

                        FynxClickableSurface(
                            onClick = { onOpenChat(chat) },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Open chat with ${chat.name}" },
                            style = FynxSurfaceStyle.GLASS,
                            shape = FynxDesign.CardShape
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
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
                                        buildString {
                                            if (pinned) append("Pinned • ")
                                            if (muted) append("Muted • ")
                                            append(chat.lastMessage.ifBlank { "No messages yet" })
                                        },
                                        modifier = Modifier.weight(1f),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )

                                    if (unread > 0) {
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
                                                    if (unread > 99) "99+" else unread.toString(),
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
                    }

                    if (!showArchived && normalizedChatSearch.isBlank() && groups.isNotEmpty()) {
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
                            FynxClickableSurface(
                                onClick = { onOpenGroup(group.id) },
                                modifier = Modifier.fillMaxWidth(),
                                style = FynxSurfaceStyle.GLASS,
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
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onCreateGroup, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Create group" }) { Text("＋ Create group") }
        } else {
            Button(onClick = onCreateGroup) { Text("＋ New group") }
            Spacer(Modifier.height(10.dp))
            if (groups.isEmpty()) {
                Text("No groups yet", style = MaterialTheme.typography.titleMedium)
                Text("Create a group to start a shared conversation.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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