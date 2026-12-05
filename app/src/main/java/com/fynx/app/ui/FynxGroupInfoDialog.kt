package com.fynx.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.launch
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
    onOpenSettings: () -> Unit,
    onOpenProfile: (String) -> Unit = {}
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
    val context=LocalContext.current
    val uriHandler=LocalUriHandler.current
    val scope=rememberCoroutineScope()
    var category by remember(group.id){mutableStateOf("media")}
    var sharedItems by remember(group.id,category){mutableStateOf<List<FynxGroupRemoteClient.RemoteSharedItem>>(emptyList())}
    var page by remember(group.id,category){mutableIntStateOf(0)}
    var hasMore by remember(group.id,category){mutableStateOf(false)}
    var loading by remember(group.id,category){mutableStateOf(false)}
    var loadError by remember(group.id,category){mutableStateOf<String?>(null)}
    fun loadShared(nextPage:Int){
        if(loading)return
        loading=true;loadError=null
        scope.launch {
            FynxGroupRemoteClient.loadSharedItems(context,group.id,category,nextPage).onSuccess { result ->
                if(result.category==category){
                    sharedItems=if(nextPage==0)result.items else (sharedItems+result.items).distinctBy{if(category=="links")it.id+":"+it.linkUrl else it.id}
                    page=result.page;hasMore=result.hasMore
                }
            }.onFailure{loadError="Shared content could not be loaded. Refresh and try again."}
            loading=false
        }
    }
    LaunchedEffect(group.id,category){loadShared(0)}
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
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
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
                        Modifier.fillMaxWidth().padding(22.dp),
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
                                Row(
                                    Modifier.fillMaxWidth().clickable { onOpenProfile(member.username) },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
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
                    modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(22.dp),
                    colors=CardDefaults.cardColors(containerColor=Color(0xCC12161F))
                ){
                    Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Text("Shared content",style=MaterialTheme.typography.titleMedium,color=Color.White)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            listOf("media" to "Media","files" to "Files","links" to "Links").forEach{(key,label)->
                                FilterChip(selected=category==key,onClick={category=key},label={Text(label)})
                            }
                        }
                        if(loading&&sharedItems.isEmpty())CircularProgressIndicator(color=Color(0xFF007FFF))
                        else if(loadError!=null&&sharedItems.isEmpty())Text(loadError.orEmpty(),color=Color(0xFFFF9A9A))
                        else if(sharedItems.isEmpty())Text("Nothing shared here yet.",color=Color(0xFF9EABB8))
                        else sharedItems.forEach{item->
                            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                if(category=="links"){
                                    TextButton(onClick={item.linkUrl?.let{url->runCatching{uriHandler.openUri(url)}}},enabled=!item.linkUrl.isNullOrBlank()){
                                        Text(item.linkUrl?:item.text,color=Color(0xFF8FBFFF))
                                    }
                                }else{
                                    Text(if(category=="media")item.attachmentType.orEmpty().replaceFirstChar{it.uppercase()} else "Shared file",color=Color.White)
                                    if(category=="media"&&!item.attachmentUrl.isNullOrBlank())FynxRemoteMedia(
                                        mediaUrl=item.attachmentUrl,
                                        type=if(item.attachmentType=="video"||item.attachmentType=="video_note")"video" else "image",
                                        modifier=Modifier.fillMaxWidth().heightIn(max=190.dp),
                                        autoPlay=false,
                                        allowImagePreview=true,
                                        expiresAt=item.expiresAt
                                    )
                                    if(category=="files")Text("Open the original message to preview or download this attachment.",color=Color(0xFF9EABB8),style=MaterialTheme.typography.bodySmall)
                                }
                                Text("Shared by @${item.senderUsername}",color=Color(0xFF9EABB8),style=MaterialTheme.typography.labelSmall)
                            }
                            Divider(color=Color(0x332F80ED))
                        }
                        if(loadError!=null&&sharedItems.isNotEmpty())Text(loadError.orEmpty(),color=Color(0xFFFF9A9A))
                        if(hasMore)Button(onClick={loadShared(page+1)},enabled=!loading,colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF007FFF))){Text(if(loading)"Loading…" else "Load more")}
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
