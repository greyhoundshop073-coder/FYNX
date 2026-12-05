package com.fynx.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch

@Composable
fun FynxGroupMediaPicker(context: Context, onMediaSelected: (Uri, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var uploading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            uploading = true
            error = null
            val mime = context.contentResolver.getType(uri)?.lowercase() ?: ""
            val type = when {
                mime.startsWith("video/") -> "video"
                mime.startsWith("image/") -> "image"
                else -> ""
            }
            if (type.isBlank()) {
                error = "Choose an image or video."
                uploading = false
                return@launch
            }
            onMediaSelected(uri, type)
            uploading = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton(enabled = !uploading, onClick = { launcher.launch("*/*") }) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = "Add group photo or video")
        }
        if (uploading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun FynxGroupCameraPicker(context: Context, videoNoteMode: Boolean = false, onMediaSelected: (Uri, String) -> Unit) {
    var openCamera by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    IconButton(enabled = !uploading, onClick = { openCamera = true }) { Icon(Icons.Default.PhotoCamera, contentDescription = "Open FYNX group camera") }
    if (uploading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (openCamera) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { if (!uploading) openCamera = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    FynxCameraCapturePanel(
                        initialMode = if (videoNoteMode) CameraMode.VIDEO else CameraMode.PHOTO,
                        videoNoteMode = videoNoteMode,
                        onCaptured = { uri, type -> onMediaSelected(uri, if (videoNoteMode && type == "video") "video_note" else type); openCamera = false },
                        onDismiss = { if (!uploading) openCamera = false }
                    )
                }
            }
        }
    }
}

private enum class FynxGroupSocialDestination { TOOLS, INVITES, MEMBERS, CONTENT, CREATE_ANNOUNCEMENT, CREATE_POLL, CREATE_EVENT }
private enum class FynxGroupDirectoryAction { PROMOTE, DEMOTE, REMOVE }

