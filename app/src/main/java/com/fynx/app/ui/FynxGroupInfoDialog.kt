package com.fynx.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun FynxGroupInfoDialog(
    group: FynxGroup,
    messages: List<ChatMessage>,
    canInvite: Boolean,
    onDismiss: () -> Unit,
    onManageMembers: () -> Unit,
    onInvite: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val members = remember(group.id, group.members) {
        group.members.sortedWith(
            compareBy<FynxGroupMember> {
                when (it.role) {
                    FynxGroupRole.ADMIN -> 0
                    FynxGroupRole.MODERATOR -> 1
                    FynxGroupRole.MEMBER -> 2
                }
            }.thenBy { it.username.lowercase() }
        )
    }
    val mediaCount = messages.count {
        it.attachmentUri != null && it.attachmentType in setOf("image", "video", "video_note")
    }
    val fileCount = messages.count {
        it.attachmentUri != null && it.attachmentType !in setOf("image", "video", "video_note")
    }
    val mediaItems = remember(messages) {
        messages.asReversed()
            .filter {
                it.attachmentUri != null &&
                    (it.attachmentType == null || it.attachmentType in setOf("image", "video", "video_note"))
            }
            .distinctBy { it.attachmentUri }
            .take(12)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF000000)) {
            Column(
                Modifier.fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back to group chat", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Group info", style = MaterialTheme.typography.titleLarge, color = Color.White)
                        Text("Group identity and controls", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EABB8))
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xCC12161F))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (group.groupPhotoMediaId.isNullOrBlank()) {
                            Box(
                                Modifier.size(92.dp).background(Color(0xFF007FFF), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Group, contentDescription = "Group photo", tint = Color.White, modifier = Modifier.size(42.dp))
                            }
                        } else {
                            FynxRemoteProfileAvatar(
                                mediaId = group.groupPhotoMediaId,
                                contentDescription = "Group photo for ${group.name}",
                                modifier = Modifier.size(92.dp)
                            )
                        }
                        Text(group.name, style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Text(
                            group.description.ifBlank { "No group description yet." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB7C3D0)
                        )
                        Text(
                            "${group.visibility.name.lowercase().replaceFirstChar { it.uppercase() }} group • ${members.size} members",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF8FBFFF)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onManageMembers) {
                                Icon(Icons.Default.Group, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Members")
                            }
                            OutlinedButton(onClick = onOpenSettings) {
                                Icon(Icons.Default.Settings, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Settings")
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xCC12161F))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Members and roles", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("${members.size}", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FBFFF))
                        }
                        if (members.isEmpty()) {
                            Text("Member details will appear here when the group list refreshes.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EABB8))
                        } else {
                            members.take(8).forEach { member ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    FynxAvatar(member.username, Modifier.size(36.dp), ownerUsername = member.username)
                                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                        Text("@${member.username.removePrefix("@")}", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                        Text(member.role.name.lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EABB8))
                                    }
                                }
                            }
                            if (members.size > 8) {
                                Text("${members.size - 8} more members", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EABB8))
                            }
                            OutlinedButton(onClick = onManageMembers, modifier = Modifier.fillMaxWidth()) {
                                Text("Open searchable member directory")
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xCC12161F))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Shared media and files", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("$mediaCount", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FBFFF))
                        }
                        if (mediaItems.isEmpty()) {
                            Text(
                                "Photos and videos shared in this conversation will appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF9EABB8)
                            )
                        } else {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                mediaItems.forEach { item ->
                                    Column(
                                        Modifier.width(124.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(Modifier.size(124.dp).clip(RoundedCornerShape(14.dp))) {
                                            FynxRemoteMedia(
                                                mediaUrl = item.attachmentUri.orEmpty(),
                                                type = if (item.attachmentType == "video" || item.attachmentType == "video_note") "video" else "image",
                                                modifier = Modifier.fillMaxSize(),
                                                autoPlay = false,
                                                allowImagePreview = true
                                            )
                                        }
                                        Text(
                                            if (item.attachmentType == "video" || item.attachmentType == "video_note") "Video" else "Photo",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFB7C3D0)
                                        )
                                    }
                                }
                            }
                            if (mediaItems.size < mediaCount) {
                                Text(
                                    "Showing the ${mediaItems.size} most recent unique photos and videos from the loaded conversation history.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF9EABB8)
                                )
                            }
                        }
                        if (fileCount > 0) {
                            Text(
                                "$fileCount other files are in the loaded history. Open their original messages to use them.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFB7C3D0)
                            )
                        }
                        Text(
                            "This preview uses currently loaded conversation history. A complete shared-links/files browser is not available yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9EABB8)
                        )
                    }
                }

                Button(onClick = onInvite, enabled = canInvite, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF))) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (canInvite) "Invite friends" else "Invitations unavailable")
                }
                OutlinedButton(onClick = onOpenTools, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Build, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Group tools, polls and events")
                }
                if (!canInvite) {
                    Text(
                        "Inviting members requires the current server permission and an authenticated connection.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9EABB8)
                    )
                }
            }
        }
    }
}
