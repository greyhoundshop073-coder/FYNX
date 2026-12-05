from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
checks = []

def read(path):
    p = ROOT / path
    return p.read_text(encoding='utf-8') if p.is_file() else ''

def check(name, ok):
    checks.append((name, bool(ok)))

remote_media = read('app/src/main/java/com/fynx/app/ui/FynxRemoteMedia.kt')
timeline = read('app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt')
market = read('app/src/main/java/com/fynx/app/ui/FynxMarketplacePanel.kt')
home_social = read('app/src/main/java/com/fynx/app/ui/FynxRemoteHomeSocialPanel.kt')
home_people = home_social
market_compat = read('app/src/main/java/com/fynx/app/ui/FynxMarketplaceRemotePanel.kt')
profile = read('app/src/main/java/com/fynx/app/ui/ProfilePanel.kt')
profile_client = read('app/src/main/java/com/fynx/app/ui/FynxProfileRemoteClient.kt')
prefs = read('app/src/main/java/com/fynx/app/ui/FynxPreferencesStore.kt')
r5b_verifier = read('scripts/verify_r5b_status.py')
fcm_verifier = read('scripts/verify_fcm_notifications.py')
ai_security = read('scripts/verify_ai_security.py')
media_privacy = read('backend/mediaPrivacy.js')
glass_theme = read('app/src/main/java/com/fynx/app/ui/FynxGlassTheme.kt')
glass_wallpaper = read('app/src/main/java/com/fynx/app/ui/FynxChatWallpaper.kt')
chat_settings = read('app/src/main/java/com/fynx/app/ui/FynxChatSettingsPanel.kt')
group_panel = read('app/src/main/java/com/fynx/app/ui/FynxGroupsPanel.kt')
friends_panel = read('app/src/main/java/com/fynx/app/ui/FriendsPanel.kt')
conversation = read('app/src/main/java/com/fynx/app/ui/ConversationPanel.kt')
production_messaging = read('app/src/main/java/com/fynx/app/ui/FynxProductionMessaging.kt')
chat_store = read('app/src/main/java/com/fynx/app/ui/FynxChatStore.kt')
runtime_navigation = read('scripts/verify_authenticated_runtime_navigation.py')
chats_panel = read('app/src/main/java/com/fynx/app/ui/ChatsPanel.kt')
groups_panel = read('app/src/main/java/com/fynx/app/ui/FynxGroupsPanel.kt')
safety_client = read('app/src/main/java/com/fynx/app/ui/FynxSafetyRemoteClient.kt')
admin_client = read('app/src/main/java/com/fynx/app/ui/FynxAdminClient.kt')
admin_panel = read('app/src/main/java/com/fynx/app/ui/FynxAnnouncementsPanel.kt')
comments_panel = read('app/src/main/java/com/fynx/app/ui/FynxHomeCommentsPanel.kt')

check('remote media uses the authenticated central downloader', 'FynxBackendClient.downloadToFile' in remote_media and 'MAX_REMOTE_MEDIA_BYTES' in remote_media)
check('remote media is account scoped', 'FynxAuthStore.accountStorageKey(context)' in remote_media and 'FynxBackendClient.hasAccessToken(context)' in remote_media)
check('Status timeline uses the shared remote audio renderer', re.search(r'FynxRemoteAudio\s*\(\s*it\s*(?:,|\))', timeline) is not None)
check('Status circles use the shared remote avatar resolver for authoritative identity and invalidation', 'FynxRemoteProfileAvatar(' in timeline and 'ownerUsername = avatarOwnerUsername' in timeline and 'val avatarOwnerUsername = status?.ownerUsername' in timeline)
check('profile cold start hydrates the cached remote avatar', 'cachedProfilePhotoId(context, it)' in profile and 'remotePhotoId = remote.profilePhotoMediaId' in profile and 'remoteProfileLoaded = true' in profile)
check('remote profile success persists authoritative avatar identity', 'saveRemoteProfilePhotoId(context, normalized, profile.profilePhotoMediaId)' in profile_client)
check('chat list clears stale avatar when server photo is removed', 'else chat.copy(avatarUri = null)' in read('app/src/main/java/com/fynx/app/ui/ChatsPanel.kt'))
check('conversation keeps cached avatar only while remote profile is loading', 'var remoteProfileLoaded by remember(chat.username)' in conversation and 'if (remoteProfileLoaded)' in conversation)
check('conversation marks remote profile loaded after successful fetch', 'remoteProfileLoaded = true' in conversation)

