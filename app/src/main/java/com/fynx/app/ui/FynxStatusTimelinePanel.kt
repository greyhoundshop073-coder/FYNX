package com.fynx.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FynxStatusTimelinePanel(
    onCameraClick: () -> Unit = {},
    onCreateClick: () -> Unit = {},
    openOwnerUsername: String? = null,
    openStatusId: String? = null,
    onOpenCommandConsumed: () -> Unit = {},
    onOpenMessage: (String) -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val auth = remember(context) { FynxAuthStore.load(context) }
    val username = auth.username?.removePrefix("@").orEmpty()
    var statuses by remember { mutableStateOf<List<FynxStatus>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<FynxStatus?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    // A Home-row tap can arrive while the initial Status list is still settling on
    // the server. Retry one successful-but-unmatched owner lookup before consuming
    // the navigation command, otherwise the tap silently lands on the timeline.
    var retriedOwnerCommand by remember { mutableStateOf<String?>(null) }
    var viewerDisplayName by remember(username) { mutableStateOf(username) }
    val scope = rememberCoroutineScope()
    fun normalizedOwner(value: String): String = value.removePrefix("@").trim().lowercase()

    // A Status bubble represents an owner's stack, not only their newest update.
    // Start with the earliest unseen update so opening a bubble doesn't skip older
    // unseen content simply because the row itself is keyed by the latest update.
    fun firstUnseenStatusForOwner(ownerUsername: String, fallback: FynxStatus): FynxStatus {
        val viewedIds = FynxStatusClient.viewedStatusIds(context)
        val ownerStatuses = statuses.filterNot(FynxStatus::isExpired)
            .filter { normalizedOwner(it.ownerUsername) == normalizedOwner(ownerUsername) }
            .sortedBy { it.createdAtMillis }
        return ownerStatuses.firstOrNull { it.id !in viewedIds } ?: ownerStatuses.lastOrNull() ?: fallback
    }

    LaunchedEffect(username) {
        if (username.isNotBlank()) {
            FynxProfileRemoteClient.get(context, username).onSuccess { profile ->
                viewerDisplayName = profile.displayName.ifBlank { username }
            }
        }
    }

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            val statusResult = FynxStatusClient.list(context)
            statusResult.onSuccess { statuses = it.filterNot(FynxStatus::isExpired) }
            val failure = statusResult.exceptionOrNull()
            if (failure != null) error = failure.message ?: "Unable to load Status."
            loading = false
        }
    }

    LaunchedEffect(refreshKey) { refresh() }

    // Expiration must take effect while the Timeline or Story viewer remains open,
    // not only when the user navigates away or manually refreshes.
    LaunchedEffect(statuses) {
        val nextExpiry = statuses.minOfOrNull { it.expiresAtMillis } ?: return@LaunchedEffect
        kotlinx.coroutines.delay((nextExpiry - System.currentTimeMillis()).coerceAtLeast(1L))
        statuses = statuses.filterNot(FynxStatus::isExpired)
    }
    LaunchedEffect(selected, statuses) {
        if (selected?.isExpired() == true) selected = null
    }

    LaunchedEffect(statuses, openOwnerUsername, openStatusId, loading, error) {
        // Keep a requested Status deep link pending while loading or after a failed
        // fetch. A transient network failure must not consume the command before
        // the requested owner/status can be checked. A successful fetch consumes it
        // once, including when the target is stale or expired.
        if (loading || error != null) return@LaunchedEffect
        val hasCommand = !openStatusId.isNullOrBlank() || !openOwnerUsername.isNullOrBlank()
        if (!hasCommand) return@LaunchedEffect

        val targetStatus = openStatusId?.trim()?.takeIf { it.isNotBlank() }?.let { id ->
            statuses.firstOrNull { it.id == id && !it.isExpired() }
        } ?: openOwnerUsername?.removePrefix("@")?.trim()?.takeIf { it.isNotBlank() }?.let { target ->
            statuses.filterNot(FynxStatus::isExpired)
                .filter { normalizedOwner(it.ownerUsername) == normalizedOwner(target) }
                .maxByOrNull { it.createdAtMillis }
                ?.let { firstUnseenStatusForOwner(target, it) }
        }
        if (targetStatus != null) {
            selected = targetStatus
            retriedOwnerCommand = null
        } else {
            val requestedOwner = openOwnerUsername?.removePrefix("@")?.trim()?.takeIf { it.isNotBlank() }
            if (requestedOwner != null && openStatusId.isNullOrBlank()) {
                val normalizedTarget = normalizedOwner(requestedOwner)
                if (retriedOwnerCommand != normalizedTarget) {
                    // Re-fetch once while retaining the pending owner command. This
                    // also covers a Home tap racing the first list refresh.
                    retriedOwnerCommand = normalizedTarget
                    refreshKey++
                    return@LaunchedEffect
                }
            }
        }
        onOpenCommandConsumed()
    }

    val visibleStatuses = statuses.filterNot(FynxStatus::isExpired)
    val viewedStatusIds = FynxStatusClient.viewedStatusIds(context)
    fun ownerHasUnseen(ownerUsername: String): Boolean {
        val normalized = normalizedOwner(ownerUsername)
        return visibleStatuses.any {
            normalizedOwner(it.ownerUsername) == normalized && it.id !in viewedStatusIds
        }
    }
    val latestByOwner = visibleStatuses.groupBy { normalizedOwner(it.ownerUsername) }
        .mapNotNull { (_, values) -> values.maxByOrNull { it.createdAtMillis } }
        .sortedByDescending { it.createdAtMillis }
    val myStatus = latestByOwner.firstOrNull { normalizedOwner(it.ownerUsername) == normalizedOwner(username) }
    val recentUpdates = latestByOwner.filterNot { normalizedOwner(it.ownerUsername) == normalizedOwner(username) }
    // Keep viewer navigation consistent with the visible Status rows: own updates first,
    // then other owners in their row order. Each owner's stack still shows its own progress.
    val storyOwnerOrder = listOfNotNull(myStatus) + recentUpdates
    var menuOpen by remember { mutableStateOf(false) }
    var archiveOpen by remember { mutableStateOf(false) }
    var archivedStatuses by remember { mutableStateOf<List<FynxStatus>>(emptyList()) }
    var archiveLoading by remember { mutableStateOf(false) }
    var archiveError by remember { mutableStateOf<String?>(null) }

    fun openArchive() {
        menuOpen = false
        archiveOpen = true
        archiveLoading = true
        archiveError = null
        scope.launch {
            FynxStatusClient.archive(context)
                .onSuccess { archivedStatuses = it; archiveLoading = false }
                .onFailure { archiveError = it.message ?: "Unable to load Status archive."; archiveLoading = false }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Status", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onCameraClick) { Icon(Icons.Default.CameraAlt, "Camera") }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Status menu") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Refresh") }, onClick = { menuOpen = false; refreshKey++ })
                    DropdownMenuItem(text = { Text("Status archive") }, onClick = { openArchive() })
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 18.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 18.dp)
        ) {
            item {
                StatusHomeRow(
                    ownerUsername = username,
                    ownerDisplayName = viewerDisplayName,
                    status = myStatus,
                    isMe = true,
                    onClick = { if (myStatus != null) selected = firstUnseenStatusForOwner(username, myStatus) else onCreateClick() },
                    showAdd = true,
                    unseen = myStatus != null && ownerHasUnseen(username),
                    onAddClick = onCreateClick
                )
            }
            item {
                Spacer(Modifier.height(22.dp))
                Text("Recent updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
            }
            if (recentUpdates.isEmpty()) {
                item {
                    Text(
                        if (loading) "Loading recent updates…" else "No recent updates.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            } else {
                items(recentUpdates, key = { it.ownerUsername }) { status ->
                    StatusHomeRow(
                        ownerUsername = status.ownerUsername,
                        ownerDisplayName = status.ownerDisplayName.ifBlank { status.ownerUsername },
                        status = status,
                        isMe = false,
                        onClick = { selected = firstUnseenStatusForOwner(status.ownerUsername, status) },
                        unseen = ownerHasUnseen(status.ownerUsername)
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 72.dp))
                }
            }
        }
    }

    selected?.let { initial ->
        val ownerStatuses = visibleStatuses.filter { normalizedOwner(it.ownerUsername) == normalizedOwner(initial.ownerUsername) }.sortedBy { it.createdAtMillis }
        val currentOwnerIndex = storyOwnerOrder.indexOfFirst {
            normalizedOwner(it.ownerUsername) == normalizedOwner(initial.ownerUsername)
        }
        val previousOwner = storyOwnerOrder.getOrNull(currentOwnerIndex - 1)
        val nextOwner = storyOwnerOrder.getOrNull(currentOwnerIndex + 1)
        FynxStatusStoryViewer(
            ownerStatuses,
            ownerStatuses.indexOfFirst { it.id == initial.id }.coerceAtLeast(0),
            username,
            { selected = null },
            { selected = null; refreshKey++ },
            onOpenMessage,
            onPreviousOwner = previousOwner?.let { target -> { selected = firstUnseenStatusForOwner(target.ownerUsername, target) } },
            onNextOwner = nextOwner?.let { target ->
                { selected = firstUnseenStatusForOwner(target.ownerUsername, target) }
            }
        )
    }

    if (archiveOpen) {
        StatusArchiveDialog(
            statuses = archivedStatuses,
            loading = archiveLoading,
            error = archiveError,
            onDelete = { status ->
                scope.launch {
                    FynxStatusClient.delete(context, status.id)
                        .onSuccess { archivedStatuses = archivedStatuses.filterNot { it.id == status.id } }
                        .onFailure { archiveError = it.message ?: "Status deletion failed." }
                }
            },
            onDismiss = { archiveOpen = false }
        )
    }
}

