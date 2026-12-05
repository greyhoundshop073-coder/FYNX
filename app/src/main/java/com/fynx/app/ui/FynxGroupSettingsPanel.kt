package com.fynx.app.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal fun canEditGroupRemotePermissions(isAdmin: Boolean, hasAccessToken: Boolean, permissionsLoaded: Boolean, permissionsSaving: Boolean): Boolean =
    isAdmin && hasAccessToken && permissionsLoaded && !permissionsSaving

@Composable
fun FynxGroupSettingsPanel(groupId:String,groupName:String="Group",isAdmin:Boolean=false,onBack:()->Unit={},onClearHistory:()->Unit={}){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val prefs=remember(groupId){FynxConversationPreferences.group(context,groupId)};val storedGroup=remember(groupId){FynxGroupsStore.load(context).firstOrNull{it.id==groupId}}
    var currentGroup by remember(groupId){mutableStateOf(storedGroup)}
    var photoBusy by remember(groupId){mutableStateOf(false)}
    var photoMessage by remember(groupId){mutableStateOf<String?>(null)}
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri==null||photoBusy)return@rememberLauncherForActivityResult
        photoBusy=true;photoMessage=null
        scope.launch{
            val uploaded=runCatching{FynxProductionMessaging.uploadMedia(context,uri,context.contentResolver.getType(uri)?:"image/jpeg").getOrThrow()}
            uploaded.onSuccess{media->
                FynxGroupRemoteClient.updateGroupPhoto(context,groupId,media.id).onSuccess{savedId->
                    currentGroup?.let{updated->currentGroup=updated.copy(groupPhotoMediaId=savedId);FynxGroupsStore.updateGroup(context,currentGroup!!)}
                    photoMessage="Group photo updated."
                }.onFailure{photoMessage=it.message?:"Group photo could not be saved."}
            }.onFailure{photoMessage=it.message?:"Photo upload failed."}
            photoBusy=false
        }
    };var notifications by remember(groupId){mutableStateOf(prefs.getBoolean("notifications",true))};var mute by remember(groupId){mutableStateOf(prefs.getBoolean("mute",false))};var sendMessages by remember(groupId){mutableStateOf(true)};var sendMedia by remember(groupId){mutableStateOf(true)};var addMembers by remember(groupId){mutableStateOf(true)};var inviteLinks by remember(groupId){mutableStateOf(false)};var approveNewMembers by remember(groupId){mutableStateOf(false)};var disappearingSeconds by remember(groupId){mutableStateOf(0)};var showHistoryToNewMembers by remember(groupId){mutableStateOf(true)};var showHistoryPolicySupported by remember(groupId){mutableStateOf(false)};var joinRequestApprovalSupported by remember(groupId){mutableStateOf(false)};var invitePreviewSupported by remember(groupId){mutableStateOf(false)};var permissionsLoading by remember(groupId){mutableStateOf(false)};var permissionsLoaded by remember(groupId){mutableStateOf(false)};var permissionsSaving by remember(groupId){mutableStateOf(false)};var permissionsMessage by remember(groupId){mutableStateOf<String?>(null)};val canEditPermissions = canEditGroupRemotePermissions(isAdmin, FynxBackendClient.hasAccessToken(context), permissionsLoaded, permissionsSaving);var saveMedia by remember(groupId){mutableStateOf(prefs.getBoolean("save_media",false))};var chatHistory by remember(groupId){mutableStateOf(prefs.getBoolean("chat_history",true))};var appearance by remember(groupId){mutableStateOf(prefs.getString("appearance","FYNX Default")?:"FYNX Default")};var showWallpaper by remember{mutableStateOf(false)};var showClearDialog by remember{mutableStateOf(false)};var showResetDialog by remember{mutableStateOf(false)};var showEditInfo by remember{mutableStateOf(false)};var editName by remember{mutableStateOf(currentGroup?.name?:groupName)};var editDescription by remember{mutableStateOf(currentGroup?.description.orEmpty())};var infoMessage by remember{mutableStateOf<String?>(null)};var savingInfo by remember{mutableStateOf(false)};var inviteMessage by remember{mutableStateOf<String?>(null)};var activeInviteToken by remember(groupId){mutableStateOf<String?>(null)};var joinRequests by remember(groupId){mutableStateOf<List<FynxGroupRemoteClient.RemoteJoinRequest>>(emptyList())};var requestsLoading by remember(groupId){mutableStateOf(false)};var requestAction by remember(groupId){mutableStateOf<String?>(null)};var showReportDialog by remember(groupId){mutableStateOf(false)};var reportReason by remember(groupId){mutableStateOf("")};var reportBusy by remember(groupId){mutableStateOf(false)};var reportSubmitted by remember(groupId){mutableStateOf(false)};var reportMessage by remember(groupId){mutableStateOf<String?>(null)};var blockUsername by remember(groupId){mutableStateOf("")};var groupMembers by remember(groupId){mutableStateOf<List<FynxGroupRemoteClient.RemoteMember>>(emptyList())};var blockedMembers by remember(groupId){mutableStateOf<List<FynxGroupRemoteClient.RemoteBlockedMember>>(emptyList())};var blockBusy by remember(groupId){mutableStateOf(false)};var blockMessage by remember(groupId){mutableStateOf<String?>(null)}
    fun save(key:String,value:Boolean)=prefs.edit().putBoolean(key,value).apply()
    val permissionAccountKey = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
    val blockRequestToken = FynxBackendClient.accessToken(context)
    fun isBlockSessionCurrent(expectedAccountKey: String?, expectedToken: String?): Boolean =
        FynxBackendClient.isRequestSessionCurrent(
            expectedAccountKey,
            FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
            expectedToken,
            FynxBackendClient.accessToken(context)
        )
    suspend fun refreshServerPermissions() {
        val expectedAccountKey = permissionAccountKey
        val expectedToken = FynxBackendClient.accessToken(context)
        if (!isAdmin || expectedAccountKey == null || expectedToken.isNullOrBlank()) {
            permissionsLoaded = false
            permissionsLoading = false
            return
        }
        permissionsLoaded = false
        permissionsLoading = true
        permissionsMessage = null
        try {
            val result = FynxGroupRemoteClient.loadPermissions(context, groupId)
            val sessionCurrent = FynxBackendClient.isRequestSessionCurrent(
                expectedAccountKey,
                FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
                expectedToken,
                FynxBackendClient.accessToken(context)
            )
            if (!sessionCurrent) {
                permissionsLoaded = false
                permissionsMessage = "Your account changed. Reopen group settings to load current permissions."
                return
            }
            result.onSuccess { remote ->
                sendMessages = remote.sendMessages
                sendMedia = remote.sendMedia
                addMembers = remote.addMembers
                inviteLinks = remote.inviteLinks
                approveNewMembers = remote.approveNewMembers
                disappearingSeconds = remote.disappearingSeconds
                showHistoryToNewMembers = remote.showHistoryToNewMembers
                showHistoryPolicySupported = remote.supportsHistoryVisibility
                joinRequestApprovalSupported = remote.supportsJoinRequestApproval
                invitePreviewSupported = remote.supportsInvitePreview
                permissionsLoaded = true
                permissionsMessage = null
            }.onFailure { error ->
                permissionsLoaded = false
                permissionsMessage = error.message ?: "Unable to load group permissions."
            }
        } finally {
            permissionsLoading = false
        }
    }
    LaunchedEffect(groupId, isAdmin, permissionAccountKey) { refreshServerPermissions() }
    LaunchedEffect(groupId, permissionAccountKey, blockRequestToken) {
        groupMembers = emptyList()
        blockedMembers = emptyList()
        blockMessage = null
        val expectedAccountKey = permissionAccountKey
        val expectedToken = blockRequestToken
        if (!expectedAccountKey.isNullOrBlank() && !expectedToken.isNullOrBlank()) {
            FynxGroupRemoteClient.loadMembers(context, groupId).onSuccess { members ->
                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) groupMembers = members
            }
            FynxGroupRemoteClient.loadBlockedMembers(context, groupId).onSuccess { blocked ->
                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) blockedMembers = blocked
            }.onFailure {
                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                    blockMessage = "Blocked members could not be loaded. Retry when connected."
                }
            }
        }
    }
    fun refreshRequests(){if(!isAdmin||!permissionsLoaded||!FynxBackendClient.hasAccessToken(context)||!approveNewMembers||!joinRequestApprovalSupported)return;requestsLoading=true;scope.launch{FynxGroupRemoteClient.loadJoinRequests(context,groupId).onSuccess{joinRequests=it}.onFailure{inviteMessage=it.message?:"Unable to load join requests."};requestsLoading=false}}
    LaunchedEffect(groupId,isAdmin,approveNewMembers,joinRequestApprovalSupported,permissionsLoaded,permissionAccountKey){refreshRequests()}
    fun updatePermissions(next: FynxGroupRemoteClient.RemotePermissions) {
        val expectedAccountKey = FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase()
        val expectedToken = FynxBackendClient.accessToken(context)
        if (!canEditGroupRemotePermissions(isAdmin, !expectedToken.isNullOrBlank(), permissionsLoaded, permissionsSaving)) {
            permissionsMessage = "Load the current server permissions before changing them."
            permissionsLoaded = false
            return
        }
        if (expectedAccountKey.isNullOrBlank() || expectedToken.isNullOrBlank()) {
            permissionsLoaded = false
            permissionsMessage = "Reconnect to FYNX before changing group permissions."
            return
        }
        permissionsSaving = true
        permissionsMessage = null
        scope.launch {
            try {
                val result = FynxGroupRemoteClient.updatePermissions(context, groupId, next)
                val sessionCurrent = FynxBackendClient.isRequestSessionCurrent(
                    expectedAccountKey,
                    FynxAuthStore.accountStorageKey(context)?.trim()?.lowercase(),
                    expectedToken,
                    FynxBackendClient.accessToken(context)
                )
                if (!sessionCurrent) {
                    permissionsLoaded = false
                    permissionsMessage = "Your account changed. Reload group permissions before trying again."
                    return@launch
                }
                result.onSuccess { remote ->
                    sendMessages = remote.sendMessages
                    sendMedia = remote.sendMedia
                    addMembers = remote.addMembers
                    inviteLinks = remote.inviteLinks
                    approveNewMembers = remote.approveNewMembers
                    disappearingSeconds = remote.disappearingSeconds
                    showHistoryToNewMembers = remote.showHistoryToNewMembers
                showHistoryPolicySupported = remote.supportsHistoryVisibility
                joinRequestApprovalSupported = remote.supportsJoinRequestApproval
                invitePreviewSupported = remote.supportsInvitePreview
                    permissionsLoaded = true
                }.onFailure {
                    // A timed-out PATCH may have reached the server. Never reuse a stale
                    // full-settings snapshot for another save until GET confirms state.
                    permissionsLoaded = false
                    permissionsMessage = "Could not confirm the saved permissions. Reload them before trying again."
                }
            } finally {
                permissionsSaving = false
            }
        }
    }
    if(showReportDialog) AlertDialog(
        onDismissRequest = { if (!reportBusy) showReportDialog = false },
        title = { Text("Report this group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tell FYNX why this group should be reviewed.")
                if (!FynxBackendClient.hasAccessToken(context)) Text("Connect to FYNX before submitting this report.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                reportMessage?.let { Text(it, color = if (reportSubmitted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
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
            TextButton(enabled = !reportBusy && !reportSubmitted && FynxBackendClient.hasAccessToken(context) && reportReason.isNotBlank(), onClick = {
                reportBusy = true
                reportMessage = null
                scope.launch {
                    FynxGroupRemoteClient.reportGroup(context, groupId, reportReason)
                        .onSuccess { reportReason = ""; reportSubmitted = true; reportMessage = "Report submitted to FYNX for review." }
                        .onFailure { reportMessage = "The report could not be submitted. Check your connection and try again." }
                    reportBusy = false
                }
            }) { Text(if (reportBusy) "Submitting…" else "Submit report") }
        },
        dismissButton = { TextButton(enabled = !reportBusy, onClick = { showReportDialog = false; reportSubmitted = false }) { Text(if (reportSubmitted) "Done" else "Cancel") } }
    )
    if(showClearDialog)AlertDialog(onDismissRequest={showClearDialog=false},title={Text("Clear local group history?")},text={Text("This removes the saved copy of this group's conversation on this device. It does not delete messages from the FYNX server.")},confirmButton={TextButton(onClick={FynxChatStore.clear(context,"group_$groupId");onClearHistory();showClearDialog=false}){Text("Clear")}},dismissButton={TextButton(onClick={showClearDialog=false}){Text("Cancel")}})
    if(showResetDialog)AlertDialog(onDismissRequest={showResetDialog=false},title={Text("Reset group settings?")},text={Text("Local notification, media, history and appearance preferences will return to their FYNX defaults. Server permissions are not reset by this local action.")},confirmButton={TextButton(onClick={prefs.edit().clear().apply();FynxGroupWallpaperStore.save(context,groupId,"Classic");notifications=true;mute=false;saveMedia=false;chatHistory=true;appearance="FYNX Default";showResetDialog=false}){Text("Reset")}},dismissButton={TextButton(onClick={showResetDialog=false}){Text("Cancel")}})
    if(showEditInfo&&currentGroup!=null)AlertDialog(onDismissRequest={if(!savingInfo)showEditInfo=false},title={Text("Group information")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){OutlinedTextField(editName,{editName=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("Group name")});OutlinedTextField(editDescription,{editDescription=it},modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=4,label={Text("Description")});infoMessage?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}}},confirmButton={TextButton(enabled=!savingInfo,onClick={val existing=currentGroup?:return@TextButton;val name=editName.trim();val description=editDescription.trim();if(name.length<2||description.length<2){infoMessage="Group name and description must be at least 2 characters.";return@TextButton};val updated=existing.copy(name=name,description=description);if(FynxGroupsBatch1.validate(updated).isNotEmpty()){infoMessage="The group information could not be saved.";return@TextButton};savingInfo=true;infoMessage=null;if(!FynxGroupsStore.updateGroup(context,updated)){savingInfo=false;infoMessage="Could not save group information on this device.";return@TextButton};FynxGroupsStore.markPendingSync(context,groupId);currentGroup=updated;scope.launch{FynxGroupRemoteClient.syncGroup(context,updated).onSuccess{FynxGroupsStore.markSynced(context,groupId);savingInfo=false;showEditInfo=false}.onFailure{savingInfo=false;infoMessage="Group information saved on this device and will sync when the connection returns."}}}){Text(if(savingInfo)"Saving…" else "Save")}},dismissButton={TextButton(enabled=!savingInfo,onClick={showEditInfo=false}){Text("Cancel")}})
    Column(Modifier.fillMaxSize().background(Color(0xFF000000)).statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp), verticalArrangement=Arrangement.spacedBy(14.dp)){
        Row(Modifier.fillMaxWidth().padding(bottom=14.dp),verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,"Back")};Column(Modifier.weight(1f)){Text(currentGroup?.name?:groupName,style=MaterialTheme.typography.titleLarge);Text("Group settings",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)};Icon(Icons.Default.Group,null,tint=MaterialTheme.colorScheme.primary)}
        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom=14.dp),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xCC12161F)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    if(currentGroup?.groupPhotoMediaId.isNullOrBlank()) FynxAvatar(currentGroup?.name?:groupName,Modifier.size(88.dp))
                    else FynxRemoteProfileAvatar(currentGroup?.groupPhotoMediaId,currentGroup?.name?:groupName,Modifier.size(88.dp))
                    if(isAdmin) {
                        Surface(
                            onClick = { if(!photoBusy) photoPicker.launch("image/*") },
                            modifier = Modifier.size(30.dp),
                            shape = RoundedCornerShape(50),
                            color = Color(0xFF263442),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = .16f))
                        ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.PhotoCamera, "Change group photo", tint = Color(0xFF58A6FF), modifier = Modifier.size(17.dp)) } }
                    }
                }
                Text(currentGroup?.name?:groupName,style=MaterialTheme.typography.titleLarge,color=Color.White)
                Text(currentGroup?.description?.takeIf{it.isNotBlank()}?:"Your FYNX group",style=MaterialTheme.typography.bodyMedium,color=Color(0xFFB5C1CD))
                OutlinedButton(
                    enabled=isAdmin && !photoBusy && currentGroup!=null,
                    onClick={editName=currentGroup?.name.orEmpty();editDescription=currentGroup?.description.orEmpty();infoMessage=null;showEditInfo=true},
                    border=BorderStroke(1.dp, Color(0xFF007FFF)),
                    colors=ButtonDefaults.outlinedButtonColors(contentColor=Color(0xFF58A6FF))
                ) { Icon(Icons.Default.Edit,null);Spacer(Modifier.width(8.dp));Text("Edit group info") }
                photoMessage?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=Color(0xFFB5C1CD))}
            }
        }
        GroupSettingsSection("Notifications",Icons.Default.Notifications){GroupSwitchRow("Group notifications",notifications){notifications=it;save("notifications",it)};GroupSwitchRow("Mute notifications",mute){mute=it;save("mute",it)}}
        GroupSettingsSection("Permissions",Icons.Default.Security){if(permissionsLoading)Text("Loading server permissions…",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);if(!FynxBackendClient.hasAccessToken(context))Text("A server connection is required to change group permissions. These controls are temporarily unavailable.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);permissionsMessage?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)};if(isAdmin&&FynxBackendClient.hasAccessToken(context)&&!permissionsLoaded&&!permissionsLoading){TextButton(onClick={scope.launch{refreshServerPermissions()}}){Text("Retry loading permissions")}};GroupSwitchRow("Members can send messages",sendMessages,canEditPermissions){updatePermissions(FynxGroupRemoteClient.RemotePermissions(it,sendMedia,addMembers,inviteLinks,approveNewMembers,disappearingSeconds,showHistoryToNewMembers))};GroupSwitchRow("Members can send media and files",sendMedia,canEditPermissions){updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,it,addMembers,inviteLinks,approveNewMembers,disappearingSeconds,showHistoryToNewMembers))};GroupSwitchRow("Members can add people",addMembers,canEditPermissions){updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,sendMedia,it,inviteLinks,approveNewMembers,disappearingSeconds,showHistoryToNewMembers))};GroupSwitchRow("Invite links",inviteLinks,canEditPermissions&&(inviteLinks||invitePreviewSupported)){updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,sendMedia,addMembers,it,approveNewMembers,disappearingSeconds,showHistoryToNewMembers));if(!it){inviteMessage=null;activeInviteToken=null}};GroupSwitchRow("Approve new members",approveNewMembers,canEditPermissions&&(approveNewMembers||joinRequestApprovalSupported)){updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,sendMedia,addMembers,inviteLinks,it,disappearingSeconds,showHistoryToNewMembers))};if(!joinRequestApprovalSupported)Text("This server cannot yet store or review group join requests. You may turn this setting off, but cannot enable it until server approval support is available.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        GroupSettingsSection("Media & history",Icons.Default.Settings){GroupSwitchRow("Save received photos and videos to gallery",saveMedia,Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q){saveMedia=it;save("save_media",it)};if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q)Text("Automatic gallery saving requires Android 10 or newer.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text("Only media received in this group is saved. Existing media is not exported automatically.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Spacer(Modifier.height(6.dp));GroupSwitchRow("Show previous messages to new members",showHistoryToNewMembers,canEditPermissions&&showHistoryPolicySupported){updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,sendMedia,addMembers,inviteLinks,approveNewMembers,disappearingSeconds,it))};if(showHistoryPolicySupported)Text(if(showHistoryToNewMembers)"New members can view the existing group conversation." else "New members can only see messages sent after they join.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)else Text("This server does not yet support saving and enforcing new-member history visibility. The setting is unavailable until backend support is added.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Spacer(Modifier.height(8.dp));Text("Disappearing messages",style=MaterialTheme.typography.titleSmall,color=Color.White);Text("New messages automatically expire after the selected time. Existing messages are not changed.",style=MaterialTheme.typography.bodySmall,color=Color(0xFF9EABB8));Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.fillMaxWidth()){listOf(0 to "Off",86400 to "24 hours",604800 to "7 days",2592000 to "30 days").forEach{(seconds,label)->FilterChip(selected=disappearingSeconds==seconds,onClick={updatePermissions(FynxGroupRemoteClient.RemotePermissions(sendMessages,sendMedia,addMembers,inviteLinks,approveNewMembers,seconds,showHistoryToNewMembers))},enabled=canEditPermissions,label={Text(label)})}};if(!isAdmin)Text("Only the group admin can change the expiry period.",style=MaterialTheme.typography.bodySmall,color=Color(0xFF9EABB8));GroupActionRow("Clear local group history","Remove the saved conversation from this device",Icons.Default.DeleteOutline){showClearDialog=true}}
        GroupSettingsSection("Privacy & safety", Icons.Default.Security) {
            Text(
                "Member details in this directory use public profile information. Private contact details are not shown here.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9EABB8)
            )
            GroupActionRow("Report this group", "Send a safety report to FYNX for review", Icons.Default.Security) {
                reportMessage = null
                reportReason = ""
                reportSubmitted = false
                showReportDialog = true
            }
            OutlinedTextField(
                value = blockUsername,
                onValueChange = { blockUsername = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Member username") },
                placeholder = { Text("@username") },
                enabled = !blockBusy && isBlockSessionCurrent(permissionAccountKey, blockRequestToken)
            )
            Text(
                "Blocking hides that member's messages for your account only. Other group members are unaffected.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9EABB8)
            )
            TextButton(
                enabled = !blockBusy && blockUsername.trim().removePrefix("@").isNotBlank() &&
                    isBlockSessionCurrent(permissionAccountKey, blockRequestToken),
                onClick = {
                    val target = blockUsername.trim().removePrefix("@")
                    val member = groupMembers.firstOrNull { it.username.equals(target, true) }
                    if (member == null || member.userId.isBlank()) {
                        blockMessage = "That username is not a current group member. Refresh and try again."
                    } else {
                        val expectedAccountKey = permissionAccountKey
                        val expectedToken = blockRequestToken
                        blockBusy = true
                        blockMessage = null
                        scope.launch {
                            try {
                                if (!isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                    blockMessage = "Your account changed. Reopen group settings before changing block settings."
                                    return@launch
                                }
                                FynxGroupRemoteClient.blockMember(context, groupId, member.userId)
                                    .onSuccess {
                                        if (!isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                            blockMessage = "Your account changed. Reopen group settings before changing block settings."
                                        } else {
                                            FynxGroupRemoteClient.loadBlockedMembers(context, groupId).onSuccess { refreshed ->
                                                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) blockedMembers = refreshed
                                            }
                                            if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                                blockUsername = ""
                                                blockMessage = "Member blocked for your account."
                                            }
                                        }
                                    }.onFailure {
                                        if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                            blockMessage = "Member could not be blocked. Check your connection."
                                        }
                                    }
                            } finally {
                                blockBusy = false
                            }
                        }
                    }
                }
            ) { Text("Block member") }
            blockMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (it.contains("blocked", true) || it.contains("unblocked", true)) Color(0xFF58A6FF) else MaterialTheme.colorScheme.error
                )
            }
            if (blockedMembers.isNotEmpty()) {
                Text("Blocked by you", style = MaterialTheme.typography.titleSmall, color = Color.White)
                blockedMembers.forEach { blocked ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("@" + blocked.username, Modifier.weight(1f), color = Color(0xFFEAF1F8))
                        TextButton(
                            enabled = !blockBusy && isBlockSessionCurrent(permissionAccountKey, blockRequestToken),
                            onClick = {
                                val expectedAccountKey = permissionAccountKey
                                val expectedToken = blockRequestToken
                                blockBusy = true
                                scope.launch {
                                    try {
                                        if (!isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                            blockMessage = "Your account changed. Reopen group settings before changing block settings."
                                            return@launch
                                        }
                                        FynxGroupRemoteClient.unblockMember(context, groupId, blocked.userId)
                                            .onSuccess {
                                                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                                    blockedMembers = blockedMembers.filterNot { it.userId == blocked.userId }
                                                    blockMessage = "Member unblocked for your account."
                                                } else {
                                                    blockMessage = "Your account changed. Reopen group settings before changing block settings."
                                                }
                                            }.onFailure {
                                                if (isBlockSessionCurrent(expectedAccountKey, expectedToken)) {
                                                    blockMessage = "Member could not be unblocked."
                                                }
                                            }
                                    } finally {
                                        blockBusy = false
                                    }
                                }
                            }
                        ) { Text("Unblock") }
                    }
                }
            }
        }
        GroupSettingsSection("Appearance",Icons.Default.Settings){Text("Chat appearance",style=MaterialTheme.typography.titleSmall);Spacer(Modifier.height(6.dp));Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("FYNX Default","Light","Dark").forEach{option->FilterChip(selected=appearance==option,onClick={appearance=option;prefs.edit().putString("appearance",option).apply()},label={Text(option)})}};Spacer(Modifier.height(8.dp));OutlinedButton(onClick={showWallpaper=true},modifier=Modifier.fillMaxWidth()){Text("Group wallpaper")}}
        GroupSettingsSection("Invitations & approvals",Icons.Default.GroupAdd){
            if(isAdmin&&permissionsLoaded&&FynxBackendClient.hasAccessToken(context)&&inviteLinks){GroupActionRow("Create new invite link","Generate a server-backed shareable link",Icons.Default.GroupAdd){scope.launch{FynxGroupRemoteClient.createInvite(context,groupId).onSuccess{(token,_)->activeInviteToken=token;inviteMessage="Invite link created.";FynxShareActions.share(context,FynxSharePayload("FYNX group invite","Join ${currentGroup?.name?:groupName} on FYNX.",FynxDeepLinkParser.inviteWebLink(token,groupId)))}.onFailure{inviteMessage=it.message?:"Invite link could not be created."}}};activeInviteToken?.let{token->Text("A current server invite is ready to share.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton(onClick={FynxShareActions.share(context,FynxSharePayload("FYNX group invite","Join ${currentGroup?.name?:groupName} on FYNX.",FynxDeepLinkParser.inviteWebLink(token,groupId)))},modifier=Modifier.weight(1f)){Text("Share link")};OutlinedButton(onClick={scope.launch{FynxGroupRemoteClient.revokeInvite(context,groupId,token).onSuccess{activeInviteToken=null;inviteMessage="Invite link revoked."}.onFailure{inviteMessage=it.message?:"Invite link could not be revoked."}}},modifier=Modifier.weight(1f)){Text("Revoke")}}}}
            if(isAdmin&&permissionsLoaded&&FynxBackendClient.hasAccessToken(context)&&approveNewMembers&&joinRequestApprovalSupported){Spacer(Modifier.height(10.dp));Text("Pending join requests",style=MaterialTheme.typography.titleSmall);if(requestsLoading)Text("Loading requests…",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)else if(joinRequests.isEmpty())Text("No pending requests.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)else joinRequests.forEach{request->Card(Modifier.fillMaxWidth().padding(top=8.dp)){Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("@${request.username}",style=MaterialTheme.typography.bodyLarge);Text("Waiting for approval",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)};TextButton(enabled=requestAction==null,onClick={requestAction=request.username;scope.launch{FynxGroupRemoteClient.approveJoinRequest(context,groupId,request.username).onSuccess{joinRequests=joinRequests.filterNot{it.username.equals(request.username,true)}}.onFailure{inviteMessage=it.message?:"Could not approve request."};requestAction=null}}){Text("Approve")};TextButton(enabled=requestAction==null,onClick={requestAction=request.username;scope.launch{FynxGroupRemoteClient.rejectJoinRequest(context,groupId,request.username).onSuccess{joinRequests=joinRequests.filterNot{it.username.equals(request.username,true)}}.onFailure{inviteMessage=it.message?:"Could not reject request."};requestAction=null}}){Text("Reject")}}}}}
            if(isAdmin&&permissionsLoaded&&FynxBackendClient.hasAccessToken(context)&&!invitePreviewSupported)Text("Group invite links are unavailable until this server supports invite preview",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(isAdmin&&permissionsLoaded&&FynxBackendClient.hasAccessToken(context)&&!approveNewMembers)Text("Join-request review is unavailable until this server advertises approval support",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            inviteMessage?.let{Text(it,Modifier.padding(top=6.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        GroupSettingsSection("Group management",Icons.Default.Settings){
            GroupActionRow("Reset local group settings","Restore FYNX defaults for local preferences",Icons.Default.RestartAlt){showResetDialog=true}
        }
        if(!isAdmin)Text("Admin-only permissions are locked for members.",Modifier.padding(horizontal=4.dp,vertical=10.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if(showWallpaper)FynxGroupWallpaperDialog(groupId){showWallpaper=false}
}

@Composable private fun GroupSettingsSection(title:String,icon:androidx.compose.ui.graphics.vector.ImageVector,content:@Composable ColumnScope.()->Unit){Card(Modifier.fillMaxWidth().padding(bottom=12.dp),shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=Color(0xCC12161F)),border=BorderStroke(1.dp,Color.White.copy(alpha=.12f))){Column(Modifier.padding(16.dp)){Row(verticalAlignment=Alignment.CenterVertically){Icon(icon,null,tint=Color(0xFF168BFF));Spacer(Modifier.width(10.dp));Text(title,style=MaterialTheme.typography.titleMedium,color=Color.White)};Spacer(Modifier.height(10.dp));content()}}}
@Composable private fun GroupSwitchRow(title:String,checked:Boolean,enabled:Boolean=true,onCheckedChange:(Boolean)->Unit){Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){Text(title,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,color=if(enabled)Color(0xFFEAF1F8) else Color(0xFF84909D));Switch(checked=checked,onCheckedChange=onCheckedChange,enabled=enabled,colors=SwitchDefaults.colors(checkedThumbColor=Color.White,checkedTrackColor=Color(0xFF007FFF),uncheckedThumbColor=Color(0xFF9AA7B4),uncheckedTrackColor=Color(0xFF303A46),disabledCheckedTrackColor=Color(0xFF26384D),disabledUncheckedTrackColor=Color(0xFF242B33)))}}
@Composable private fun GroupActionRow(title:String,subtitle:String,icon:androidx.compose.ui.graphics.vector.ImageVector,onClick:()->Unit){TextButton(onClick=onClick,modifier=Modifier.fillMaxWidth()){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Icon(icon,contentDescription=null,tint=Color(0xFF168BFF));Column(Modifier.weight(1f).padding(start=12.dp),horizontalAlignment=Alignment.Start){Text(title,style=MaterialTheme.typography.bodyLarge,color=Color(0xFFEAF1F8));Text(subtitle,style=MaterialTheme.typography.bodySmall,color=Color(0xFF9EABB8))}}}}