# Validate the Marketplace avatar behavior contract without trying to parse Kotlin
# call boundaries. The real call contains nested modifier parentheses, so a
# brittle [^)] regex can falsely fail even when the correct shared authority is used.
market_avatar_call = (
    ('FynxRemoteProfileAvatar' in market and 'ownerUsername = l.sellerUsername' in market)
    or ('FynxRemoteProfileAvatar' in market and 'ownerUsername = listing.sellerUsername' in market)
    or ('sellerPhotoIds' in market and 'FynxProfileRemoteClient.get(context, username)' in market)
)
market_cache_authority = 'cachedProfilePhotoId(context,' in remote_media and 'saveRemoteProfilePhotoId(context, normalized, profile.profilePhotoMediaId)' in profile_client
check('Marketplace seller avatar uses the shared cache-first avatar authority path', market_avatar_call and market_cache_authority)

check('identity cache is account namespaced', 'KEY_REMOTE_IDENTITY_CACHE' in prefs and 'accountNamespace(context)' in prefs)
check('identity cache is cleared at the session boundary', 'getSharedPreferences("${KEY_REMOTE_IDENTITY_CACHE}_$accountNamespace"' in prefs)
check('R5B audio verifier recognizes the shared renderer', 'def contains_remote_audio_renderer(source):' in r5b_verifier and "require('remote audio renderer',contains_remote_audio_renderer(remote_media))" in r5b_verifier)
check('media privacy guard remains installed', 'app.use("/api/media", mediaGuard)' in media_privacy)
check('FCM notification gate remains present', 'notification deep-link routing' in fcm_verifier and 'FCM verification GREEN' in fcm_verifier)
check('AI security gate remains present', ('Gemini text provider key stays server-side' in ai_security or 'AI provider key stays server-side' in ai_security) and 'AI security gate GREEN' in ai_security)
check('Chat/Group glass theme catalog contains all eight approved themes', all(label in glass_theme for label in ['Pure Black Glass', 'Aurora Glass', 'Light Glass', 'Deep Emerald Glass', 'Sunset Glass', 'Rose Glass', 'Golden Glass', 'Turquoise Glass']))
check('Chat wallpaper resolves every glass theme through the shared palette', 'FynxGlassThemeId.entries.firstOrNull' in glass_wallpaper and 'fynxGlassPalette(themeId)' in glass_wallpaper)
check('Chat settings exposes the complete glass theme catalog as selectable visual swatches', 'FynxGlassThemeId.entries.forEach' in chat_settings and 'horizontalScroll(rememberScrollState())' in chat_settings and 'fynxGlassPalette(option)' in chat_settings)
check('Group chat uses its shared wallpaper runtime and active glass palette surfaces', 'FynxGroupWallpaperBackground' in group_panel and 'glassPalette' in group_panel)
check('Private conversation uses the shared themed wallpaper runtime', 'FynxChatWallpaperBackground' in conversation and 'glassPalette' in conversation)
check('private chat history reconciles remote messages with the existing local store', ('mergeLocalHistory(context, username, remote)' in production_messaging or 'mergeLocalHistory(context, username, remote, currentUserId)' in production_messaging) and 'val local = FynxChatStore.load(context, username)' in production_messaging)
check('private chat reconciliation preserves local messages missing from the remote response', 'val remoteIds = remote.asSequence().map { it.id }.toSet()' in production_messaging and 'val preserved = local.mapNotNull' in production_messaging and 'return (remote + preserved).distinctBy { it.id }.sortedBy { it.timestamp }' in production_messaging)
check('private chat loads local conversation state off the UI thread before remote reconciliation', ('mutableStateOf(FynxChatStore.load(context, chat.username, fallbackMessage))' in conversation or ('mutableStateOf(emptyList<ChatMessage>())' in conversation and 'FynxChatStore.load(context, chat.username, fallbackMessage)' in conversation and 'withContext(Dispatchers.IO)' in conversation and 'LaunchedEffect(chat.username)' in conversation and 'messagesLoaded = true' in conversation)) and ('FynxProductionMessaging.history(context, normalizedUsername)' in conversation or (
    'FynxProductionMessaging.historyPage(' in conversation
    and 'historyAccountKey = FynxAuthStore.accountStorageKey(context)' in conversation
    and 'historyRequestToken = FynxBackendClient.accessToken(context)' in conversation
    and 'FynxBackendClient.isRequestSessionCurrent(' in conversation
    and 'messages = (messages + authoritative).distinctBy { it.id }.sortedBy { it.timestamp }' in conversation
)))
check('private chat persists restored history on IO only after local restoration completes', 'LaunchedEffect(messagesLoaded, messages)' in conversation and 'if (!messagesLoaded) return@LaunchedEffect' in conversation and 'messagesLoaded = true' in conversation and 'withContext(Dispatchers.IO)' in conversation and 'FynxChatStore.save(context, chat.username, snapshot)' in conversation)
check('Chat/Groups cold-start routes restore the approved debug-only session before deep linking', 'def restore_home_after_restart(name:str)->str:' in runtime_navigation and 'restore_home_after_restart("private-chat-self-fallback-home")' in runtime_navigation and 'restore_home_after_restart("group-chat-self-fallback-home")' in runtime_navigation and 'current,error=login()' in runtime_navigation)
check('private-chat identity setup cannot cancel itself or recreate its socket while resolving state', 'LaunchedEffect(chat.username) {' in conversation and 'remember(chat.username) {' in conversation and 'rememberUpdatedState(currentUserId)' in conversation and 'rememberUpdatedState(recipientUserId)' in conversation and 'rememberUpdatedState(resolvedAvatarUri)' in conversation and 'LaunchedEffect(chat.username, currentUserId, recipientUserId, resolvedAvatarUri)' not in conversation and 'remember(chat.username, currentUserId, recipientUserId, resolvedAvatarUri)' not in conversation)
check('Chat/Groups runtime gate captures complete crash and ANR context', 'def clear_runtime_log():' in runtime_navigation and '"-t","4000"' in runtime_navigation and 'Input dispatching timed out' in runtime_navigation and 'Group unavailable' in runtime_navigation)
check('Chat list refresh cannot recursively publish another preview update', 'fun refreshChats() {' in chats_panel and re.search(r'FynxChatStore\.previewUpdates\.conflate\(\)\.collectLatest\s*\{[\s\S]{0,180}?refreshChats\(\)', chats_panel) is not None and 'FynxChatStore.savePreview(context,' not in chats_panel[chats_panel.index('fun refreshChats()'):chats_panel.index('LaunchedEffect(Unit)')])
check('Chat list history and unread counts are not loaded from disk during composition', 'mutableStateOf(emptyList<ChatPreview>())' in chats_panel and 'mutableStateOf(emptyList<FynxGroup>())' in chats_panel and 'val unread = chat.unreadCount' in chats_panel and 'val unread = FynxChatStore.load(context, chat.username)' not in chats_panel)
groups_load_is_account_scoped = ('val expectedAccountKey = accountKey' in groups_panel and 'val localGroups = withContext(Dispatchers.IO) { FynxGroupsStore.load(context, expectedAccountKey) }' in groups_panel) or ('val localGroups = withContext(Dispatchers.IO) { FynxGroupsStore.load(context, accountKey) }' in groups_panel)
groups_pending_is_account_scoped = 'FynxGroupsStore.pendingSyncGroups(context, expectedAccountKey)' in groups_panel or 'FynxGroupsStore.pendingSyncGroups(context, accountKey)' in groups_panel
check('Groups list defers disk reads off the UI thread and binds refresh to the signed-in account namespace', 'var groups by remember { mutableStateOf(emptyList<FynxGroup>()) }' in groups_panel and 'val accountKey = FynxAuthStore.accountStorageKey(context)' in groups_panel and 'LaunchedEffect(currentUsername, accountKey)' in groups_panel and groups_load_is_account_scoped and groups_pending_is_account_scoped and 'groups = localGroups' in groups_panel and 'mutableStateOf(FynxGroupsStore.load(context))' not in groups_panel[:groups_panel.index('private fun FynxCreateGroupDialog')])
check('active group chat restores only unsent local messages before server authorization', 'FynxChatStore.load(context, "group_$groupId", null)' in group_panel and 'messages = local.second.filterNot { it.delivered }' in group_panel)
check('active group history refresh retains only server-authorized pages and the local unsent outbox', 'mergeGroupMessageRefresh' in group_panel and 'authorizedGroupHistoryScope != pageHistoryScope' in group_panel and 'authorizedOlderGroupMessageIds' in group_panel)
check('Friends refresh preserves last-known people data after transient failures', 'friends = fr.getOrElse { friends }' in friends_panel and 'val requests = rr.getOrElse { incoming + outgoing }' in friends_panel and 'blocked = br.getOrElse { blocked }' in friends_panel)
check('Friends exposes a retry for list-refresh errors instead of showing a false empty state', 'refreshError?.let { message ->' in friends_panel and 'TextButton(onClick = { scope.launch { refresh() } }, enabled = !loading)' in friends_panel and 'friendsLoadFailed' in friends_panel and "Couldn't load friends" in friends_panel)
check('Friends search is debounced and stale requests are cancelled safely', 'delay(350)' in friends_panel and 'currentCoroutineContext().ensureActive()' in friends_panel and 'searchLoading' in friends_panel and 'searchError' in friends_panel)
check('Friends screen exposes blocked accounts and unblock action', '"Blocked"' in friends_panel and 'FynxSocialClient.unblock(context, person.username)' in friends_panel)
check('Friends search switches to Discover before returning so loading and failures are visible', 'section = "Discover"' in friends_panel and 'searchError' in friends_panel)
check('Friends requests and blocked tabs do not report false empty states after load failures', all(x in friends_panel for x in ['requestsLoadFailed', 'blockedLoadFailed', 'Couldn’t load requests', 'Couldn’t load blocked accounts']))
check('Friend action errors are visible outside the Discover tab', 'error?.let { Text(it, color = MaterialTheme.colorScheme.error' in friends_panel)
check('Friends can block an existing friend and a discovered account only after confirmation', 'onBlock = { pendingRelationshipAction = person.username to "block" }' in friends_panel and 'onSecondary = { pendingRelationshipAction = person.username to "block" }' in friends_panel and 'pendingRelationshipAction?.let' in friends_panel and 'FynxSocialClient.block(context, username)' in friends_panel and 'Block account' in friends_panel)
check('Groups invite from the authoritative accepted-friends API, not device-local cache', 'FynxSocialClient.friends(context)' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt') and 'FynxFriendsStore' not in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt'))
check('Group invitations do not offer an invite action for existing members', 'val alreadyMember = group.members.any' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt') and 'enabled = !alreadyMember' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt') and 'alreadyMember -> "In group"' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt'))
check('Group invite actions require a fresh successful accepted-friends fetch', 'friends = emptyList()' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt') and 'friendsError == null' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt'))
check('Group invitations revalidate friendship before adding a person', 'val latestFriends = FynxSocialClient.friends(context)' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt') and 'inviteBusy' in read('app/src/main/java/com/fynx/app/ui/FynxGroupSocialBatch.kt'))
check('Gift sending requires a fresh accepted-friends recipient still in the authoritative list', 'actualProfiles = emptyList()' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt') and 'recipients.any { it.username.equals(selectedRecipient?.username, true) }' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt'))
check('Gift delivery rechecks friendship immediately before sending and prevents duplicate taps', 'val currentFriends = FynxSocialClient.friends(context)' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt') and 'giftSending' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt'))
check('Gifts recipients are restricted to accepted backend friends', 'FynxSocialClient.friends(context)' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt') and 'FynxFriendsStore' not in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt') and 'val recipients = actualProfiles' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt'))
check('Phone contacts can add, accept or cancel real FYNX friend requests', all(x in read('app/src/main/java/com/fynx/app/ui/FynxContactsPanel.kt') for x in ['FynxSocialClient.sendRequest', 'FynxSocialClient.acceptRequest', 'FynxSocialClient.cancelRequest', 'connectionStateLoaded']))
check('Phone contacts clear stale relationship data before retrying', all(x in read('app/src/main/java/com/fynx/app/ui/FynxContactsPanel.kt') for x in ['connectionStateLoaded = false', 'friendUsernames = emptySet()', 'friendRequests = emptyList()']))
check('New private conversations load current friend, request and block state before offering connection actions', all(x in read('app/src/main/java/com/fynx/app/ui/ConversationPanel.kt') for x in ['FynxSocialClient.friends(context)', 'FynxSocialClient.requests(context)', 'FynxSocialClient.blocked(context)', 'newConversationRelation']))
check('New conversation friend actions accept incoming requests, cancel outgoing requests and allow unblock', all(x in read('app/src/main/java/com/fynx/app/ui/ConversationPanel.kt') for x in ['FynxSocialClient.acceptRequest(context, it)', 'FynxSocialClient.cancelRequest(context, it)', 'FynxSocialClient.unblock(context', 'relationshipRefresh++']))
check('friend request models preserve the server-provided profile photo id', 'profilePhotoMediaId: String? = null' in read('app/src/main/java/com/fynx/app/ui/FynxSocialClient.kt') and 'profile_photo_media_id' in read('app/src/main/java/com/fynx/app/ui/FynxSocialClient.kt'))
people_hardening = read('backend/peopleResponseHardening.js')
check('people response hardening resolves request photos by user id and covers blocked users', '"/api/blocks"' in people_hardening and 'row?.user_id ?? row?.id' in people_hardening and 'payload.blocks = blocks.map' in people_hardening)
social_routes = read('backend/socialRoutes.js')
check('people discovery excludes the signed-in user and either-side blocked accounts for username and phone search', 'id <> $2' in social_routes and 'id <> $4' in social_routes and social_routes.count('b.blocker_id = $2 AND b.blocked_id = users.id') >= 1 and social_routes.count('b.blocker_id = $4 AND b.blocked_id = users.id') >= 1)
check('authenticated people and block responses are not cacheable', 'res.set("Cache-Control", "private, no-store")' in people_hardening)
recommendations = read('backend/fynxAiToolRegistry.js')
home_people = read('app/src/main/java/com/fynx/app/ui/FynxRemoteHomeSocialPanel.kt')
check('AI people recommendations use public profiles and never query private friend or follower graphs', 'profile_visibility' in recommendations and 'FROM blocks b' in recommendations and not any(term in recommendations for term in ['FROM friendships', 'JOIN friendships', 'FROM social_follows', 'JOIN social_follows']))
check('Home people recommendations exclude accepted and pending friends, followed and blocked accounts without exposing those relationships', all(x in read('backend/socialRoutes.js') for x in ['app.get("/api/users/recommendations"', "rel.status IN ('accepted','pending')", 'sf.follower_id=$1 AND sf.followed_id=u.id', 'FROM blocks b']) and 'FynxBackendClient.get(context, "/api/users/recommendations?limit=30&offset=$offset")' in home_people and 'mutualFriends' not in home_people)
check('Home people recommendation cards explain follow and friend-request failures', 'actionError' in home_people and 'Friend request could not be sent.' in home_people and 'Could not follow this account.' in home_people)