@Composable
private fun StatusAvatar(
    ownerUsername: String,
    ownerDisplayName: String,
    showAdd: Boolean = false,
    status: FynxStatus? = null,
    modifier: Modifier = Modifier,
    unseen: Boolean = true,
    onAddClick: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cachedPhotoId = remember(ownerUsername) {
        if (status != null) {
            FynxProfileRemoteClient.cachedProfilePhotoId(context, status.ownerUsername)
        } else {
            FynxProfileRemoteClient.cachedProfilePhotoId(context, ownerUsername)
        }
    }
    var profilePhotoMediaId by remember(ownerUsername) { mutableStateOf(cachedPhotoId) }
    var remoteProfileLoaded by remember(ownerUsername) { mutableStateOf(false) }
    LaunchedEffect(ownerUsername) {
        remoteProfileLoaded = false
        if (status != null) {
            FynxProfileRemoteClient.get(context, status.ownerUsername)
                .onSuccess {
                    profilePhotoMediaId = it.profilePhotoMediaId
                    remoteProfileLoaded = true
                }
                .onFailure {
                    remoteProfileLoaded = false
                }
        } else {
            FynxProfileRemoteClient.get(context, ownerUsername)
                .onSuccess {
                    profilePhotoMediaId = it.profilePhotoMediaId
                    remoteProfileLoaded = true
                }
                .onFailure {
                    remoteProfileLoaded = false
                }
        }
    }
    val avatarId = if (remoteProfileLoaded) profilePhotoMediaId else cachedPhotoId
    // Keep the status owner's identity attached even when the cached photo ID is
    // empty; the shared resolver can hydrate, invalidate, and clear that avatar.
    val avatarOwnerUsername = status?.ownerUsername ?: ownerUsername
    Box(modifier.size(58.dp)) {
        Box(
            Modifier.fillMaxSize()
                .border(
                    3.dp,
                    if (unseen) fynxStatusRingBrush() else androidx.compose.ui.graphics.Brush.sweepGradient(
                        listOf(FynxDesign.Outline, FynxDesign.Outline)
                    ),
                    CircleShape
                )
                .padding(3.dp)
        ) {
            FynxRemoteProfileAvatar(
                avatarId,
                ownerDisplayName,
                Modifier.fillMaxSize().clip(CircleShape),
                ownerUsername = avatarOwnerUsername
            )
        }
        if (showAdd) {
            IconButton(
                onClick = onAddClick,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .requiredSize(25.dp)
                    .background(Color(0xFF22C55E), CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                    .clip(CircleShape)
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Create a new Status",
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun StatusArchiveDialog(
    statuses: List<FynxStatus>,
    loading: Boolean,
    error: String?,
    onDelete: (FynxStatus) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Status archive") },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 460.dp)) {
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                    statuses.isEmpty() -> Text("Your expired Status updates will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(statuses, key = { it.id }) { status ->
                            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(status.text?.ifBlank { null } ?: statusTypeLabel(status.type), maxLines = 2)
                                        Text(
                                            formatStatusTimestamp(status.createdAtMillis) + " • Expired",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = { onDelete(status) }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}


@Composable
private fun StatusHomeRow(
    ownerUsername: String,
    ownerDisplayName: String,
    status: FynxStatus?,
    isMe: Boolean,
    onClick: () -> Unit,
    showAdd: Boolean = false,
    unseen: Boolean = false,
    onAddClick: () -> Unit = {}
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusAvatar(ownerUsername, ownerDisplayName, showAdd, status, unseen = unseen, onAddClick = onAddClick)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (isMe) "My status" else ownerDisplayName, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                if (isMe && status == null) "Tap to add status update"
                else if (isMe) "Tap to view your latest update"
                else formatStatusTimestamp(status?.createdAtMillis ?: 0L),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FynxMarketplaceStatusAttachmentCard(statusText: String) {
    val listingId = remember(statusText) {
        FynxDeepLinkParser.marketplaceListingIdFromStatusText(statusText)
    } ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    var listing by remember(listingId) { mutableStateOf<FynxMarketplaceClient.Listing?>(null) }
    var loaded by remember(listingId) { mutableStateOf(false) }

    LaunchedEffect(listingId) {
        FynxMarketplaceClient.listingById(context, listingId)
            .onSuccess { listing = it }
        loaded = true
    }

    Surface(
        onClick = {
            runCatching {
                context.startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(FynxDeepLinkParser.marketplaceAppLink(listingId))
                    )
                )
            }
        },
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val mediaId = listing?.mediaIds?.firstOrNull()
            if (!mediaId.isNullOrBlank()) {
                FynxRemoteMedia(
                    "/api/media/$mediaId",
                    "image",
                    Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
            } else {
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ShoppingBag, contentDescription = "Product image unavailable", tint = Color.White)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    listing?.title ?: if (loaded) "Marketplace product" else "Loading product…",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2
                )
                listing?.let { product ->
                    Text(
                        "${product.currency.uppercase(java.util.Locale.US)} ${String.format(java.util.Locale.US, "%,.2f", product.price)}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            !product.active -> "Listing is inactive"
                            product.quantity <= 0 -> "Currently out of stock"
                            else -> "Available on FYNX Marketplace"
                        },
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelSmall
                    )
                } ?: Text(
                    if (loaded) "Open Marketplace to check current details" else "Loading current product details",
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall
                )
                Text("View product  →", color = Color(0xFF9CC5FF), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun formatStatusTimestamp(timeMillis: Long): String {
    val now = java.util.Calendar.getInstance()
    val date = java.util.Calendar.getInstance().apply { timeInMillis = timeMillis }
    val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(timeMillis))
    return if (now.get(java.util.Calendar.YEAR) == date.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR) == date.get(java.util.Calendar.DAY_OF_YEAR)) {
        "Today, " + time
    } else {
        java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(timeMillis))
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FynxStatusStoryViewer(
    statuses: List<FynxStatus>,
    startIndex: Int,
    viewerUsername: String,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
    onOpenMessage: (String) -> Unit,
    onPreviousOwner: (() -> Unit)? = null,
    onNextOwner: (() -> Unit)? = null
) {
    if (statuses.isEmpty()) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var index by remember(statuses, startIndex) { mutableIntStateOf(startIndex) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var interactions by remember(statuses, startIndex) { mutableStateOf(FynxStatusInteractions()) }
    var interactionError by remember(statuses, startIndex) { mutableStateOf<String?>(null) }
    var replyText by remember(statuses, startIndex) { mutableStateOf("") }
    var canReplyToStatus by remember(statuses, startIndex) { mutableStateOf(false) }
    var replyRelationshipLoading by remember(statuses, startIndex) { mutableStateOf(true) }
    var replying by remember { mutableStateOf(false) }
    var replyFocused by remember { mutableStateOf(false) }
    val replyPaused = replyFocused || WindowInsets.isImeVisible
    var showReactionPicker by remember { mutableStateOf(false) }
    var showViewers by remember { mutableStateOf(false) }
    var viewers by remember(statuses, startIndex) { mutableStateOf<List<FynxStatusViewer>>(emptyList()) }
    var viewersLoading by remember(statuses, startIndex) { mutableStateOf(false) }
    var viewersError by remember(statuses, startIndex) { mutableStateOf<String?>(null) }
    var mutualFollowUsernames by remember(statuses, startIndex) { mutableStateOf<Set<String>>(emptySet()) }
    var showReplyEmojiPicker by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val status = statuses.getOrNull(index) ?: return
    val isOwnStatus = status.ownerUsername.removePrefix("@").trim()
        .equals(viewerUsername.removePrefix("@").trim(), ignoreCase = true)
    val currentStatusId by rememberUpdatedState(status.id)
    val viewerPaused = replyPaused || showReactionPicker || showViewers || menuOpen || deleting
    BackHandler(onBack = {
        when {
            showViewers -> showViewers = false
            showReactionPicker -> showReactionPicker = false
            showReplyEmojiPicker -> showReplyEmojiPicker = false
            menuOpen -> menuOpen = false
            else -> onDismiss()
        }
    })
    var statusProgress by remember(status.id) { mutableFloatStateOf(0f) }

    fun refreshInteractions() {
        val requestedStatusId = status.id
        scope.launch {
            val result = FynxStatusClient.interactions(context, requestedStatusId)
            // The viewer can move to another Status while an earlier request is in flight.
            // Never let a late response repaint the new owner's reaction/like state.
            if (currentStatusId != requestedStatusId) return@launch
            result.onSuccess { interactions = it; interactionError = null }
                .onFailure { interactionError = it.message }
        }
    }

    fun loadViewers() {
        viewers = emptyList()
        mutualFollowUsernames = emptySet()
        viewersLoading = true
        viewersError = null
        val requestedStatusId = status.id
        scope.launch {
            val result = FynxStatusClient.viewers(context, requestedStatusId)
            if (currentStatusId != requestedStatusId) return@launch
            result.onSuccess { loaded ->
                viewers = loaded
                viewersLoading = false
                FynxStatusClient.mutualFollowUsernames(context, loaded.map { it.username })
                    .onSuccess { if (currentStatusId == requestedStatusId) mutualFollowUsernames = it }
            }.onFailure {
                if (currentStatusId == requestedStatusId) {
                    viewersError = it.message ?: "Unable to load viewers."
                    viewersLoading = false
                }
            }
        }
    }

    fun movePrevious() {
        if (index > 0) {
            index--
        } else {
            onPreviousOwner?.invoke() ?: onDismiss()
        }
    }

    fun moveNext() {
        if (index < statuses.lastIndex) {
            index++
        } else {
            onNextOwner?.invoke() ?: onDismiss()
        }
    }

    LaunchedEffect(status.id) {
        // Clear every identity-bound piece of UI before the next Status data loads.
        // This avoids briefly showing the previous user's reactions or viewer names.
        interactions = FynxStatusInteractions()
        interactionError = null
        viewers = emptyList()
        viewersLoading = false
        viewersError = null
        mutualFollowUsernames = emptySet()
        showViewers = false
        showReactionPicker = false
        showReplyEmojiPicker = false
        menuOpen = false
        canReplyToStatus = false
        replyRelationshipLoading = true
        replyText = ""
        replyFocused = false
        statusProgress = 0f
        FynxStatusClient.markViewed(context, status.id)
        refreshInteractions()
    }

    LaunchedEffect(status.id, viewerUsername) {
        val requestedStatusId = status.id
        canReplyToStatus = false
        replyRelationshipLoading = true
        if (isOwnStatus) {
            replyRelationshipLoading = false
        } else {
            val result = FynxStatusClient.mutualFollowUsernames(context, listOf(status.ownerUsername))
            if (currentStatusId == requestedStatusId) {
                result.onSuccess { mutual -> canReplyToStatus = status.ownerUsername.removePrefix("@").trim().lowercase() in mutual }
                    .onFailure { canReplyToStatus = false }
                replyRelationshipLoading = false
            }
        }
    }

    LaunchedEffect(status.id, viewerPaused) {
        val duration = statusViewerAutoAdvanceMs(status)
        if (duration <= 0L) return@LaunchedEffect
        while (statusProgress < 1f) {
            if (!viewerPaused) statusProgress = (statusProgress + 50f / duration.toFloat()).coerceAtMost(1f)
            kotlinx.coroutines.delay(50L)
        }
        if (!viewerPaused) moveNext()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Box(Modifier.fillMaxSize()) {
                // Viewer media layer: Text owns the whole canvas; media preserves its natural aspect ratio.
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(status.id, index) {
                            var totalX = 0f
                            var totalY = 0f
                            detectDragGestures(
                                onDragStart = { totalX = 0f; totalY = 0f },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    totalX += dragAmount.x
                                    totalY += dragAmount.y
                                },
                                onDragEnd = {
                                    when {
                                        totalY > 140f && kotlin.math.abs(totalY) > kotlin.math.abs(totalX) -> onDismiss()
                                        totalX > 120f && kotlin.math.abs(totalX) > kotlin.math.abs(totalY) -> movePrevious()
                                        totalX < -120f && kotlin.math.abs(totalX) > kotlin.math.abs(totalY) -> moveNext()
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    when (status.type) {
                        FynxStatusType.TEXT -> StatusViewerText(status)
                        FynxStatusType.PHOTO -> status.contentUri?.let {
                            FynxRemoteMedia(
                                it,
                                "image",
                                Modifier.fillMaxSize(),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                rounded = false
                            )
                        }
                        FynxStatusType.VIDEO -> status.contentUri?.let {
                            FynxRemoteMedia(
                                it,
                                "video",
                                Modifier.fillMaxSize(),
                                loopVideo = false,
                                onVideoCompleted = { moveNext() },
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                rounded = false
                            )
                        }
                        FynxStatusType.MUSIC -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(horizontal = 28.dp)) { Surface(shape = CircleShape, color = Color.White.copy(alpha = .12f), modifier = Modifier.size(132.dp)) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, "Music Status", tint = Color.White, modifier = Modifier.size(64.dp)) } }; Text(status.musicTitle?.ifBlank { "FYNX Music" } ?: "FYNX Music", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold); Text(status.musicArtist?.ifBlank { "FYNX" } ?: "FYNX", color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.titleMedium); status.musicCatalogueId?.let { FynxRemoteAudio("/api/social/music/catalogue/$it/media", Modifier.fillMaxWidth(), status.musicDurationMs.coerceAtLeast(1_000L)) } }
                        FynxStatusType.VOICE -> status.contentUri?.let {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = Color(0xFF202A36),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        StatusAvatar(status.ownerUsername, status.ownerDisplayName, status = status, unseen = false, modifier = Modifier.size(42.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(status.ownerDisplayName.ifBlank { status.ownerUsername }, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            Text("Voice message", color = Color.White.copy(alpha = .68f), style = MaterialTheme.typography.labelSmall)
                                        }
                                        Text(formatVoiceStatusDuration(status.voiceDurationMs), color = Color.White.copy(alpha = .72f), style = MaterialTheme.typography.labelSmall)
                                    }
                                    FynxStatusVoiceWaveform()
                                    FynxRemoteAudio(
                                        mediaUrl = it,
                                        modifier = Modifier.fillMaxWidth(),
                                        maxDurationMs = status.voiceDurationMs.takeIf { duration -> duration > 0L },
                                        onPlaybackCompleted = { moveNext() },
                                        audioLabel = "Voice message"
                                    )
                                }
                            }
                        }
                    }

                    // Tap zones for previous/next status without adding visible controls.
                    // Keep the centre of the viewer available for the real media controls
                    // (video play/pause and voice/music controls). Navigation tap zones live
                    // only on the left and right edges so they cannot swallow playback taps.
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .weight(0.25f)
                                .fillMaxHeight()
                                .clickable(enabled = index > 0 || onPreviousOwner != null) { movePrevious() }
                        )
                        Spacer(Modifier.weight(0.50f).fillMaxHeight())
                        Box(
                            Modifier
                                .weight(0.25f)
                                .fillMaxHeight()
                                .clickable(enabled = index < statuses.lastIndex || onNextOwner != null) { moveNext() }
                        )
                    }
                }

                // Top overlay stays readable over every status type.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
                        }
                        StatusAvatar(
                            status.ownerUsername,
                            status.ownerDisplayName,
                            modifier = Modifier.size(38.dp),
                            status = status,
                            unseen = false
                        )
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                status.ownerDisplayName.ifBlank { status.ownerUsername },
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                formatStatusTimestamp(status.createdAtMillis),
                                color = Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, "Status menu", tint = Color.White)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        statuses.forEachIndexed { segmentIndex, _ ->
                            LinearProgressIndicator(
                                progress = {
                                    when {
                                        segmentIndex < index -> 1f
                                        segmentIndex == index -> statusProgress
                                        else -> 0f
                                    }
                                },
                                modifier = Modifier.weight(1f).height(3.dp),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.28f)
                            )
                        }
                    }
                }

                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Share") },
                        onClick = {
                            menuOpen = false
                            FynxShareActions.share(context, FynxShareActions.statusPayload(status))
                        }
                    )
                    if (isOwnStatus) {
                        DropdownMenuItem(
                            text = { Text(if (deleting) "Deleting…" else "Delete") },
                            enabled = !deleting,
                            onClick = {
                                menuOpen = false
                                deleting = true
                                deleteError = null
                                scope.launch {
                                    FynxStatusClient.delete(context, status.id)
                                        .onSuccess { onDeleted() }
                                        .onFailure {
                                            deleting = false
                                            deleteError = it.message ?: "Status deletion failed."
                                        }
                                }
                            }
                        )
                    }
                }

                // Bottom interaction bar: no counts; reply, reaction, share and send stay above system navigation.
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                            .imePadding(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FynxMarketplaceStatusAttachmentCard(status.text.orEmpty())
                        if (status.type != FynxStatusType.TEXT && FynxDeepLinkParser.marketplaceStatusCaption(status.text).isNotBlank()) {
                            Surface(
                                color = Color.White.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    FynxDeepLinkParser.marketplaceStatusCaption(status.text),
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 3,
                                    modifier = Modifier
                                        .heightIn(max = 96.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }
                        if (status.type != FynxStatusType.MUSIC) status.musicCatalogueId?.let { musicId ->
                            Surface(
                                color = Color.White.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.MusicNote, "Status music", tint = Color.White)
                                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                        Text(status.musicTitle?.ifBlank { "FYNX Music" } ?: "FYNX Music", color = Color.White, maxLines = 1)
                                        Text(status.musicArtist?.ifBlank { "FYNX" } ?: "FYNX", color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                    FynxRemoteAudio("/api/social/music/catalogue/" + musicId + "/media", Modifier.width(120.dp), status.musicDurationMs.coerceAtLeast(1_000L))
                                }
                            }
                        }
                        if (isOwnStatus) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = {
                                    showViewers = true
                                    loadViewers()
                                }) { Text("Views  ${interactions.viewCount}", color = Color.White, style = MaterialTheme.typography.labelLarge) }
                                Text("Likes  ${interactions.likeCount}", color = Color.White, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = replyText,
                                onValueChange = { replyText = it.take(1000) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp, max = 120.dp)
                                    .onFocusChanged { replyFocused = it.isFocused },
                                enabled = !replying && canReplyToStatus,
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(26.dp),
                                placeholder = { Text(if (isOwnStatus) "Your Status" else if (replyRelationshipLoading) "Checking who can reply…" else if (canReplyToStatus) "Reply to this Status…" else "Mutual follow required to reply", color = Color.White.copy(alpha = 0.72f)) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = Color.White.copy(alpha = 0.45f),
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.30f),
                                    cursorColor = Color.White,
                                    focusedPlaceholderColor = Color.White.copy(alpha = 0.72f),
                                    unfocusedPlaceholderColor = Color.White.copy(alpha = 0.72f)
                                ),
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { showReplyEmojiPicker = !showReplyEmojiPicker },
                                            enabled = !replying && canReplyToStatus
                                        ) {
                                            Icon(Icons.Default.EmojiEmotions, "Add emoji", tint = Color.White)
                                        }
                                        IconButton(
                                            enabled = !replying && canReplyToStatus && replyText.trim().isNotEmpty(),
                                            onClick = {
                                                val body = replyText.trim()
                                                if (body.isEmpty()) return@IconButton
                                                replying = true
                                                val replyStatusId = status.id
                                                scope.launch {
                                                    FynxStatusClient.reply(context, replyStatusId, body)
                                                        .onSuccess {
                                                            if (currentStatusId == replyStatusId) {
                                                                replyText = ""
                                                                showReplyEmojiPicker = false
                                                            }
                                                            refreshInteractions()
                                                        }
                                                        .onFailure { if (currentStatusId == replyStatusId) interactionError = it.message }
                                                    replying = false
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.Send, "Send reply", tint = Color.White)
                                        }
                                    }
                                }
                            )
                            IconButton(
                                onClick = {
                                    val likeStatusId = status.id
                                    scope.launch {
                                        FynxStatusClient.toggleLike(context, likeStatusId)
                                            .onSuccess { if (currentStatusId == likeStatusId) refreshInteractions() }
                                            .onFailure { if (currentStatusId == likeStatusId) interactionError = it.message }
                                    }
                                },
                                enabled = !replying
                            ) {
                                Icon(
                                    if (interactions.likedByMe) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    "Like Status (${interactions.likeCount})",
                                    tint = if (interactions.likedByMe) Color.Red else Color.White
                                )
                            }
                            IconButton(onClick = { showReactionPicker = true }, enabled = !replying) {
                                Icon(Icons.Default.EmojiEmotions, "React", tint = Color.White)
                            }
                            IconButton(
                                onClick = { FynxShareActions.share(context, FynxShareActions.statusPayload(status)) }
                            ) {
                                Icon(Icons.Default.Share, "Share", tint = Color.White)
                            }

                        }

                        if (showReplyEmojiPicker && !replying) {
                            Surface(
                                color = Color(0xFF1F1F1F),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf("😀", "😂", "😍", "🔥", "❤️", "👍", "🎉", "😮", "🙏", "👏").forEach { emoji ->
                                        TextButton(onClick = { replyText = (replyText + emoji).take(1000) }) { Text(emoji, fontSize = 22.sp) }
                                    }
                                }
                            }
                        }
                        interactionError?.let { Text(it, color = Color(0xFFFF8A80), style = MaterialTheme.typography.labelSmall) }
                        deleteError?.let { Text(it, color = Color(0xFFFF8A80), style = MaterialTheme.typography.labelSmall) }
                    }
                }

                if (showViewers) {
                    ModalBottomSheet(
                        onDismissRequest = { showViewers = false },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        Column(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Status viewers", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    viewersLoading -> "Loading viewer details…"
                                    viewersError != null -> "Viewer details could not be loaded."
                                    else -> "${viewers.size} people viewed this Status"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (viewersLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            viewersError?.let { error ->
                                Text(error, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { loadViewers() }) { Text("Try again") }
                            }
                            if (!viewersLoading && viewers.isEmpty() && viewersError == null) {
                                Text("No viewer details yet.", modifier = Modifier.padding(vertical = 16.dp))
                            } else {
                                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                                    items(viewers, key = { it.username }) { viewer ->
                                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(42.dp)) {
                                                Box(contentAlignment = Alignment.Center) { Text(viewer.displayName.trim().firstOrNull()?.uppercase() ?: "?", fontWeight = FontWeight.SemiBold) }
                                            }
                                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                                Text(viewer.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
                                                Text("@${viewer.username} · ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(viewer.viewedAtMillis))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (viewer.reaction != null) Text(viewer.reaction, fontSize = 22.sp)
                                            else if (viewer.liked) Icon(Icons.Default.Favorite, "Liked", tint = MaterialTheme.colorScheme.error)
                                            if (viewer.username.removePrefix("@").trim().lowercase() in mutualFollowUsernames) {
                                                TextButton(onClick = {
                                                    showViewers = false
                                                    onOpenMessage(viewer.username)
                                                }) { Text("Message") }
                                            }
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }

                if (showReactionPicker && !replying) {
                    ModalBottomSheet(
                        onDismissRequest = { showReactionPicker = false },
                        containerColor = Color(0xFF1F1F1F)
                    ) {
                        Column(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)
                        ) {
                            Text("React to this Status", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            LazyRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(bottom = 18.dp)
                            ) {
                                items(listOf("❤️", "😂", "😮", "😢", "👍", "👏", "🔥", "🎉")) { emoji ->
                                    TextButton(onClick = {
                                        showReactionPicker = false
                                        val reactionStatusId = status.id
                                        scope.launch {
                                            FynxStatusClient.react(context, reactionStatusId, emoji)
                                                .onSuccess { if (currentStatusId == reactionStatusId) refreshInteractions() }
                                                .onFailure { if (currentStatusId == reactionStatusId) interactionError = it.message }
                                        }
                                    }) { Text(emoji, fontSize = 28.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusViewerText(status: FynxStatus) {
    val family = when (status.textStyle.font) {
        FynxStatusTextFont.SERIF -> FontFamily.Serif
        FynxStatusTextFont.TYPEWRITER -> FontFamily.Monospace
        else -> FontFamily.SansSerif
    }
    val weight = if (status.textStyle.font == FynxStatusTextFont.BOLD) FontWeight.Bold else FontWeight.Normal
    val textAlign = when (status.textStyle.alignment) { 0 -> TextAlign.Start; 2 -> TextAlign.End; else -> TextAlign.Center }
    val visibleText = FynxDeepLinkParser.marketplaceStatusCaption(status.text).ifBlank {
        if (FynxDeepLinkParser.marketplaceListingIdFromStatusText(status.text) != null) "View product on FYNX Marketplace" else status.text.orEmpty()
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(status.textStyle.backgroundColor))
            .padding(top = 96.dp, bottom = 190.dp),
        contentAlignment = Alignment.Center
    ) {
        val baseSize = (maxWidth.value * 0.085f).coerceIn(24f, 42f)
        val scale = when {
            visibleText.length > 900 -> 0.66f
            visibleText.length > 420 -> 0.72f
            visibleText.length > 240 -> 0.84f
            else -> 1f
        }
        val textScroll = rememberScrollState()
        Text(
            visibleText,
            color = Color(status.textStyle.foregroundColor),
            fontFamily = family,
            fontWeight = weight,
            textAlign = textAlign,
            softWrap = true,
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = (baseSize * scale).sp, lineHeight = (baseSize * 1.18f * scale).sp),
            modifier = Modifier.fillMaxWidth().verticalScroll(textScroll).padding(horizontal = 30.dp, vertical = 20.dp)
        )
    }
}


@Composable
private fun FynxStatusVoiceWaveform() {
    val heights = listOf(10, 18, 13, 25, 16, 30, 20, 12, 24, 17, 28, 14, 21, 11, 26, 16, 22, 12, 19, 27, 14, 23, 10)
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        heights.forEach { height ->
            Box(
                Modifier.weight(1f).height(height.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF8CB8E8).copy(alpha = .9f))
            )
        }
    }
}

private fun formatVoiceStatusDuration(durationMs: Long): String {
    val seconds = (durationMs.coerceAtLeast(0L) / 1_000L).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private fun statusViewerAutoAdvanceMs(status: FynxStatus): Long {
    val base = when (status.type) {
        FynxStatusType.TEXT -> (7_000L + (status.text?.length ?: 0).coerceAtMost(2_000) * 45L).coerceAtMost(30_000L)
        FynxStatusType.PHOTO -> 7_000L
        // Voice advances only when the actual audio player completes. Metadata duration
        // is not a reliable clock while a remote recording is downloading or buffering.
        FynxStatusType.VOICE -> 0L
        FynxStatusType.VIDEO -> 0L
        FynxStatusType.MUSIC -> status.musicDurationMs.coerceAtLeast(1_000L)
    }
    return if (status.musicCatalogueId != null && status.musicDurationMs > 0L) {
        kotlin.math.max(base, status.musicDurationMs.coerceAtLeast(1_000L))
    } else base
}

private fun statusTypeLabel(type: FynxStatusType) = when (type) { FynxStatusType.TEXT -> "Text"; FynxStatusType.PHOTO -> "Photo"; FynxStatusType.VIDEO -> "Video"; FynxStatusType.VOICE -> "Voice"; FynxStatusType.MUSIC -> "Music" }

private fun statusTimeLeft(createdAt: Long, now: Long = System.currentTimeMillis()): String {
    val remaining = (createdAt + FYNX_STATUS_EXPIRY_MS - now).coerceAtLeast(0L)
    val h = remaining / 3_600_000L
    val m = (remaining / 60_000L) % 60L
    return if (h > 0) "${h}h ${m}m left" else "${m}m left"
}
