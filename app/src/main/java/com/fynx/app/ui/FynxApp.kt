package com.fynx.app.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.runtime.withFrameNanos

private const val FYNX_PREVIEW_MODE = false
private data class FynxNavItem(val key: String, val label: String, val icon: ImageVector)

/** Shortens only the longest tab label when it cannot fit at the current width and font scale. */
internal fun fynxBottomNavLabel(label: String, screenWidthDp: Int, fontScale: Float): String {
    val itemWidthDp = (minOf(screenWidthDp, 560) - 68) / 5f
    return if (label == "Marketplace" && 60f * fontScale > itemWidthDp + 6f) "Market" else label
}

private fun fynxBackDestination(
    selected: String,
    notificationPreferencesOnly: Boolean,
    navigationHistory: List<String>
): String = when (selected) {
    "Contacts" -> "Chats"
    "Saved Posts", "Saved Products", "Invite", "Gifts", "To-Do", "Share", "Announcements", "Admin" -> "Features"
    "Privacy" -> "Profile"
    "Notifications" -> if (notificationPreferencesOnly) "Profile" else "Home"
    "Calendar" -> "Extra Tools"
    "Wallet" -> navigationHistory
        .getOrNull(navigationHistory.lastIndex - 1)
        ?.takeIf { it == "Marketplace" || it == "Features" }
        ?: "Features"
    "Money Tools" -> "Features"
    "Stories", "Calls" -> "Home"
    "Groups" -> "Chats"
    "Business Account" -> "Features"
    "Local Businesses" -> "Marketplace"
    "Advertising" -> "Business Account"
    "Advertising Dashboard" -> "Advertising"
    "Advertising AI", "AI Creation", "AI Photo Editor" -> "AI"
    "Seller Center" -> "Marketplace"
    else -> navigationHistory.getOrNull(navigationHistory.lastIndex - 1) ?: "Home"
}