@Composable
fun FynxGroupSocialDialog(
    group: FynxGroup,
    onDismiss: () -> Unit,
    currentUsername: String,
    onInvite: suspend (String) -> Result<Unit>,
    onMedia: (Uri, String) -> Unit,
    openContentInitially: Boolean = false,
    openInvitesInitially: Boolean = false
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var showContent by remember(group.id) { mutableStateOf(openContentInitially) }
    var destination by remember(group.id) {
        mutableStateOf(when {
            showContent -> FynxGroupSocialDestination.CONTENT
            openInvitesInitially -> FynxGroupSocialDestination.INVITES
            else -> FynxGroupSocialDestination.TOOLS
        })
    }
    var friendSearch by remember(group.id) { mutableStateOf("") }
    var friends by remember { mutableStateOf(emptyList<FynxSocialClient.User>()) }
    var friendsLoading by remember { mutableStateOf(false) }
    var friendsRefresh by remember { mutableIntStateOf(0) }
    var inviteBusy by remember { mutableStateOf<String?>(null) }
    var friendsError by remember { mutableStateOf<String?>(null) }
    var inviteMessage by remember { mutableStateOf<String?>(null) }
    var mediaMessage by remember { mutableStateOf<String?>(null) }
    var cameraMode by remember { mutableStateOf<CameraMode?>(null) }
    var content by remember { mutableStateOf<FynxGroupRemoteClient.RemoteContent?>(null) }
    var contentLoading by remember { mutableStateOf(false) }
    var contentError by remember { mutableStateOf<String?>(null) }
    var contentRefresh by remember { mutableIntStateOf(0) }
    var votingPollId by remember { mutableStateOf<String?>(null) }
    var eventActionId by remember { mutableStateOf<String?>(null) }
    var pollQuestion by remember { mutableStateOf("") }
    var pollOptionOne by remember { mutableStateOf("") }
    var pollOptionTwo by remember { mutableStateOf("") }
    var pollOptionThree by remember { mutableStateOf("") }
    var pollMultipleChoice by remember { mutableStateOf(false) }
    var pollSaving by remember { mutableStateOf(false) }
    var pollError by remember { mutableStateOf<String?>(null) }
    var announcementText by remember { mutableStateOf("") }
    var announcementSaving by remember { mutableStateOf(false) }
    var announcementError by remember { mutableStateOf<String?>(null) }
    var eventTitle by remember { mutableStateOf("") }
    var eventDescription by remember { mutableStateOf("") }
    var eventDate by remember { mutableStateOf(java.time.LocalDate.now().plusDays(1)) }
    var eventTime by remember { mutableStateOf(java.time.LocalTime.of(18, 0)) }
    var eventLocation by remember { mutableStateOf("") }
    var eventSaving by remember { mutableStateOf(false) }
    var eventError by remember { mutableStateOf<String?>(null) }
    var groupMembers by remember(group.id) { mutableStateOf(emptyList<FynxGroupRemoteClient.RemoteMember>()) }
    var membersLoading by remember(group.id) { mutableStateOf(false) }
    var membersError by remember(group.id) { mutableStateOf<String?>(null) }
    var membersRefresh by remember(group.id) { mutableIntStateOf(0) }
    var memberSearch by remember(group.id) { mutableStateOf("") }
    var memberConfirmAction by remember(group.id) { mutableStateOf<Pair<FynxGroupDirectoryAction, FynxGroupRemoteClient.RemoteMember>?>(null) }
    var memberActionSaving by remember(group.id) { mutableStateOf(false) }
    var memberActionMessage by remember(group.id) { mutableStateOf<String?>(null) }
    var memberReportTarget by remember(group.id) { mutableStateOf<String?>(null) }
    var memberReportReason by remember(group.id) { mutableStateOf("") }
    var memberReportSaving by remember(group.id) { mutableStateOf(false) }
    var memberProfile by remember(group.id) { mutableStateOf<FynxSocialClient.User?>(null) }
    var memberProfileLoading by remember(group.id) { mutableStateOf<String?>(null) }
    var memberProfileError by remember(group.id) { mutableStateOf<String?>(null) }

    val currentRole = group.members.firstOrNull {
        it.username.removePrefix("@").equals(currentUsername.removePrefix("@"), true)
    }?.role ?: FynxGroupRole.MEMBER
    val canManageContent = currentRole == FynxGroupRole.ADMIN || currentRole == FynxGroupRole.MODERATOR

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mime = runCatching { context.contentResolver.getType(uri)?.lowercase().orEmpty() }.getOrDefault("")
        val mediaType = when {
            mime.startsWith("image/") -> "image"
            mime.startsWith("video/") -> "video"
            else -> null
        }
        if (mediaType == null) {
            mediaMessage = "Choose an image or video file."
        } else {
            mediaMessage = "Media selected for the group's authenticated upload flow."
            onMedia(uri, mediaType)
        }
    }

    LaunchedEffect(destination, group.id, friendsRefresh) {
        if (destination != FynxGroupSocialDestination.INVITES) return@LaunchedEffect
        friendsLoading = true
        friends = emptyList()
        friendsError = null
        FynxSocialClient.friends(context)
            .onSuccess { friends = it }
            .onFailure { friendsError = it.message ?: "Friends could not be loaded. Check your connection and retry." }
        friendsLoading = false
    }

    LaunchedEffect(destination, group.id, contentRefresh) {
        if (destination != FynxGroupSocialDestination.CONTENT) return@LaunchedEffect
        content = FynxGroupRemoteClient.loadCachedContent(context, group.id)
        contentLoading = true
        contentError = null
        FynxGroupRemoteClient.loadContent(context, group.id)
            .onSuccess {
                content = it
                contentError = null
            }
            .onFailure {
                contentError = if (content != null) {
                    "Showing saved group content. Reconnect to refresh."
                } else {
                    it.message ?: "Group content could not be loaded. Try again."
                }
            }
        contentLoading = false
    }

    LaunchedEffect(destination, group.id, membersRefresh) {
        if (destination != FynxGroupSocialDestination.MEMBERS) return@LaunchedEffect
        membersLoading = true
        membersError = null
        FynxGroupRemoteClient.loadMembers(context, group.id)
            .onSuccess { loaded ->
                groupMembers = loaded.sortedWith(
                    compareBy<FynxGroupRemoteClient.RemoteMember> {
                        when (it.role.uppercase()) {
                            "ADMIN" -> 0
                            "MODERATOR" -> 1
                            else -> 2
                        }
                    }.thenBy { it.username.lowercase() }
                )
            }
            .onFailure {
                membersError = it.message ?: "Group members could not be loaded. Check your connection and retry."
            }
        membersLoading = false
    }

    fun navigateBack() {
        destination = when (destination) {
            FynxGroupSocialDestination.TOOLS -> {
                onDismiss()
                FynxGroupSocialDestination.TOOLS
            }
            FynxGroupSocialDestination.INVITES,
            FynxGroupSocialDestination.MEMBERS,
            FynxGroupSocialDestination.CONTENT -> FynxGroupSocialDestination.TOOLS
            FynxGroupSocialDestination.CREATE_ANNOUNCEMENT,
            FynxGroupSocialDestination.CREATE_POLL,
            FynxGroupSocialDestination.CREATE_EVENT -> FynxGroupSocialDestination.CONTENT
        }
    }

    val destinationTitle = when (destination) {
        FynxGroupSocialDestination.TOOLS -> "Group tools"
        FynxGroupSocialDestination.INVITES -> "Invite friends"
        FynxGroupSocialDestination.MEMBERS -> "Members & roles"
        FynxGroupSocialDestination.CONTENT -> "Announcements & group content"
        FynxGroupSocialDestination.CREATE_ANNOUNCEMENT -> "Create an announcement"
        FynxGroupSocialDestination.CREATE_POLL -> "Create a poll"
        FynxGroupSocialDestination.CREATE_EVENT -> "Create an event"
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF000000)) {
            Column(
                Modifier.fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    IconButton(onClick = { navigateBack() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(destinationTitle, style = MaterialTheme.typography.titleLarge, color = Color.White)
                        Text(group.name, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EABB8), maxLines = 1)
                    }
                }

                when (destination) {
                    FynxGroupSocialDestination.TOOLS -> {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "Share, organize and manage things your group can return to.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFB7C3D0)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FynxGroupToolTile(
                                    Icons.Default.Poll,
                                    "Posts, polls & events",
                                    "View group updates and organize plans",
                                    Modifier.weight(1f)
                                ) { destination = FynxGroupSocialDestination.CONTENT }
                                FynxGroupToolTile(
                                    Icons.Default.PersonAdd,
                                    "Invite friends",
                                    "Find accepted FYNX friends",
                                    Modifier.weight(1f)
                                ) {
                                    friendSearch = ""
                                    inviteMessage = null
                                    destination = FynxGroupSocialDestination.INVITES
                                }
                            }
                            FynxGroupToolTile(
                                Icons.Default.Group,
                                "Members & roles",
                                "View members and manage group roles",
                                Modifier.fillMaxWidth()
                            ) {
                                memberSearch = ""
                                memberActionMessage = null
                                membersError = null
                                destination = FynxGroupSocialDestination.MEMBERS
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FynxGroupToolTile(
                                    Icons.Default.PhotoCamera,
                                    "Camera",
                                    "Take a photo for the group",
                                    Modifier.weight(1f)
                                ) {
                                    mediaMessage = null
                                    cameraMode = CameraMode.PHOTO
                                }
                                FynxGroupToolTile(
                                    Icons.Default.PhotoCamera,
                                    "Video note",
                                    "Record a short group video",
                                    Modifier.weight(1f)
                                ) {
                                    mediaMessage = null
                                    cameraMode = CameraMode.VIDEO
                                }
                            }
                            FynxGroupToolTile(
                                Icons.Default.PhotoLibrary,
                                "Photos & videos",
                                "Choose media to send through FYNX",
                                Modifier.fillMaxWidth()
                            ) {
                                mediaMessage = null
                                galleryPicker.launch("*/*")
                            }
                            mediaMessage?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB7C3D0))
                            }
                            Text(
                                "Media is sent through the existing authenticated FYNX media pipeline. A selection is not treated as an uploaded or delivered message.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8795A4)
                            )
                        }
                    }

                    FynxGroupSocialDestination.INVITES -> {
                        Column(Modifier.fillMaxSize()) {
                            OutlinedTextField(
                                value = friendSearch,
                                onValueChange = { friendSearch = it },
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                singleLine = true,
                                label = { Text("Search friends") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                            )
                            if (friendsLoading) {
                                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    CircularProgressIndicator(color = Color(0xFF007FFF))
                                }
                            } else if (friendsError != null) {
                                Column(
                                    Modifier.fillMaxWidth().weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                                ) {
                                    Text(friendsError.orEmpty(), color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodyMedium)
                                    OutlinedButton(onClick = { friendsRefresh++ }) { Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Retry") }
                                }
                            } else {
                                val filteredFriends = friends.filter { friend ->
                                    friend.username.contains(friendSearch.trim().removePrefix("@"), ignoreCase = true) ||
                                        friend.displayName.contains(friendSearch.trim(), ignoreCase = true)
                                }
                                if (filteredFriends.isEmpty()) {
                                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        Text(
                                            if (friends.isEmpty()) "No confirmed FYNX friends are available to invite yet."
                                            else "No friends match your search.",
                                            color = Color(0xFFB7C3D0),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        Modifier.weight(1f).fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(filteredFriends, key = { it.username }) { friend ->
                                            val normalizedFriend = friend.username.removePrefix("@")
                                            val alreadyMember = group.members.any {
                                                it.username.removePrefix("@").equals(normalizedFriend, true)
                                            }
                                            Surface(
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(16.dp),
                                                color = Color(0xCC12161F),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                                            ) {
                                                Row(
                                                    Modifier.fillMaxWidth().padding(12.dp),
                                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                                ) {
                                                    FynxRemoteProfileAvatar(
                                                        friend.profilePhotoMediaId,
                                                        friend.displayName.ifBlank { friend.username },
                                                        Modifier.size(42.dp),
                                                        ownerUsername = friend.username
                                                    )
                                                    Spacer(Modifier.width(10.dp))
                                                    Column(Modifier.weight(1f)) {
                                                        Text(friend.displayName.ifBlank { friend.username }, color = Color.White, style = MaterialTheme.typography.titleSmall)
                                                        Text("@" + normalizedFriend, color = Color(0xFF9EABB8), style = MaterialTheme.typography.bodySmall)
                                                    }
                                                    TextButton(
                                                        enabled = !alreadyMember && friendsError == null && !friendsLoading && inviteBusy == null,
                                                        onClick = {
                                                            scope.launch {
                                                                inviteBusy = friend.username
                                                                inviteMessage = null
                                                                val latestFriends = FynxSocialClient.friends(context)
                                                                if (latestFriends.isFailure) {
                                                                    inviteMessage = latestFriends.exceptionOrNull()?.message
                                                                        ?: "Friendship could not be verified. Try again."
                                                                } else {
                                                                    val stillFriend = latestFriends.getOrNull().orEmpty().any {
                                                                        it.username.removePrefix("@").equals(normalizedFriend, true)
                                                                    }
                                                                    if (!stillFriend) {
                                                                        inviteMessage = "This account is no longer on your accepted friends list."
                                                                    } else {
                                                                        onInvite(friend.username)
                                                                            .onSuccess {
                                                                                inviteMessage = "@" + normalizedFriend + " was added to the group."
                                                                                friendsRefresh++
                                                                            }
                                                                            .onFailure {
                                                                                inviteMessage = it.message ?: "The member could not be added. Check group permissions and retry."
                                                                            }
                                                                    }
                                                                }
                                                                inviteBusy = null
                                                            }
                                                        }
                                                    ) {
                                                        Text(
                                                            when {
                                                                alreadyMember -> "In group"
                                                                inviteBusy == friend.username -> "Checking…"
                                                                else -> "Invite"
                                                            },
                                                            color = Color(0xFF58A6FF)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            inviteMessage?.let {
                                Text(it, Modifier.fillMaxWidth().padding(top = 8.dp), color = Color(0xFFB7C3D0), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    FynxGroupSocialDestination.MEMBERS -> {
                        val query = memberSearch.trim().removePrefix("@")
                        val filteredMembers = groupMembers.filter { member ->
                            query.isBlank() || member.username.removePrefix("@").contains(query, ignoreCase = true) ||
                                member.role.contains(query, ignoreCase = true)
                        }
                        val actorRole = groupMembers.firstOrNull {
                            it.username.removePrefix("@").equals(currentUsername.removePrefix("@"), true)
                        }?.role.orEmpty()
                        Column(Modifier.weight(1f).fillMaxWidth()) {
                            Text(
                                if (groupMembers.isEmpty()) "Group members" else groupMembers.size.toString() + " members",
                                color = Color(0xFFB7C3D0),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedTextField(
                                value = memberSearch,
                                onValueChange = { memberSearch = it },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
                                singleLine = true,
                                label = { Text("Search members") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                            )
                            memberActionMessage?.let {
                                Text(it, color = Color(0xFFB7C3D0), style = MaterialTheme.typography.bodySmall)
                            }
                            memberProfileError?.let {
                                Text(it, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall)
                            }
                            when {
                                membersLoading && groupMembers.isEmpty() -> {
                                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        CircularProgressIndicator(color = Color(0xFF007FFF))
                                    }
                                }
                                membersError != null && groupMembers.isEmpty() -> {
                                    Column(
                                        Modifier.fillMaxWidth().weight(1f),
                                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(membersError.orEmpty(), color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodyMedium)
                                        OutlinedButton(onClick = { membersRefresh++ }) {
                                            Icon(Icons.Default.Refresh, null)
                                            Spacer(Modifier.width(6.dp))
                                            Text("Retry")
                                        }
                                    }
                                }
                                filteredMembers.isEmpty() -> {
                                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        Text(
                                            if (groupMembers.isEmpty()) "No members were returned for this group."
                                            else "No members match your search.",
                                            color = Color(0xFFB7C3D0),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                                else -> {
                                    LazyColumn(
                                        Modifier.weight(1f).fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(filteredMembers, key = { it.username.lowercase() }) { member ->
                                            val username = member.username.removePrefix("@")
                                            val isSelf = username.equals(currentUsername.removePrefix("@"), true)
                                            val isOwner = username.equals(group.ownerUsername.removePrefix("@"), true)
                                            val canChangeRole = canChangeGroupMemberRole(
                                                actorRole, member.role, currentUsername, username, group.ownerUsername
                                            )
                                            val canRemove = canRemoveGroupMember(
                                                actorRole, member.role, currentUsername, username, group.ownerUsername
                                            )
                                            Surface(
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(16.dp),
                                                color = Color(0xCC12161F),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                                            ) {
                                                Column(
                                                    Modifier.fillMaxWidth().padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                                        Surface(
                                                            modifier = Modifier.size(42.dp),
                                                            shape = RoundedCornerShape(21.dp),
                                                            color = Color(0xFF16324D)
                                                        ) {
                                                            Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                                                Text(
                                                                    username.firstOrNull()?.uppercase() ?: "?",
                                                                    color = Color.White,
                                                                    style = MaterialTheme.typography.titleMedium
                                                                )
                                                            }
                                                        }
                                                        Spacer(Modifier.width(10.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(
                                                                (if (isSelf) "You · " else "") + "@" + username,
                                                                color = Color.White,
                                                                style = MaterialTheme.typography.titleSmall
                                                            )
                                                            Text(
                                                                member.role.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() } +
                                                                    if (isOwner) " · Group owner" else "",
                                                                color = Color(0xFF9EABB8),
                                                                style = MaterialTheme.typography.bodySmall
                                                            )
                                                            if (member.joinedAt > 0L) {
                                                                Text(
                                                                    "Joined " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                                                                        .format(java.util.Date(member.joinedAt)),
                                                                    color = Color(0xFF7F8B98),
                                                                    style = MaterialTheme.typography.labelSmall
                                                                )
                                                            }
                                                        }
                                                        TextButton(
                                                            enabled = memberProfileLoading == null,
                                                            onClick = {
                                                                scope.launch {
                                                                    memberProfileLoading = username
                                                                    memberProfileError = null
                                                                    FynxSocialClient.searchUsers(context, username)
                                                                        .onSuccess { profiles ->
                                                                            memberProfile = profiles.firstOrNull {
                                                                                it.username.removePrefix("@").equals(username, true)
                                                                            }
                                                                            if (memberProfile == null) {
                                                                                memberProfileError = "A public profile is not available for @$username."
                                                                            }
                                                                        }
                                                                        .onFailure {
                                                                            memberProfileError = it.message ?: "The member profile could not be loaded."
                                                                        }
                                                                    memberProfileLoading = null
                                                                }
                                                            }
                                                        ) {
                                                            Text(if (memberProfileLoading == username) "Loading…" else "Profile")
                                                        }
                                                    }
                                                    Row(
                                                        Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        if (canChangeRole) {
                                                            val action = if (member.role.equals("MODERATOR", true)) FynxGroupDirectoryAction.DEMOTE else FynxGroupDirectoryAction.PROMOTE
                                                            TextButton(
                                                                modifier = Modifier.weight(1f),
                                                                enabled = !memberActionSaving && memberConfirmAction == null,
                                                                onClick = {
                                                                    memberActionMessage = null
                                                                    memberConfirmAction = action to member
                                                                }
                                                            ) {
                                                                Text(if (action == FynxGroupDirectoryAction.PROMOTE) "Promote" else "Demote", color = Color(0xFF58A6FF))
                                                            }
                                                        }
                                                        if (canRemove) {
                                                            TextButton(
                                                                modifier = Modifier.weight(1f),
                                                                enabled = !memberActionSaving && memberConfirmAction == null,
                                                                onClick = {
                                                                    memberActionMessage = null
                                                                    memberConfirmAction = FynxGroupDirectoryAction.REMOVE to member
                                                                }
                                                            ) {
                                                                Icon(Icons.Default.PersonRemove, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                Spacer(Modifier.width(3.dp))
                                                                Text("Remove", color = Color(0xFFE58B8B))
                                                            }
                                                        }
                                                        if (!isSelf) {
                                                            TextButton(
                                                                modifier = Modifier.weight(1f),
                                                                enabled = !memberReportSaving && memberReportTarget == null,
                                                                onClick = {
                                                                    memberReportReason = ""
                                                                    memberReportTarget = username
                                                                }
                                                            ) {
                                                                Icon(Icons.Default.Report, contentDescription = null, modifier = Modifier.size(16.dp))
                                                                Spacer(Modifier.width(3.dp))
                                                                Text("Report", color = Color(0xFFB7C3D0))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (membersLoading && groupMembers.isNotEmpty()) {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF007FFF))
                            }
                            membersError?.let {
                                Text(it, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { membersRefresh++ }) { Text("Refresh members") }
                            }
                        }

                        memberConfirmAction?.let { (action, target) ->
                            val targetName = "@" + target.username.removePrefix("@")
                            val prompt = when (action) {
                                FynxGroupDirectoryAction.PROMOTE -> "Promote " + targetName + " to moderator?"
                                FynxGroupDirectoryAction.DEMOTE -> "Remove moderator status from " + targetName + "?"
                                FynxGroupDirectoryAction.REMOVE -> "Remove " + targetName + " from this group? This cannot be undone from this screen."
                            }
                            AlertDialog(
                                onDismissRequest = { if (!memberActionSaving) memberConfirmAction = null },
                                title = {
                                    Text(when (action) {
                                        FynxGroupDirectoryAction.PROMOTE -> "Promote member"
                                        FynxGroupDirectoryAction.DEMOTE -> "Demote moderator"
                                        FynxGroupDirectoryAction.REMOVE -> "Remove member"
                                    })
                                },
                                text = { Text(prompt) },
                                confirmButton = {
                                    TextButton(
                                        enabled = !memberActionSaving,
                                        onClick = {
                                            scope.launch {
                                                memberActionSaving = true
                                                memberActionMessage = null
                                                val result = when (action) {
                                                    FynxGroupDirectoryAction.PROMOTE -> FynxGroupRemoteClient.promoteMember(context, group.id, target.username)
                                                    FynxGroupDirectoryAction.DEMOTE -> FynxGroupRemoteClient.demoteMember(context, group.id, target.username)
                                                    FynxGroupDirectoryAction.REMOVE -> FynxGroupRemoteClient.removeMember(context, group.id, target.username)
                                                }
                                                result.onSuccess {
                                                    memberActionMessage = when (action) {
                                                        FynxGroupDirectoryAction.PROMOTE -> targetName + " is now a moderator."
                                                        FynxGroupDirectoryAction.DEMOTE -> targetName + " is now a member."
                                                        FynxGroupDirectoryAction.REMOVE -> targetName + " was removed from the group."
                                                    }
                                                    memberConfirmAction = null
                                                    membersRefresh++
                                                }.onFailure {
                                                    memberActionMessage = it.message ?: "The member change was rejected. Refresh and try again."
                                                }
                                                memberActionSaving = false
                                            }
                                        }
                                    ) { Text(if (memberActionSaving) "Saving…" else "Confirm") }
                                },
                                dismissButton = {
                                    TextButton(enabled = !memberActionSaving, onClick = { memberConfirmAction = null }) { Text("Cancel") }
                                }
                            )
                        }

                        memberProfile?.let { profile ->
                            val profileMember = groupMembers.firstOrNull {
                                it.username.removePrefix("@").equals(profile.username.removePrefix("@"), true)
                            }
                            AlertDialog(
                                onDismissRequest = { memberProfile = null },
                                title = { Text("Member profile") },
                                text = {
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        FynxRemoteProfileAvatar(
                                            profile.profilePhotoMediaId,
                                            profile.displayName.ifBlank { profile.username },
                                            Modifier.size(64.dp),
                                            ownerUsername = profile.username
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(profile.displayName.ifBlank { profile.username }, color = Color.White, style = MaterialTheme.typography.titleMedium)
                                            Text("@" + profile.username.removePrefix("@"), color = Color(0xFF9EABB8), style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                profileMember?.role?.replace('_', ' ')?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Group member",
                                                color = Color(0xFF9EABB8),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            profileMember?.joinedAt?.takeIf { it > 0L }?.let { joinedAt ->
                                                Text(
                                                    "Joined " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(joinedAt)),
                                                    color = Color(0xFF7F8B98),
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = { memberProfile = null }) { Text("Close") }
                                }
                            )
                        }

                        memberReportTarget?.let { targetUsername ->
                            AlertDialog(
                                onDismissRequest = { if (!memberReportSaving) memberReportTarget = null },
                                title = { Text("Report @" + targetUsername) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Tell the FYNX moderation team what happened. Your report is sent only after server confirmation.")
                                        OutlinedTextField(
                                            value = memberReportReason,
                                            onValueChange = { memberReportReason = it.take(500) },
                                            label = { Text("Reason") },
                                            minLines = 3,
                                            maxLines = 5
                                        )
                                    }
                                },
                                confirmButton = {
                                    TextButton(
                                        enabled = !memberReportSaving && memberReportReason.trim().length >= 5,
                                        onClick = {
                                            scope.launch {
                                                memberReportSaving = true
                                                memberActionMessage = null
                                                FynxGroupRemoteClient.reportGroup(context, group.id, memberReportReason.trim(), targetUsername)
                                                    .onSuccess {
                                                        memberActionMessage = "Your report for @" + targetUsername + " was submitted."
                                                        memberReportTarget = null
                                                    }
                                                    .onFailure {
                                                        memberActionMessage = it.message ?: "The report could not be submitted. Retry when connected."
                                                    }
                                                memberReportSaving = false
                                            }
                                        }
                                    ) { Text(if (memberReportSaving) "Sending…" else "Submit report") }
                                },
                                dismissButton = {
                                    TextButton(enabled = !memberReportSaving, onClick = { memberReportTarget = null }) { Text("Cancel") }
                                }
                            )
                        }
                    }

                    FynxGroupSocialDestination.CONTENT -> {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Group announcements, pinned posts, polls and events.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFB7C3D0)
                            )
                            if (canManageContent) {
                                OutlinedButton(
                                    onClick = {
                                        announcementText = ""
                                        announcementError = null
                                        destination = FynxGroupSocialDestination.CREATE_ANNOUNCEMENT
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Add, null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Create announcement")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            pollQuestion = ""
                                            pollOptionOne = ""
                                            pollOptionTwo = ""
                                            pollOptionThree = ""
                                            pollMultipleChoice = false
                                            pollError = null
                                            destination = FynxGroupSocialDestination.CREATE_POLL
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Icon(Icons.Default.Poll, null); Spacer(Modifier.width(5.dp)); Text("Create poll") }
                                    OutlinedButton(
                                        onClick = {
                                            eventTitle = ""
                                            eventDescription = ""
                                            eventLocation = ""
                                            eventError = null
                                            eventDate = java.time.LocalDate.now().plusDays(1)
                                            eventTime = java.time.LocalTime.of(18, 0)
                                            destination = FynxGroupSocialDestination.CREATE_EVENT
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Icon(Icons.Default.Event, null); Spacer(Modifier.width(5.dp)); Text("Create event") }
                                }
                            }
                            if (contentLoading && content == null) {
                                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    CircularProgressIndicator(color = Color(0xFF007FFF))
                                }
                            }
                            contentError?.let { message ->
                                Surface(
                                    color = Color(0xCC12161F),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Color(0xFF693A3A))
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(message, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall)
                                        OutlinedButton(onClick = { contentRefresh++ }) { Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Retry") }
                                    }
                                }
                            }
                            val loaded = content
                            if (!contentLoading && loaded != null && loaded.posts.isEmpty() && loaded.events.isEmpty()) {
                                Text("Nothing has been shared with this group yet.", color = Color(0xFFB7C3D0))
                            }
                            loaded?.posts.orEmpty().forEach { post ->
                                Surface(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color(0xCC12161F),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text("@" + post.authorUsername.removePrefix("@"), color = Color.White, style = MaterialTheme.typography.labelLarge)
                                                Text(
                                                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                                        .format(java.util.Date(post.createdAt)),
                                                    color = Color(0xFF8E9BA9),
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                            if (post.pinned) Icon(Icons.Default.PushPin, contentDescription = "Pinned post", tint = Color(0xFF58A6FF))
                                        }
                                        if (post.text.isNotBlank()) Text(post.text, color = Color(0xFFEAF1F8))
                                        post.poll?.let { poll ->
                                            Text(poll.question, color = Color.White, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                when {
                                                    poll.closed -> "Voting is closed."
                                                    poll.multipleChoice -> "Choose all options that apply."
                                                    else -> "Choose one option."
                                                },
                                                color = Color(0xFF9EABB8),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            poll.options.forEach { option ->
                                                OutlinedButton(
                                                    enabled = !poll.closed && votingPollId == null,
                                                    onClick = {
                                                        scope.launch {
                                                            votingPollId = poll.id
                                                            contentError = null
                                                            FynxGroupRemoteClient.votePoll(context, group.id, poll.id, option.id)
                                                                .onSuccess { contentRefresh++ }
                                                                .onFailure { contentError = it.message ?: "Your vote could not be saved. Retry when connected." }
                                                            votingPollId = null
                                                        }
                                                    },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text((if (option.selectedByMe) "✓ " else "") + option.text + "  •  " + option.voteCount)
                                                }
                                            }
                                        }
                                        if (post.marketplaceProductId != null) {
                                            Text("Marketplace item shared in this group", color = Color(0xFF58A6FF), style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (canManageContent) {
                                            TextButton(
                                                enabled = votingPollId == null,
                                                onClick = {
                                                    scope.launch {
                                                        contentError = null
                                                        FynxGroupRemoteClient.setGroupPostPinned(context, group.id, post.id, !post.pinned)
                                                            .onSuccess { contentRefresh++ }
                                                            .onFailure { contentError = it.message ?: "The pinned post could not be updated." }
                                                    }
                                                }
                                            ) { Text(if (post.pinned) "Unpin post" else "Pin post", color = Color(0xFF58A6FF)) }
                                        }
                                    }
                                }
                            }
                            loaded?.events.orEmpty().take(50).forEach { event ->
                                Surface(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color(0xCC12161F),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(event.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                                        if (event.description.isNotBlank()) Text(event.description, color = Color(0xFFEAF1F8))
                                        Text(
                                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                                .format(java.util.Date(event.startsAt)) + if (event.location.isBlank()) "" else " • " + event.location,
                                            color = Color(0xFF9EABB8),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            if (event.myResponse.isNullOrBlank()) "You have not responded yet."
                                            else "Your response: " + event.myResponse.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() },
                                            color = Color(0xFF9EABB8),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (event.pendingResponse) {
                                            Text("Saved on this device · waiting to sync", color = Color(0xFF58A6FF), style = MaterialTheme.typography.labelSmall)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf("GOING" to "Going", "MAYBE" to "Maybe", "NOT_GOING" to "Not going").forEach { (response, label) ->
                                                TextButton(
                                                    enabled = eventActionId == null && event.myResponse != response,
                                                    onClick = {
                                                        scope.launch {
                                                            eventActionId = event.id
                                                            FynxGroupRemoteClient.rsvpEvent(context, group.id, event.id, response)
                                                                .onSuccess { queued ->
                                                                    content = content?.let { FynxGroupRemoteClient.applyEventResponse(it, event.id, response, queued) }
                                                                    if (queued) {
                                                                        contentError = "Your RSVP is saved on this device and will sync when the connection returns."
                                                                    } else {
                                                                        contentRefresh++
                                                                    }
                                                                }
                                                                .onFailure {
                                                                    contentError = it.message ?: "Your event response could not be saved."
                                                                }
                                                            eventActionId = null
                                                        }
                                                    }
                                                ) {
                                                    Text(label + " " + when (response) {
                                                        "GOING" -> event.goingCount
                                                        "MAYBE" -> event.maybeCount
                                                        else -> event.notGoingCount
                                                    }, color = Color(0xFF58A6FF))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (contentLoading && content != null) {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF007FFF))
                        }
                    }

                    FynxGroupSocialDestination.CREATE_ANNOUNCEMENT -> {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "Share an update with everyone in this group. The announcement is published only after the FYNX server confirms it.",
                                color = Color(0xFFB7C3D0),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedTextField(
                                value = announcementText,
                                onValueChange = { announcementText = it.take(4000) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Announcement") },
                                minLines = 4,
                                maxLines = 8
                            )
                            announcementError?.let {
                                Text(it, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                enabled = !announcementSaving && announcementText.trim().length >= 2,
                                onClick = {
                                    scope.launch {
                                        announcementSaving = true
                                        announcementError = null
                                        createGroupAnnouncement(context, group.id, announcementText.trim())
                                            .onSuccess {
                                                destination = FynxGroupSocialDestination.CONTENT
                                                contentRefresh++
                                            }
                                            .onFailure {
                                                announcementError = it.message
                                                    ?: "The announcement could not be published. Check your connection and retry."
                                            }
                                        announcementSaving = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF))
                            ) {
                                if (announcementSaving) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text("Publish announcement")
                            }
                        }
                    }

                    FynxGroupSocialDestination.CREATE_POLL -> {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Ask the group a question and let members choose.", color = Color(0xFFB7C3D0))
                            OutlinedTextField(pollQuestion, { pollQuestion = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Question") }, singleLine = true)
                            OutlinedTextField(pollOptionOne, { pollOptionOne = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Option 1") }, singleLine = true)
                            OutlinedTextField(pollOptionTwo, { pollOptionTwo = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Option 2") }, singleLine = true)
                            OutlinedTextField(pollOptionThree, { pollOptionThree = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Option 3 (optional)") }, singleLine = true)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(pollMultipleChoice, { pollMultipleChoice = it })
                                Text("Allow multiple choices", color = Color(0xFFEAF1F8))
                            }
                            pollError?.let { Text(it, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall) }
                            Button(
                                enabled = !pollSaving && pollQuestion.trim().length >= 2 && pollOptionOne.isNotBlank() && pollOptionTwo.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        pollSaving = true
                                        pollError = null
                                        FynxGroupRemoteClient.createPoll(
                                            context,
                                            group.id,
                                            pollQuestion.trim(),
                                            listOf(pollOptionOne, pollOptionTwo, pollOptionThree).map { it.trim() }.filter { it.isNotBlank() },
                                            pollMultipleChoice
                                        ).onSuccess {
                                            destination = FynxGroupSocialDestination.CONTENT
                                            contentRefresh++
                                        }.onFailure {
                                            pollError = it.message ?: "The poll could not be created. Check your connection and retry."
                                        }
                                        pollSaving = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF))
                            ) {
                                if (pollSaving) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text("Create poll")
                            }
                        }
                    }

                    FynxGroupSocialDestination.CREATE_EVENT -> {
                        val selectedDateTime = eventDate.atTime(eventTime)
                        val isFutureEvent = selectedDateTime.isAfter(java.time.LocalDateTime.now())
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Choose the local date and time for your group event.", color = Color(0xFFB7C3D0))
                            OutlinedTextField(eventTitle, { eventTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Event name") }, singleLine = true)
                            OutlinedTextField(eventDescription, { eventDescription = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Details (optional)") }, minLines = 2, maxLines = 4)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        android.app.DatePickerDialog(
                                            context,
                                            { _, year, month, day -> eventDate = java.time.LocalDate.of(year, month + 1, day) },
                                            eventDate.year,
                                            eventDate.monthValue - 1,
                                            eventDate.dayOfMonth
                                        ).show()
                                    }
                                ) {
                                    Icon(Icons.Default.Event, null)
                                    Spacer(Modifier.width(5.dp))
                                    Text(eventDate.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")))
                                }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        android.app.TimePickerDialog(
                                            context,
                                            { _, hour, minute -> eventTime = java.time.LocalTime.of(hour, minute) },
                                            eventTime.hour,
                                            eventTime.minute,
                                            false
                                        ).show()
                                    }
                                ) {
                                    Text(eventTime.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")))
                                }
                            }
                            Text(
                                if (isFutureEvent) "Time zone: " + java.time.ZoneId.systemDefault().id
                                else "Choose a future date and time.",
                                color = if (isFutureEvent) Color(0xFF9EABB8) else Color(0xFFE58B8B),
                                style = MaterialTheme.typography.bodySmall
                            )
                            OutlinedTextField(eventLocation, { eventLocation = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Location or online") }, singleLine = true)
                            eventError?.let { Text(it, color = Color(0xFFE58B8B), style = MaterialTheme.typography.bodySmall) }
                            Button(
                                enabled = !eventSaving && eventTitle.trim().length >= 2 && isFutureEvent,
                                onClick = {
                                    scope.launch {
                                        eventSaving = true
                                        eventError = null
                                        val startsAtResult = runCatching {
                                            groupEventInstant(eventDate, eventTime, java.time.ZoneId.systemDefault())
                                        }
                                        if (startsAtResult.isFailure) {
                                            eventError = startsAtResult.exceptionOrNull()?.message
                                                ?: "Choose a valid local event time."
                                            eventSaving = false
                                            return@launch
                                        }
                                        val startsAt = startsAtResult.getOrThrow()
                                        FynxGroupRemoteClient.createEvent(context, group.id, eventTitle.trim(), eventDescription.trim(), startsAt, eventLocation.trim())
                                            .onSuccess {
                                                destination = FynxGroupSocialDestination.CONTENT
                                                contentRefresh++
                                            }
                                            .onFailure {
                                                eventError = it.message ?: "The event could not be created. Check your connection and retry."
                                            }
                                        eventSaving = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF))
                            ) {
                                if (eventSaving) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text("Create event")
                            }
                        }
                    }
                }
            }
        }
    }

    cameraMode?.let { mode ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { cameraMode = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(Modifier.fillMaxSize(), color = Color.Black) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    FynxCameraCapturePanel(
                        initialMode = mode,
                        videoNoteMode = mode == CameraMode.VIDEO,
                        onCaptured = { uri, type ->
                            onMedia(uri, if (mode == CameraMode.VIDEO && type == "video") "video_note" else type)
                            mediaMessage = "Recording selected for the group's authenticated media pipeline."
                            cameraMode = null
                        },
                        onDismiss = { cameraMode = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun FynxGroupToolTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC12161F),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFF007FFF), modifier = Modifier.size(24.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, color = Color(0xFF9EABB8), style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun groupEventInstant(
    date: java.time.LocalDate,
    time: java.time.LocalTime,
    zoneId: java.time.ZoneId
): String {
    val localDateTime = date.atTime(time)
    val validOffsets = zoneId.rules.getValidOffsets(localDateTime)
    require(validOffsets.isNotEmpty()) {
        "That local time does not exist because the clocks move forward. Choose another event time."
    }
    // During a fall-back overlap, use the earlier offset consistently.
    return localDateTime.atOffset(validOffsets.first()).toInstant().toString()
}

internal fun canChangeGroupMemberRole(
    actorRole: String,
    targetRole: String,
    actorUsername: String,
    targetUsername: String,
    ownerUsername: String
): Boolean {
    val targetIsProtected = targetUsername.removePrefix("@").equals(ownerUsername.removePrefix("@"), true) ||
        targetUsername.removePrefix("@").equals(actorUsername.removePrefix("@"), true)
    return actorRole.equals("ADMIN", true) && !targetIsProtected &&
        (targetRole.equals("MEMBER", true) || targetRole.equals("MODERATOR", true))
}

internal fun canRemoveGroupMember(
    actorRole: String,
    targetRole: String,
    actorUsername: String,
    targetUsername: String,
    ownerUsername: String
): Boolean {
    val targetIsProtected = targetUsername.removePrefix("@").equals(ownerUsername.removePrefix("@"), true) ||
        targetUsername.removePrefix("@").equals(actorUsername.removePrefix("@"), true)
    val managerCanRemove = actorRole.equals("ADMIN", true) || actorRole.equals("MODERATOR", true)
    val roleAllowed = actorRole.equals("ADMIN", true) &&
        (targetRole.equals("MEMBER", true) || targetRole.equals("MODERATOR", true)) ||
        actorRole.equals("MODERATOR", true) && targetRole.equals("MEMBER", true)
    return managerCanRemove && roleAllowed && !targetIsProtected
}

private suspend fun createGroupAnnouncement(context: Context, groupId: String, text: String): Result<Unit> = runCatching {
    require(groupId.isNotBlank()) { "A group is required to publish an announcement." }
    require(text.trim().length >= 2) { "Write an announcement before publishing." }
    val body = org.json.JSONObject().put("text", text.trim()).toString()
    FynxBackendClient.postJson(context, "/api/groups/$groupId/posts", body).getOrThrow()
    Unit
}

fun createGroupMediaMessage(uri: Uri, type: String = "image"): ChatMessage = ChatMessage(text = if (type == "video") "Video" else "Photo", fromMe = true, id = java.util.UUID.randomUUID().toString(), delivered = false, read = false, attachmentUri = uri.toString(), attachmentType = type)


@Composable
fun FynxGroupLocationShareDialog(onDismiss: () -> Unit, onShare: (String, String) -> Unit) {
    var place by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share a location") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter a place or address to share a map link with the group. This does not read your device's GPS location.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(place, { place = it }, label = { Text("Place or address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(details, { details = it }, label = { Text("Directions or note (optional)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = place.trim().isNotBlank(), onClick = { onShare(place.trim(), details.trim()) }) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun FynxGroupContactShareDialog(onDismiss: () -> Unit, onShare: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share a contact") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Share the contact details you choose with this group.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(name, { name = it }, label = { Text("Contact name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            }
        },
        confirmButton = { TextButton(enabled = name.trim().isNotBlank() && phone.trim().isNotBlank(), onClick = { onShare(name.trim(), phone.trim()) }) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