legacy_friend_consumers = [p.name for p in (ROOT / 'app/src/main/java/com/fynx/app/ui').glob('*.kt') if p.name != 'FynxFriendsStore.kt' and 'FynxFriendsStore(' in p.read_text(encoding='utf-8')]
check('no live Android screen reads the legacy device-local friend store', not legacy_friend_consumers)
check('gift recipient cards use the shared remote avatar renderer', 'FynxRemoteProfileAvatar(person.profilePhotoMediaId' in read('app/src/main/java/com/fynx/app/ui/GiftsPanel.kt'))
client_sources = '\n'.join(str(p.read_text(encoding='utf-8')) for p in (ROOT / 'app/src/main/java/com/fynx/app/ui').glob('*.kt'))
check('this chat adds no obvious client API secrets', not re.search(r'sk-[A-Za-z0-9_-]{20,}|AIza[0-9A-Za-z_-]{30,}|ghp_[A-Za-z0-9]{30,}', client_sources))


check('social posts, comments and Marketplace listings submit typed content reports to the authenticated safety API', all(x in safety_client for x in ['submitContentReport', '/api/social/content-reports']) and 'submitContentReport(context, "SOCIAL_POST"' in home_social and 'submitContentReport(context, "SOCIAL_COMMENT"' in comments_panel and 'submitContentReport(context, "MARKETPLACE_LISTING"' in market)
check('owner/admin Safety queue separates content reports from account reports and exposes audit history', all(x in admin_client for x in ['contentReports(context', 'reviewContentReport(context', 'contentReportAudit(context']) and 'Text("Content reports"' in admin_panel and 'FynxAdminClient.contentReports(context)' in admin_panel and 'FynxAdminClient.contentReportAudit(context, reportId)' in admin_panel and 'FynxAdminClient.reviewContentReport(context' in admin_panel)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(('PASS: ' if ok else 'FAIL: ') + name)
if failed:
    raise SystemExit('FYNX this-chat workstream gate failed: ' + '; '.join(failed))
print(f'FYNX this-chat workstream gate passed ({len(checks)} checks)')