@Composable
fun FynxApp(deepLinkDestination: FynxDeepLinkDestination? = null, deepLinkRequestId: Long = 0L) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val appConnectionManager = remember(context) { FynxAppConnectionManager(context.applicationContext) }
    val appConnectionState by appConnectionManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf("Home") }
    var profileAvatarMenuOpen by remember { mutableStateOf(false) }
    val currentSelected by rememberUpdatedState(selected)
    var navigationHistory by remember { mutableStateOf(listOf("Home")) }
    var backNavigationRequested by remember { mutableStateOf(false) }
    var openChat by remember { mutableStateOf<ChatPreview?>(null) }
    var openGroup by remember { mutableStateOf<String?>(null) }
    var profileUser by remember { mutableStateOf<String?>(null) }
    var statusOpenOwner by remember { mutableStateOf<String?>(null) }
    var statusCreatorRequested by remember { mutableStateOf(false) }
    var statusInitialMediaUri by remember { mutableStateOf<Uri?>(null) }
    var statusInitialMediaType by remember { mutableStateOf<FynxStatusType?>(null) }
    var statusComposerImmersive by remember { mutableStateOf(false) }
    var statusOpenId by remember { mutableStateOf<String?>(null) }
    var postOpenId by remember { mutableStateOf<String?>(null) }
    var postOpenCommentId by remember { mutableStateOf<String?>(null) }
    var hashtagSearchQuery by remember { mutableStateOf("") }
    var callTarget by remember { mutableStateOf<String?>(null) }
    var callVideo by remember { mutableStateOf(false) }
    var pendingIncomingCall by remember { mutableStateOf<FynxRealtimeClient.Event.Call?>(null) }
    var marketplaceListingId by remember { mutableStateOf<String?>(null) }
    var marketplaceProfileUsername by remember { mutableStateOf<String?>(null) }
    var marketplaceStatusDraft by remember { mutableStateOf<String?>(null) }
    var marketplaceAiListingId by remember { mutableStateOf<String?>(null) }
    var openChatMarketplaceListingId by remember { mutableStateOf<String?>(null) }
    var authSession by remember { mutableStateOf(if (FYNX_PREVIEW_MODE) AuthSession(AuthState.SIGNED_IN, "preview") else { val stored = FynxAuthStore.load(context); val debugOfflineSession = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 && stored.state == AuthState.SIGNED_IN; if (stored.state == AuthState.SIGNED_IN && (FynxBackendClient.hasAccessToken(context) || debugOfflineSession)) stored else AuthSession() }) }
    // Key account-scoped Marketplace screens so transient private state cannot survive an account switch.
    val marketplaceAccountKey = authSession.username?.removePrefix("@")?.trim()?.lowercase(java.util.Locale.US)?.takeIf { it.isNotBlank() } ?: "signed-out"
    var previousAuthIdentity by remember { mutableStateOf(authSession.state to authSession.username) }
    var adminRole by remember { mutableStateOf<String?>(null) }
    var notifications by remember { mutableStateOf(FynxNotificationStore.load(context)) }
    var remoteUnreadCount by remember { mutableIntStateOf(-1) }
    var inviteCode by remember { mutableStateOf<String?>(null) }
    var accent by remember { mutableStateOf(FynxPreferencesStore.loadAccent(context)) }
    var appearance by remember { mutableStateOf(FynxPreferencesStore.loadAppearance(context)) }
    var openProfileSettings by remember { mutableStateOf(false) }
    var notificationPreferencesOnly by remember { mutableStateOf(false) }
    var profileVersion by remember { mutableIntStateOf(0) }
    var remoteMyPhotoId: String? by remember(authSession.username, profileVersion) { mutableStateOf(FynxProfileRemoteClient.cachedProfilePhotoId(context, authSession.username ?: "")) }
    var remoteMyProfileLoaded by remember(authSession.username, profileVersion) {
        mutableStateOf(FynxProfileRemoteClient.hasCachedProfilePhotoEntry(context, authSession.username ?: ""))
    }
    var aiCaptionDraft by remember { mutableStateOf<String?>(null) }
    var homeCameraRequest by remember { mutableIntStateOf(0) }
    var homeCameraInitialMode by remember { mutableStateOf(CameraMode.PHOTO) }
    // Dispose the Status creator window before opening the shared CameraX dialog.
    var pendingStatusCameraMode by remember { mutableStateOf<CameraMode?>(null) }

    LaunchedEffect(pendingStatusCameraMode) {
        val requestedMode = pendingStatusCameraMode ?: return@LaunchedEffect
        withFrameNanos { }
        homeCameraInitialMode = requestedMode
        selected = "Home"
        homeCameraRequest += 1
        pendingStatusCameraMode = null
    }

    // The Home camera must leave composition before the Status composer dialog
    // is created; otherwise two full-screen Compose Dialog windows can overlap.
    LaunchedEffect(statusInitialMediaUri, statusInitialMediaType) {
        if (statusInitialMediaUri == null || statusInitialMediaType == null) return@LaunchedEffect
        withFrameNanos { }
        statusCreatorRequested = true
    }

    // Clear transient UI state owned by the previous signed-in identity.
    // Durable chat/outbox data remains partitioned by FynxAuthStore's account key.
    fun clearSessionScopedState() {
        openChat = null
        openGroup = null
        profileUser = null
        statusOpenOwner = null
        statusOpenId = null
        statusCreatorRequested = false
        statusComposerImmersive = false
        postOpenId = null
        postOpenCommentId = null
        callTarget = null
        callVideo = false
        pendingIncomingCall = null
        marketplaceListingId = null
        marketplaceProfileUsername = null
        marketplaceStatusDraft = null
        marketplaceAiListingId = null
        openChatMarketplaceListingId = null
        aiCaptionDraft = null
        navigationHistory = listOf("Home")
        selected = "Home"
        adminRole = null
        notifications = emptyList()
        remoteUnreadCount = -1
        inviteCode = null
        profileAvatarMenuOpen = false
        openProfileSettings = false
        notificationPreferencesOnly = false
        backNavigationRequested = false
        homeCameraRequest = 0
        pendingStatusCameraMode = null
        statusInitialMediaUri = null
        statusInitialMediaType = null
    }

    var navigationDirection by remember { mutableIntStateOf(1) }
    DisposableEffect(Unit) {
        FynxStatusNavigation.opener = { username -> statusOpenOwner = username; statusOpenId = null; selected = "Stories" }
        onDispose { if (FynxStatusNavigation.opener != null) FynxStatusNavigation.opener = null }
    }
    DisposableEffect(Unit) {
        onDispose { appConnectionManager.dispose() }
    }
    DisposableEffect(lifecycleOwner, authSession.state) {
        // Backend reachability is a public health probe, so the app-level connection
        // indicator must run for the supported debug saved-device session too.
        // Requiring a bearer token here leaves that session stuck at "Waiting for network".
        if (authSession.state == AuthState.SIGNED_IN) {
            lifecycleOwner.lifecycle.addObserver(appConnectionManager)
        }
        onDispose {
            appConnectionManager.stop()
            lifecycleOwner.lifecycle.removeObserver(appConnectionManager)
        }
    }

    DisposableEffect(authSession.state, authSession.username) {
        if (authSession.state == AuthState.SIGNED_IN && FynxBackendClient.hasAccessToken(context)) {
            // Keep a call-signaling socket alive while the user browses any screen.
            // The dedicated Calls panel owns media/WebRTC once the invite is routed there.
            val incomingCallListener = FynxRealtimeClient(
                context = context,
                onMessage = {},
                onEvent = { event ->
                    if (event is FynxRealtimeClient.Event.Presence) {
                        FynxOnlinePresenceStore.setOnline(event.userId, event.online)
                    }
                    if (event is FynxRealtimeClient.Event.Call &&
                        FynxIncomingCallRouting.shouldRouteInvite(
                            signalType = event.signalType,
                            currentScreen = currentSelected,
                            hasPendingIncomingCall = pendingIncomingCall != null
                        )
                    ) {
                        pendingIncomingCall = event
                        callTarget = null
                        callVideo = event.callType.equals("video", true)
                        openChat = null
                        openGroup = null
                        profileUser = null
                        selected = "Calls"
                    }
                }
            )
            incomingCallListener.connect()
            onDispose { incomingCallListener.close() }
        } else {
            onDispose {}
        }
    }

    LaunchedEffect(authSession.state, authSession.username) {
        if (authSession.state != AuthState.SIGNED_IN || !FynxBackendClient.hasAccessToken(context)) {
            FynxOnlinePresenceStore.clear()
            return@LaunchedEffect
        }
        var lastHeartbeatAttemptAtMs = 0L
        while (true) {
            val appIsForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(
                androidx.lifecycle.Lifecycle.State.STARTED
            )
            if (appIsForeground) {
                val now = System.currentTimeMillis()
                if (now - lastHeartbeatAttemptAtMs >= 60_000L) {
                    lastHeartbeatAttemptAtMs = now
                    // Record foreground activity without making presence a login or browsing dependency.
                    FynxBackendClient.postJson(context, "/api/presence/heartbeat", "{}")
                }
                FynxBackendClient.get(context, "/api/presence").onSuccess { raw ->
                    val snapshot = org.json.JSONObject(raw)
                    val ids = runCatching {
                        val users = snapshot.optJSONArray("onlineUserIds")
                        buildSet {
                            if (users != null) {
                                for (index in 0 until users.length()) add(users.optString(index).trim())
                            }
                        }
                    }.getOrDefault(emptySet())
                    val lastActiveAt = runCatching {
                        val activity = snapshot.optJSONObject("lastActiveAtByUserId")
                        buildMap {
                            if (activity != null) {
                                val keys = activity.keys()
                                while (keys.hasNext()) {
                                    val id = keys.next().trim()
                                    val timestamp = activity.optLong(id, 0L)
                                    if (id.isNotBlank() && timestamp > 0L) put(id, timestamp)
                                }
                            }
                        }
                    }.getOrDefault(emptyMap())
                    FynxOnlinePresenceStore.replaceSnapshot(ids)
                    FynxOnlinePresenceStore.replaceLastActiveSnapshot(lastActiveAt)
                }.onFailure {
                    // Fail closed for green dots while retaining last confirmed activity history.
                    FynxOnlinePresenceStore.clearOnline()
                }
            }
            delay(20_000L)
        }
    }

    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("fynx_preferences", android.content.Context.MODE_PRIVATE)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "appearance" -> appearance = FynxPreferencesStore.loadAppearance(context)
                "accent" -> accent = FynxPreferencesStore.loadAccent(context)
                "display_name", "username", "bio", "profile_photo_uri" -> profileVersion++
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    LaunchedEffect(deepLinkRequestId, deepLinkDestination) {
        when (val destination = deepLinkDestination) {
            is FynxDeepLinkDestination.Invite -> { inviteCode = destination.code; selected = "Invite" }
            FynxDeepLinkDestination.Home -> {
                openChat = null
                openGroup = null
                profileUser = null
                selected = "Home"
            }
            is FynxDeepLinkDestination.Profile -> {
                openChat = null
                openGroup = null
                profileUser = destination.username
                selected = "Home"
            }
            is FynxDeepLinkDestination.Chat -> {
                openChatMarketplaceListingId = destination.marketplaceListingId
                val normalized = destination.username.removePrefix("@").trim()
                if (normalized.isNotBlank()) {
                    val local = withContext(Dispatchers.IO) {
                        FynxChatStore.loadPreviews(context).firstOrNull {
                            it.username.removePrefix("@").equals(normalized, true)
                        }
                    }
                    val selfUsername = authSession.username?.removePrefix("@")?.trim()
                    val isSelfTarget = authSession.state == AuthState.SIGNED_IN &&
                        !selfUsername.isNullOrBlank() && selfUsername.equals(normalized, true)
                    // A self-chat smoke/deep link must not wait for remote user discovery:
                    // the signed-in account identity is already authoritative locally.
                    // In particular, an unavailable backend must not prevent the chat
                    // screen from opening for the current user.
                    val remote = if (local == null && !isSelfTarget) {
                        FynxSocialClient.searchUsers(context, normalized).getOrNull()
                            ?.firstOrNull { it.username.removePrefix("@").equals(normalized, true) }
                    } else null
                    openGroup = null
                    profileUser = null
                    val resolvedChat = local ?: remote?.let { user ->
                        ChatPreview(
                            name = user.displayName.ifBlank { normalized },
                            username = user.username.removePrefix("@").let { "@$it" },
                            lastMessage = "Start a conversation",
                            time = "Now",
                            avatarUri = user.profilePhotoMediaId?.trim()?.takeIf { it.isNotBlank() }?.let { "/api/media/$it" }
                        )
                    } ?: selfUsername?.takeIf { isSelfTarget }?.let {
                        ChatPreview(name = it, username = "@$it", lastMessage = "Start a conversation", time = "Now")
                    }
                    openChat = resolvedChat
                    if (resolvedChat != null) {
                        withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, resolvedChat) }
                    }
                }
            }
            is FynxDeepLinkDestination.Call -> {
                val normalized = destination.username.removePrefix("@").trim()
                if (normalized.isNotBlank()) {
                    callTarget = "@${normalized.lowercase()}"
                    callVideo = destination.video
                    openChat = null
                    openGroup = null
                    profileUser = null
                    selected = "Calls"
                }
            }
            is FynxDeepLinkDestination.Group -> {
                openChat = null
                profileUser = null
                openGroup = destination.id
            }
            is FynxDeepLinkDestination.Post -> { postOpenId = destination.postId; postOpenCommentId = destination.commentId; selected = "Home" }
            is FynxDeepLinkDestination.Status -> { statusOpenId = destination.statusId; statusOpenOwner = null; selected = "Stories" }
            is FynxDeepLinkDestination.Marketplace -> {
                openChat = null
                openGroup = null
                profileUser = null
                marketplaceListingId = destination.listingId
                selected = "Marketplace"
            }
            FynxDeepLinkDestination.Stories -> selected = "Stories"
            FynxDeepLinkDestination.Money -> selected = "Money Tools"
            null -> Unit
        }
    }
    LaunchedEffect(selected) {
        if (selected in setOf("Home", "Chats", "Friends", "Marketplace", "Features")) {
            backNavigationRequested = false
            navigationHistory = listOf(selected)
        } else if (backNavigationRequested) {
            backNavigationRequested = false
            navigationHistory = (navigationHistory.dropLast(1).filterNot { it == selected } + selected).ifEmpty { listOf("Home") }
        } else if (navigationHistory.lastOrNull() != selected) {
            navigationHistory = (navigationHistory + selected).takeLast(30)
        }
        if (selected != "Marketplace") marketplaceListingId = null

        // Deep-link commands are one-shot navigation intents. Once the user leaves
        // the destination surface, discard any command that was not consumed so a
        // later recomposition/navigation cannot reopen an old post or status.
        if (selected != "Home") {
            postOpenId = null
            postOpenCommentId = null
            statusCreatorRequested = false
            statusComposerImmersive = false
        }
        if (selected != "Stories") {
            statusOpenOwner = null
            statusOpenId = null
        }
    }
    LaunchedEffect(Unit) { FynxNotificationFoundation.createChannels(context); notifications = FynxNotificationStore.load(context) }
    LaunchedEffect(authSession.state, authSession.username) {
        val currentIdentity = authSession.state to authSession.username
        if (previousAuthIdentity != currentIdentity) {
            clearSessionScopedState()
            previousAuthIdentity = currentIdentity
        }
        if (authSession.state != AuthState.SIGNED_IN || !FynxBackendClient.hasAccessToken(context)) return@LaunchedEffect
        while (true) {
            FynxNotificationRemoteClient.loadFeed(context).onSuccess { feed ->
                remoteUnreadCount = feed.unreadCount
                notifications = feed.notifications
                FynxNotificationStore.save(context, feed.notifications)
            }
            kotlinx.coroutines.delay(15_000L)
        }
    }
    LaunchedEffect(authSession.state, authSession.username, profileVersion) {
        remoteMyPhotoId = FynxProfileRemoteClient.cachedProfilePhotoId(context, authSession.username ?: "")
        remoteMyProfileLoaded = FynxProfileRemoteClient.hasCachedProfilePhotoEntry(context, authSession.username ?: "")
        if (authSession.state == AuthState.SIGNED_IN && !authSession.username.isNullOrBlank() && FynxBackendClient.hasAccessToken(context)) {
            FynxProfileRemoteClient.get(context, authSession.username!!).onSuccess {
                remoteMyPhotoId = it.profilePhotoMediaId
                remoteMyProfileLoaded = true
            }
        }
        adminRole = null
        if (!FYNX_PREVIEW_MODE && authSession.state == AuthState.SIGNED_IN && FynxBackendClient.hasAccessToken(context)) {
            FynxAdminClient.dashboard(context).onSuccess { dashboard -> adminRole = dashboard.role.takeIf { it == "OWNER" || it == "ADMIN" } }
            FynxBackendClient.currentUserId(context).onFailure { error -> if (FynxBackendClient.isUnauthorizedFailure(error)) { FynxBackendClient.saveAccessToken(context, null); FynxAuthStore.clear(context); authSession = AuthSession(); clearSessionScopedState() } }
        }
    }
    if (!FYNX_PREVIEW_MODE && authSession.state != AuthState.SIGNED_IN) { FynxTheme(accent = accent, darkMode = when (appearance) { "Light" -> false; "Dark", "Charcoal Black" -> true; else -> isSystemInDarkTheme() }) { FynxAuthGate { username -> FynxAuthStore.save(context, username); authSession = AuthSession(AuthState.SIGNED_IN, username) } }; return }
    if (selected == "Admin" && adminRole == null) selected = "Features"
    val mainNav = listOf(FynxNavItem("Home", "Home", Icons.Default.Home), FynxNavItem("Chats", "Chat", Icons.Default.ChatBubbleOutline), FynxNavItem("Friends", "Friends", Icons.Default.Person), FynxNavItem("Marketplace", "Marketplace", Icons.Default.ShoppingBag), FynxNavItem("Features", "More", Icons.Default.MoreHoriz))
    val isSecondary = selected !in mainNav.map { it.key }.toSet()
    BackHandler(enabled = profileUser != null) { profileUser = null }
    BackHandler(enabled = openChat != null) { openChat = null }
    BackHandler(enabled = openGroup != null && openChat == null) { openGroup = null }
    BackHandler(enabled = openChat == null && openGroup == null && selected !in mainNav.map { it.key }.toSet()) {
        backNavigationRequested = true
        selected = fynxBackDestination(selected, notificationPreferencesOnly, navigationHistory)
        if (notificationPreferencesOnly) notificationPreferencesOnly = false
    }
    if (profileUser != null) { FynxTheme(accent = accent, darkMode = when (appearance) { "Light" -> false; "Dark", "Charcoal Black" -> true; else -> isSystemInDarkTheme() }) { OtherUserProfilePanel(
        username = profileUser!!,
        currentUsername = authSession.username,
        onBack = { profileUser = null },
        onOpenMarketplaceListing = { listingId ->
            marketplaceListingId = listingId
            profileUser = null
            selected = "Marketplace"
        },
        onOpenStatus = { statusUsername -> profileUser = null; statusOpenOwner = statusUsername; selected = "Stories" },
        onMessage = { username ->
        val normalized = username.trim().let { if (it.startsWith("@")) it else "@$it" }
        openChatMarketplaceListingId = null
        scope.launch {
            val local = withContext(Dispatchers.IO) {
                FynxChatStore.loadPreviews(context).firstOrNull { it.username.equals(normalized, true) }
            }
            val chat = local ?: ChatPreview(normalized.removePrefix("@").ifBlank { "FYNX user" }, normalized, "Start a conversation", "Now")
            withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, chat) }
            openChat = chat
            profileUser = null
        }
    }) }; return }
    if (openChat != null) { key(authSession.username) { FynxTheme(accent = accent, darkMode = when (appearance) { "Light" -> false; "Dark", "Charcoal Black" -> true; else -> isSystemInDarkTheme() }) { ConversationPanel(chat = openChat!!, marketplaceListingId = openChatMarketplaceListingId, onBack = { openChat = null; openChatMarketplaceListingId = null }, onOpenProfile = { profileUser = it; openChat = null }, onVoiceCall = { callTarget = openChat!!.username; callVideo = false; openChat = null; selected = "Calls" }, onVideoCall = { callTarget = openChat!!.username; callVideo = true; openChat = null; selected = "Calls" }) } }; return }
    if (openGroup != null) { key(authSession.username) { FynxTheme(accent = accent, darkMode = when (appearance) { "Light" -> false; "Dark", "Charcoal Black" -> true; else -> isSystemInDarkTheme() }) { FynxGroupConversationPanel(groupId = openGroup!!, currentUsername = authSession.username?.let { if (it.startsWith("@")) it else "@$it" } ?: "@preview", onBack = { openGroup = null }) } }; return }
    FynxTheme(accent = accent, darkMode = when (appearance) { "Light" -> false; "Dark", "Charcoal Black" -> true; else -> isSystemInDarkTheme() }) {
        val mainIndex = mainNav.indexOfFirst { it.key == selected }.coerceAtLeast(0)
        // Home uses one LazyColumn for the real feed. Observe its nested-scroll deltas
        // here so the existing header and floating navigation can get out of the way
        // without adding a second vertical scroll container or consuming feed gestures.
        var homeChromeProgress by remember { mutableFloatStateOf(0f) }
        var homeChromeHidden by remember { mutableStateOf(false) }
        val homeChromeMaxPx = with(LocalDensity.current) { 52.dp.toPx() }
        val homeScrollConnection = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if ((selected != "Home" && selected != "Marketplace") || source != NestedScrollSource.UserInput) return Offset.Zero
                    // Observe the feed after it has handled the gesture. Never participate
                    // in pre-scroll so the feed keeps first ownership of vertical movement.
                    val delta = -(consumed.y + available.y)
                    if (kotlin.math.abs(delta) > 0.5f) {
                        homeChromeProgress = (homeChromeProgress + delta / homeChromeMaxPx).coerceIn(0f, 1f)
                        when {
                            !homeChromeHidden && homeChromeProgress >= 0.55f -> homeChromeHidden = true
                            homeChromeHidden && homeChromeProgress <= 0.35f -> homeChromeHidden = false
                        }
                    }
                    return Offset.Zero
                }
            }
        }
        LaunchedEffect(selected) {
            homeChromeProgress = 0f
            homeChromeHidden = false
        }
        // When the IME is open, hide the floating navigation instead of moving it
        // over the Home feed. It returns automatically when the keyboard closes.
        val isKeyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val unread = if (remoteUnreadCount >= 0) remoteUnreadCount else notifications.unreadNotificationCount()
        val myProfile = remember(authSession.username, profileVersion) { FynxPreferencesStore.loadProfile(context, authSession.username) }
        val myPhoto = FynxPreferencesStore.loadProfilePhoto(context)
        Scaffold(
            modifier = Modifier.nestedScroll(homeScrollConnection),
            containerColor = if (statusCreatorRequested || statusComposerImmersive) Color.Black else MaterialTheme.colorScheme.background,
            topBar = {
            if (selected == "Profile" && openProfileSettings) {
                Spacer(Modifier.height(0.dp))
            } else if (selected == "Home" && statusCreatorRequested) {
                Spacer(Modifier.height(0.dp))
            } else if (selected == "Home") {
                // Home header is part of the normal top-bar flow, not a floating overlay.
                // This keeps the feed clear while preserving the profile, FYNX title,
                // camera, Settings and notification controls.
                Row(
                    Modifier.fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .height(52.dp * (1f - homeChromeProgress))
                        .graphicsLayer { alpha = 1f - homeChromeProgress },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(48.dp).clickable {
                            selected = "Profile"
                            openProfileSettings = false
                        }.semantics(mergeDescendants = true) { contentDescription = "Open FYNX profile" },
                        contentAlignment = Alignment.Center
                    ) {
                        if (remoteMyPhotoId != null) FynxRemoteProfileAvatar(
                            mediaId = remoteMyPhotoId,
                            contentDescription = myProfile.displayName,
                            modifier = Modifier.size(38.dp).border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape),
                            ownerUsername = myProfile.username,
                            allowImagePreview = false
                        )
                        else if (!remoteMyProfileLoaded) FynxProfileImage(myProfile.displayName, myPhoto, Modifier.size(38.dp).border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape))
                        else FynxAvatar(myProfile.displayName, Modifier.size(38.dp).border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape))
                    }
                    // The avatar and overflow menu are fixed-width siblings. Keep the
                    // brand label in the remaining space; nesting another weighted Row
                    // here makes Compose allocate overlapping bounds on narrow screens.
                    Box(
                        Modifier.size(48.dp).clickable { profileAvatarMenuOpen = true }
                            .semantics(mergeDescendants = true) { contentDescription = "Profile menu, three dots" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
                        DropdownMenu(
                            expanded = profileAvatarMenuOpen,
                            onDismissRequest = { profileAvatarMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Open profile") },
                                onClick = { profileAvatarMenuOpen = false; selected = "Profile"; openProfileSettings = false },
                                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) }
                            )
                            DropdownMenuItem(
                                text = { Text("Profile settings") },
                                onClick = { profileAvatarMenuOpen = false; selected = "Profile"; openProfileSettings = true },
                                leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) }
                            )
                        }
                    }
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (appConnectionState == FynxAppConnectionManager.State.CONNECTED) {
                            Text("FYNX", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge.copy(letterSpacing = 1.sp))
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.Verified, "Verified FYNX", tint = Color(0xFF1877F2), modifier = Modifier.size(18.dp))
                        } else {
                            var connectingDotCount by remember { mutableIntStateOf(1) }
                            LaunchedEffect(appConnectionState) {
                                if (appConnectionState != FynxAppConnectionManager.State.CONNECTING) {
                                    connectingDotCount = 1
                                    return@LaunchedEffect
                                }
                                while (true) {
                                    delay(450L)
                                    connectingDotCount = connectingDotCount % 3 + 1
                                }
                            }
                            val connectionStatusText = if (appConnectionState == FynxAppConnectionManager.State.WAITING_FOR_NETWORK) {
                                "Waiting for network..."
                            } else {
                                "Connecting" + ".".repeat(connectingDotCount)
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ) {
                                if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                            .size(18.dp)
                                            .semantics { contentDescription = connectionStatusText },
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text(
                                        connectionStatusText,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FynxGlassIconButton(onClick = { selected = "Search" }, contentDescription = "Search FYNX") {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                        FynxGlassIconButton(onClick = { homeCameraInitialMode = CameraMode.PHOTO; homeCameraRequest++ }, contentDescription = "Open FYNX camera") {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                        BadgedBox(badge = { if (unread > 0) Badge { Text(unread.toString()) } }) {
                            FynxGlassIconButton(
                                onClick = { notificationPreferencesOnly = false; selected = "Notifications" },
                                contentDescription = "Notifications"
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            } else if (selected == "Friends") {
                Row(
                    Modifier.fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterStart) {
                        FynxLargeHeaderTitle("Friends")
                    }
                }
            } else if (selected in mainNav.map { it.key }) {
                Row(
                    Modifier.fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .then(
                            if (selected == "Marketplace") {
                                Modifier
                                    .height(52.dp * (1f - homeChromeProgress))
                                    .graphicsLayer { alpha = 1f - homeChromeProgress }
                            } else {
                                Modifier
                            }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selected == "Marketplace") {
                        val marketplaceAvatarUsername = authSession.username
                            ?.removePrefix("@")
                            ?.trim()
                            .orEmpty()
                        Box(
                            Modifier.size(48.dp)
                                .clickable(
                                    enabled = marketplaceAvatarUsername.isNotBlank() &&
                                        !marketplaceAvatarUsername.equals("preview", ignoreCase = true)
                                ) {
                                    marketplaceProfileUsername = marketplaceAvatarUsername
                                    selected = "Marketplace"
                                }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "Open your Marketplace profile"
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val avatarName = myProfile.displayName.ifBlank { marketplaceAvatarUsername }
                            if (!remoteMyPhotoId.isNullOrBlank()) {
                                FynxRemoteProfileAvatar(
                                    mediaId = remoteMyPhotoId,
                                    contentDescription = avatarName,
                                    modifier = Modifier.size(38.dp)
                                        .border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape),
                                    ownerUsername = marketplaceAvatarUsername,
                                    allowImagePreview = false
                                )
                            } else if (!remoteMyProfileLoaded) {
                                FynxProfileImage(
                                    avatarName,
                                    myPhoto,
                                    Modifier.size(38.dp)
                                        .border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape),
                                    ownerUsername = marketplaceAvatarUsername
                                )
                            } else {
                                FynxAvatar(
                                    avatarName,
                                    Modifier.size(38.dp)
                                        .border(1.5.dp, FynxDesign.AzureBlue.copy(alpha = 0.90f), CircleShape)
                                )
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            FynxLargeHeaderTitle("Marketplace")
                        }
                        Spacer(Modifier.size(48.dp))
                    } else {
                        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterStart) {
                            FynxLargeHeaderTitle(
                                when (selected) {
                                    "Chats" -> "Chats"
                                    "Marketplace" -> "Marketplace"
                                    "Features" -> "More"
                                    else -> selected
                                }
                            )
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FynxGlassIconButton(
                        onClick = {
                            backNavigationRequested = true
                            selected = fynxBackDestination(selected, notificationPreferencesOnly, navigationHistory)
                            if (notificationPreferencesOnly) notificationPreferencesOnly = false
                        },
                        contentDescription = "Back to ${fynxBackDestination(selected, notificationPreferencesOnly, navigationHistory)}"
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            when (selected) {
                                "Marketplace" -> "Marketplace"
                                "Contacts" -> "Phone Contacts"
                                "Money Tools" -> "Money Center"
                                "Privacy" -> "Privacy & Safety"
                                "Seller Center" -> "Seller Center"
                                "Business Account" -> "Business Account"
                                "Advertising" -> "Advertising"
                                "Advertising Dashboard" -> "Advertising Dashboard"
                                "Advertising AI" -> "FYNX AI"
                                "AI" -> "FYNX AI"
                                "AI Creation" -> "AI Creation"
                                "AI Photo Editor" -> "AI Photo Editor"
                                "Announcements" -> "Official FYNX Announcements"
                                "Admin" -> "Admin Control Center"
                                else -> selected
                            },
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    Spacer(Modifier.size(48.dp))
                }
            }
        }, bottomBar = {
            // Keep the navigation in its rounded floating surface.
            // Stay above the system navigation area, but do not follow the IME.
            // When the keyboard opens, the whole surface disappears so no Home
            // post/content is covered. It reappears when the keyboard closes.
            if (!isKeyboardVisible && selected in mainNav.map { it.key }) {
                AnimatedVisibility(
                    visible = !statusComposerImmersive && ((selected != "Home" && selected != "Marketplace") || statusCreatorRequested || !homeChromeHidden),
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                    FynxGlassBottomBar(
                        items = mainNav.map { FynxBottomBarItem(it.key, it.label, it.icon) },
                        selectedKey = selected,
                        onSelect = { key -> notificationPreferencesOnly = false; selected = key },
                        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    )
                    }
                }
            }
        }) { padding ->
            // Primary tabs scroll under the floating glass bar and reserve their own content inset.
            val primaryTab = selected in mainNav.map { it.key }
            val bottomBarSpace = if (primaryTab) padding.calculateBottomPadding() else 0.dp
            val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
            val screenContentModifier = Modifier
                .fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(layoutDirection),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(layoutDirection),
                    bottom = if (primaryTab) 0.dp else padding.calculateBottomPadding()
                )
                // Individual screens own their intentional horizontal content spacing.
                // Do not add a second global side gutter here: it was shrinking every
                // screen and making phone controls/composers unnecessarily cramped.
                .padding(
                    top = if (selected == "Home" && statusCreatorRequested) 0.dp else 6.dp,
                    bottom = if (primaryTab || (selected == "Home" && statusCreatorRequested)) 0.dp else 6.dp
                )
                .then(if (primaryTab) Modifier else Modifier.navigationBarsPadding())
            CompositionLocalProvider(LocalFynxBottomBarSpace provides bottomBarSpace) {
            Box(screenContentModifier) {
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        val forward = navigationDirection > 0
                        (slideInHorizontally(initialOffsetX = { width -> if (forward) width else -width }) + fadeIn()) togetherWith
                            (slideOutHorizontally(targetOffsetX = { width -> if (forward) -width else width }) + fadeOut())
                    },
                    label = "FYNX page swipe"
                ) { page ->
                    when (page) {
            "Home" -> FynxHomeSocialHubPanel(currentUsername = authSession.username ?: "preview", networkReady = appConnectionState == FynxAppConnectionManager.State.CONNECTED, initialCaption = aiCaptionDraft, onCaptionConsumed = { aiCaptionDraft = null }, cameraRequest = homeCameraRequest, cameraInitialMode = homeCameraInitialMode, onCameraRequestConsumed = { homeCameraRequest = 0 }, onOpenChats = { selected = "Chats" }, onOpenStories = { statusCreatorRequested = false; statusOpenOwner = null; statusOpenId = null; selected = "Stories" }, onOpenStatusOwner = { statusCreatorRequested = false; statusOpenOwner = it; statusOpenId = null; selected = "Stories" }, onCreateStatus = { statusCreatorRequested = true; statusOpenOwner = null; statusOpenId = null }, onOpenStatusWithMedia = { uri, type -> statusInitialMediaUri = uri; statusInitialMediaType = if (type == "video") FynxStatusType.VIDEO else FynxStatusType.PHOTO; statusOpenOwner = null; statusOpenId = null }, onOpenProfile = { selected = "Profile" }, onOpenMarketplace = { selected = "Marketplace" }, onOpenNotifications = { selected = "Notifications" }, onOpenFindPeople = { selected = "Friends" }, onOpenAi = { selected = "AI" }, onOpenAuthorProfile = { profileUser = it }, onOpenHashtag = { tag -> hashtagSearchQuery = "#$tag"; selected = "Search" }, initialPostId = postOpenId, initialCommentId = postOpenCommentId, onInitialPostConsumed = { postOpenId = null; postOpenCommentId = null })
            "Search" -> FynxUniversalSearchPanel(
                onOpenProfile = { username -> profileUser = username; selected = "Home" },
                onOpenMarketplaceListing = { listingId -> marketplaceListingId = listingId; selected = "Marketplace" },
                initialQuery = hashtagSearchQuery,
                onOpenPost = { id -> postOpenId = id; postOpenCommentId = null; selected = "Home"; hashtagSearchQuery = "" }
            )
            "Chats" -> ChatsPanel(onOpenChat = { openChat = it }, onOpenGroup = { openGroup = it }, onCreateGroup = { selected = "Groups" }, onOpenContacts = { selected = "Contacts" })
            "Friends" -> FriendsPanel(
                onOpenProfile = { profileUser = it },
                currentUsername = authSession.username,
                onOpenChat = { username ->
                    val normalized = username.removePrefix("@").trim()
                    if (normalized.isNotBlank()) {
                        // Render immediately; do not parse persisted chat history on the UI thread.
                        val initialChat = ChatPreview(normalized, "@" + normalized, "Start a conversation", "Now")
                        openChatMarketplaceListingId = null
                        openChat = initialChat
                        scope.launch {
                            val local = withContext(Dispatchers.IO) {
                                FynxChatStore.loadPreviews(context).firstOrNull {
                                    it.username.removePrefix("@").equals(normalized, true)
                                }
                            }
                            val baseChat = local ?: initialChat
                            if (local != null && openChat?.username.equals(initialChat.username, true)) openChat = local
                            withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, baseChat) }
                            if (local == null) {
                                val user = FynxSocialClient.searchUsers(context, normalized).getOrNull()
                                    ?.firstOrNull { it.username.removePrefix("@").equals(normalized, true) }
                                if (user != null) {
                                    val resolvedChat = baseChat.copy(
                                        name = user.displayName.ifBlank { normalized },
                                        username = "@" + user.username.removePrefix("@"),
                                        avatarUri = user.profilePhotoMediaId?.trim()?.takeIf { it.isNotBlank() }?.let { "/api/media/$it" }
                                    )
                                    withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, resolvedChat) }
                                    if (openChat?.username.equals(initialChat.username, true)) openChat = resolvedChat
                                }
                            }
                        }
                    }
                }            )
            "Contacts" -> FynxContactsPanel(onBack = { selected = "Chats" }, onVoiceCall = { callTarget = it; callVideo = false; selected = "Calls" }, onVideoCall = { callTarget = it; callVideo = true; selected = "Calls" }, currentUsername = authSession.username, onOpenMarketplaceListing = { listingId -> marketplaceListingId = listingId; selected = "Marketplace" })
            "Local Businesses" -> FynxLocalBusinessesPanel(
                onBack = { selected = "Marketplace" },
                onOpenListing = { listingId -> marketplaceListingId = listingId; selected = "Marketplace" }
            )
            "Marketplace" -> key(marketplaceAccountKey) { FynxMarketplacePanel(currentUsername = authSession.username ?: "preview", onOpenProfile = { profileUser = it }, onOpenAi = { listingId -> marketplaceAiListingId = listingId; selected = "AI" }, onLiveProof = { username -> callTarget = username; callVideo = true; selected = "Calls" }, onOpenMyShop = { selected = "Seller Center" }, onOpenBusinesses = { selected = "Local Businesses" }, onOpenWallet = { selected = "Wallet" }, onOpenSavedProducts = { selected = "Saved Products" }, initialSellerUsername = marketplaceProfileUsername, onInitialSellerOpened = { marketplaceProfileUsername = null }, onShareListingToStatus = { listingId, title ->
                val draft = FynxDeepLinkParser.marketplaceStatusDraftText(listingId, title)
                if (draft.isNotBlank()) {
                    marketplaceStatusDraft = draft
                    statusOpenOwner = null
                    statusOpenId = null
                    selected = "Stories"
                } else android.widget.Toast.makeText(context, "This product cannot be shared to Status yet.", android.widget.Toast.LENGTH_LONG).show()
            }, initialListingId = marketplaceListingId) }
            "Wallet" -> key(marketplaceAccountKey) { FynxBuyerWalletPanel() }
            "Money Tools" -> MoneyCenterPanel()
            "Business Account" -> FynxBusinessAccountPanel(onBack = { selected = "Features" }, onOpenAdvertising = { selected = "Advertising" }, onOpenDashboard = { selected = "Advertising Dashboard" })
            "Features" -> FynxFeaturesPanel(adminRole = adminRole, onSelect = { if (it != "Admin" || adminRole == "OWNER" || adminRole == "ADMIN") selected = it })
            "Extra Tools" -> FynxExtraToolsPanel()
            "Calendar" -> CalendarPanel()
            "Stories" -> FynxStatusHubPanel(
                initialMediaUri = statusInitialMediaUri,
                initialMediaType = statusInitialMediaType,
                onInitialMediaAccepted = { statusInitialMediaUri = null; statusInitialMediaType = null },
                onOpenUnifiedCamera = { mode -> homeCameraInitialMode = mode; statusCreatorRequested = false; statusComposerImmersive = false; selected = "Home"; homeCameraRequest += 1 },
                initialText = marketplaceStatusDraft,
                onInitialTextAccepted = { marketplaceStatusDraft = null },
                openOwnerUsername = statusOpenOwner,
                openStatusId = statusOpenId,
                onOpenCommandConsumed = { statusOpenOwner = null; statusOpenId = null },
                onOpenMessage = { username ->
                    val normalized = username.removePrefix("@").trim()
                    if (normalized.isNotBlank()) scope.launch {
                        val local = withContext(Dispatchers.IO) {
                            FynxChatStore.loadPreviews(context).firstOrNull {
                                it.username.removePrefix("@").equals(normalized, true)
                            }
                        }
                        val remote = if (local == null) FynxSocialClient.searchUsers(context, normalized).getOrNull()
                            ?.firstOrNull { it.username.removePrefix("@").equals(normalized, true) } else null
                        val chat = local ?: remote?.let { user ->
                            ChatPreview(
                                name = user.displayName.ifBlank { normalized },
                                username = "@${user.username.removePrefix("@")}",
                                lastMessage = "Start a conversation",
                                time = "Now",
                                avatarUri = user.profilePhotoMediaId?.trim()?.takeIf { it.isNotBlank() }?.let { "/api/media/$it" }
                            )
                        }
                        // Do not manufacture a conversation when lookup fails (for example,
                        // while the backend is unavailable). Only navigate to a verified user.
                        if (chat != null) {
                            withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, chat) }
                            openGroup = null
                            profileUser = null
                            openChat = chat
                        }
                    }
                }
            )
            "Gifts" -> GiftsPanel()
            "Groups" -> FynxGroupsPanel(currentUsername = authSession.username?.let { if (it.startsWith("@")) it else "@$it" } ?: "@preview", onOpenGroup = { openGroup = it })
            "Notifications" -> NotificationPanel(
                notifications = notifications,
                preferencesOnly = notificationPreferencesOnly,
                onBack = { selected = if (notificationPreferencesOnly) "Profile" else "Home"; notificationPreferencesOnly = false },
                onNotificationRead = { notifications = FynxNotificationStore.load(context) },
                onMarkAllRead = { notifications = FynxNotificationStore.load(context); remoteUnreadCount = 0 },
                onUnreadCountChanged = { remoteUnreadCount = it },
                onNotificationOpen = { notification ->
                    val route = notification.route?.takeIf { it.isNotBlank() } ?: when (notification.type) {
                        FynxNotificationType.FOLLOW, FynxNotificationType.FRIEND_REQUEST -> notification.sourceUsername?.takeIf { it.isNotBlank() }?.let { "fynx://profile/" + Uri.encode(it) }
                        FynxNotificationType.MESSAGE -> notification.sourceUsername?.takeIf { it.isNotBlank() }?.let { "fynx://chat/" + Uri.encode(it) }
                        FynxNotificationType.GROUP -> notification.targetId?.takeIf { it.isNotBlank() }?.let { "fynx://group/" + Uri.encode(it) }
                        FynxNotificationType.STORY -> notification.route?.takeIf { it.isNotBlank() } ?: notification.targetId?.takeIf { it.isNotBlank() }?.let { "fynx://status/" + Uri.encode(it) }
                        FynxNotificationType.COMMENT, FynxNotificationType.REACTION -> notification.route?.takeIf { it.isNotBlank() } ?: notification.targetId?.takeIf { it.isNotBlank() }?.let { "fynx://post/" + Uri.encode(it) }
                        FynxNotificationType.MARKETPLACE_ORDER, FynxNotificationType.MARKETPLACE_PRICE -> notification.targetId?.takeIf { it.isNotBlank() }?.let { "fynx://marketplace/" + Uri.encode(it) } ?: "fynx://marketplace"
                        FynxNotificationType.WALLET_ACTIVITY -> "fynx://money"
                        else -> "fynx://home"
                    } ?: "fynx://home"
                    when (val destination = FynxDeepLinkParser.parse(Uri.parse(route))) {
                        is FynxDeepLinkDestination.Profile -> { profileUser = destination.username; selected = "Home" }
                        is FynxDeepLinkDestination.Chat -> {
                            val normalized = destination.username.removePrefix("@").trim()
                            if (normalized.isNotBlank()) {
                                scope.launch {
                                    val local = withContext(Dispatchers.IO) {
                                        FynxChatStore.loadPreviews(context).firstOrNull {
                                            it.username.removePrefix("@").equals(normalized, true)
                                        }
                                    }
                                    val remote = if (local == null) FynxSocialClient.searchUsers(context, normalized).getOrNull()?.firstOrNull { it.username.removePrefix("@").equals(normalized, true) } else null
                                    val resolvedChat = local ?: remote?.let { user ->
                                        ChatPreview(name = user.displayName.ifBlank { normalized }, username = "@" + user.username.removePrefix("@"), lastMessage = "Start a conversation", time = "Now", avatarUri = user.profilePhotoMediaId?.let { "/api/media/" + it })
                                    }
                                    openChatMarketplaceListingId = destination.marketplaceListingId
                                    openGroup = null
                                    profileUser = null
                                    openChat = resolvedChat
                                    if (resolvedChat != null) withContext(Dispatchers.IO) { FynxChatStore.savePreview(context, resolvedChat) }
                                }
                            }
                        }
                        is FynxDeepLinkDestination.Call -> { callTarget = destination.username; callVideo = destination.video; selected = "Calls" }
                        is FynxDeepLinkDestination.Group -> openGroup = destination.id
                        is FynxDeepLinkDestination.Post -> { postOpenId = destination.postId; postOpenCommentId = destination.commentId; selected = "Home" }
                        is FynxDeepLinkDestination.Status -> { statusOpenId = destination.statusId; statusOpenOwner = null; selected = "Stories" }
                        is FynxDeepLinkDestination.Marketplace -> { marketplaceListingId = destination.listingId; selected = "Marketplace" }
                        FynxDeepLinkDestination.Stories -> selected = "Stories"
                        FynxDeepLinkDestination.Money -> selected = "Money Tools"
                        FynxDeepLinkDestination.Home, is FynxDeepLinkDestination.Invite, null -> selected = "Home"
                    }
                }
            )
            "Share" -> FynxSharePanel()
            "Invite" -> FynxInvitePanel(code = inviteCode, onShare = { FynxShareActions.share(context, FynxShareActions.defaultPayload()) }, onBack = { selected = "Features" })
            "Calls" -> FynxCallsPanel(initialName = pendingIncomingCall?.fromUsername?.removePrefix("@")?.takeIf { it.isNotBlank() } ?: pendingIncomingCall?.fromUserId ?: callTarget, initialVideo = pendingIncomingCall?.callType?.equals("video", true) ?: callVideo, initialOutgoing = callTarget != null && pendingIncomingCall == null, initialIncomingCallId = pendingIncomingCall?.callId, initialIncomingUserId = pendingIncomingCall?.fromUserId, currentUsername = authSession.username?.removePrefix("@")?.trim()?.takeIf { it.isNotBlank() }, onIncomingCallConsumed = { callId -> if (pendingIncomingCall?.callId == callId) pendingIncomingCall = null }, onOutgoingCallConsumed = { callTarget = null })
            "To-Do" -> TodoPanel()
            "Privacy" -> FynxPrivacySettingsPanel(onBack = { selected = "Profile" })
            "Saved Posts" -> FynxSavedPostsPanel(onOpenAuthorProfile = { profileUser = it })
            "Saved Products" -> key(marketplaceAccountKey) { FynxSavedMarketplaceProductsPanel(onOpenListing = { listingId -> marketplaceListingId = listingId; selected = "Marketplace" }) }
            "Seller Center" -> key(marketplaceAccountKey) { FynxMarketplaceSellerCenterPanel(onViewPublicShop = { marketplaceProfileUsername = authSession.username; selected = "Marketplace" }) }
            "AI" -> key(marketplaceAccountKey) { FynxAiAssistantPanel(
                onOpenDestination = { destination -> selected = destination },
                initialMarketplaceListingId = marketplaceAiListingId,
                currentUserDisplayName = myProfile.displayName.ifBlank {
                    myProfile.username.ifBlank { authSession.username?.removePrefix("@").orEmpty() }
                },
                currentUsername = myProfile.username.ifBlank { authSession.username.orEmpty() },
                currentUserPhotoUri = myPhoto
            ) }
            "AI Creation" -> { selected = "AI" }
            "AI Photo Editor" -> { selected = "AI" }
            "Advertising" -> FynxAdvertisingCampaignPanel(currentUsername = authSession.username ?: "preview")
            "Advertising Dashboard" -> FynxAdvertisingDashboardPanel()
            "Advertising AI" -> { selected = "AI" }
            "Announcements" -> FynxAnnouncementsPanel(ownerAccess = adminRole == "OWNER")
            "Admin" -> if (adminRole != null) FynxAdminControlCenterPanel()
            "Profile" -> ProfilePanel(session = authSession, openSettingsInitially = openProfileSettings, onSettingsClosed = { openProfileSettings = false; profileVersion++ }, onSignOut = {
                FynxAuthStore.clear(context)
                authSession = AuthSession()
                clearSessionScopedState()
            }, onAppearanceChanged = { appearance = it; FynxPreferencesStore.saveAppearance(context, it) }, onAccentChanged = { accent = it }, onOpenPrivacy = { openProfileSettings = false; selected = "Privacy" }, onOpenNotifications = { openProfileSettings = false; notificationPreferencesOnly = true; selected = "Notifications" }, onOpenMarketplaceListing = { listingId -> marketplaceListingId = listingId; selected = "Marketplace" }, onUsernameUpdated = { nextUsername ->
                if (nextUsername.isNotBlank() && !nextUsername.equals(authSession.username, ignoreCase = true)) {
                    FynxAuthStore.save(context, nextUsername)
                    authSession = authSession.copy(username = nextUsername)
                    profileVersion++
                }
            })
            else -> FynxHomeSocialHubPanel(currentUsername = authSession.username ?: "preview", networkReady = appConnectionState == FynxAppConnectionManager.State.CONNECTED)
                    }
                }
            }
            }
                if (selected == "Home" && statusCreatorRequested) {
                    Dialog(
                        onDismissRequest = {
                            statusCreatorRequested = false
                            statusComposerImmersive = false
                        },
                        properties = DialogProperties(
                            usePlatformDefaultWidth = false,
                            decorFitsSystemWindows = false,
                            dismissOnBackPress = true,
                            dismissOnClickOutside = false
                        )
                    ) {
                        FynxStatusHubPanel(
                            startWithCreator = true,
                            initialMediaUri = statusInitialMediaUri,
                            initialMediaType = statusInitialMediaType,
                            onInitialMediaAccepted = { statusInitialMediaUri = null; statusInitialMediaType = null },
                            onOpenUnifiedCamera = { mode ->
                                statusCreatorRequested = false
                                statusComposerImmersive = false
                                pendingStatusCameraMode = mode
                            },
                            onExitCreator = { statusCreatorRequested = false; statusComposerImmersive = false; statusInitialMediaUri = null; statusInitialMediaType = null },
                            onComposerVisibilityChange = { statusComposerImmersive = it }
                        )
                    }
                }
        }
    }
}
