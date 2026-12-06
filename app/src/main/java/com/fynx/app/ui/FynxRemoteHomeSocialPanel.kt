package com.fynx.app.ui

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.Locale
import org.json.JSONObject

private const val MARKETPLACE_AD_MARKER = "[FYNX_MARKETPLACE_AD]"
private const val FEED_REFRESH_DEBOUNCE_MS = 1000L
private data class HomePeopleRecommendation(val username: String, val displayName: String, val verified: Boolean, val reason: String, val photoId: String?)

@Composable
fun FynxRemoteHomeSocialPanel(modifier: Modifier = Modifier, currentUsername: String, initialPostId: String? = null, initialCommentId: String? = null, onInitialPostConsumed: () -> Unit = {}, onOpenFindPeople: () -> Unit, onOpenMarketplace: () -> Unit = {}, onOpenMarketplaceListing: (String) -> Unit = {}, onCreatePost: () -> Unit = {}, onOpenAuthorProfile: (String) -> Unit = {}, onOpenHashtag: (String) -> Unit = {}, onOpenStatusOwner: (String) -> Unit = { onOpenAuthorProfile(it) }, header: (@Composable () -> Unit)? = null, networkReady: Boolean? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val publishRefreshKey = FynxHomeLifecycleRefreshBus.currentVersion()
    var feedMode by remember { mutableStateOf(context.getSharedPreferences("fynx_home_feed_view", Context.MODE_PRIVATE).getString("mode", "FOR_YOU")?.takeIf { it == "FOLLOWING" } ?: "FOR_YOU") }
    var posts by remember { mutableStateOf<List<FynxRemoteSocialClient.RemotePost>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(false) }
    var feedNextCursor by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var feedRequestInFlight by remember { mutableStateOf(false) }
    var lastFeedRequestAt by remember { mutableLongStateOf(0L) }
    var commentsPost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var authorPhotos by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var authorPhotoLookupsInFlight by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeStatusOwners by remember { mutableStateOf<Set<String>>(emptySet()) }
    var peopleRecommendations by remember { mutableStateOf<List<HomePeopleRecommendation>>(emptyList()) }
    var dismissedPeople by remember { mutableStateOf<Set<String>>(emptySet()) }
    var peopleRecommendationsLoading by remember { mutableStateOf(false) }
    var peoplePhotoLookupsInFlight by remember { mutableStateOf<Set<String>>(emptySet()) }
    var peoplePhotoLookupsChecked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var peopleRecommendationsOffset by remember { mutableIntStateOf(0) }
    var peopleRecommendationsHasMore by remember { mutableStateOf(true) }
    var authorStatusViewer by remember { mutableStateOf<List<FynxStatus>?>(null) }
    var interactionStates by remember { mutableStateOf<Map<String, FynxRemoteSocialClient.SocialInteractionState>>(emptyMap()) }
    var reactionStates by remember { mutableStateOf<Map<String, FynxHomePostReactionsClient.ReactionState>>(emptyMap()) }
    var reactionPickerPostId by remember { mutableStateOf<String?>(null) }
    var reactionUsersPostId by remember { mutableStateOf<String?>(null) }
    var interactionBusy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deletePost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var audiencePost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var reportPost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var quotePost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var quoteText by remember { mutableStateOf("") }
    var quoteBusy by remember { mutableStateOf(false) }
    var reportBusy by remember { mutableStateOf(false) }
    var reportNotice by remember { mutableStateOf<String?>(null) }
    var reportReason by remember { mutableStateOf("Harassment or bullying") }
    var discoveryLoadingMore by remember { mutableStateOf(false) }
    var discoveryHasMore by remember { mutableStateOf(false) }
    var discoveryOffset by remember { mutableIntStateOf(0) }
    var videoDiscoveryOpen by remember { mutableStateOf(false) }
    var videoDiscoverySourcePostId by remember { mutableStateOf<String?>(null) }
    var postMedia by remember { mutableStateOf<Map<String, List<FynxHomePostMediaClient.PostMediaItem>>>(emptyMap()) }
    var discoveryVideos by remember { mutableStateOf<List<FynxDiscoveryClient.TrendingPost>>(emptyList()) }
    var discoveryVideosLoading by remember { mutableStateOf(false) }
    var discoveryVideosHasMore by remember { mutableStateOf(true) }
    var discoveryVideosOffset by remember { mutableIntStateOf(0) }
    var homeDiscoveryViewerOpen by remember { mutableStateOf(false) }
    var homeDiscoveryViewerIndex by remember { mutableIntStateOf(0) }
    var marketplaceListings by remember { mutableStateOf<List<FynxMarketplaceClient.Listing>>(emptyList()) }
    var marketplaceLoadingMore by remember { mutableStateOf(false) }
    var marketplaceHasMore by remember { mutableStateOf(true) }
    var marketplaceOffset by remember { mutableIntStateOf(0) }
    var mediaViewerPost by remember { mutableStateOf<FynxRemoteSocialClient.RemotePost?>(null) }
    var mediaViewerItems by remember { mutableStateOf<List<FynxHomePostMediaClient.PostMediaItem>>(emptyList()) }
    var mediaViewerIndex by remember { mutableIntStateOf(0) }
    val feedListState = rememberLazyListState()
    val focusedVideoPostId by remember(posts) {
        derivedStateOf {
            val layout = feedListState.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            val postIds = posts.map { it.id }.toSet()
            layout.visibleItemsInfo.filter { info ->
                val key = info.key?.toString() ?: return@filter false
                if (key !in postIds) return@filter false
                val visibleStart = maxOf(info.offset, layout.viewportStartOffset)
                val visibleEnd = minOf(info.offset + info.size, layout.viewportEndOffset)
                val fraction = (visibleEnd - visibleStart).coerceAtLeast(0).toFloat() / info.size.coerceAtLeast(1).toFloat()
                fraction >= 0.60f
            }.minByOrNull { info -> kotlin.math.abs((info.offset + info.size / 2) - center) }?.key?.toString()
        }
    }

    fun resolveAuthorPhotos(items: List<FynxRemoteSocialClient.RemotePost>) {
        val names = items.map { it.authorUsername.removePrefix("@").trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        val cached = names.mapNotNull { username ->
            FynxProfileRemoteClient.cachedProfilePhotoId(context, username)
                ?.let { username.lowercase() to it }
        }.toMap()
        if (cached.isNotEmpty()) authorPhotos = authorPhotos + cached

        // A null in this screen's map means the profile was checked and has no photo.
        // Failed requests are never inserted, so a later page/refresh can retry them.
        val missing = names.filter { username ->
            val key = username.lowercase()
            key !in authorPhotos && key !in authorPhotoLookupsInFlight
        }
        if (missing.isEmpty()) return
        val requestedKeys = missing.map { it.lowercase() }.toSet()
        authorPhotoLookupsInFlight = authorPhotoLookupsInFlight + requestedKeys
        scope.launch {
            try {
                val resolved = missing.map { username ->
                    async(Dispatchers.IO) {
                        val key = username.lowercase()
                        FynxHomeProfilePhotoLimiter.withPermit {
                            val searchPhotoId = FynxSocialClient.searchUsers(context, username)
                                .getOrNull()
                                ?.firstOrNull { it.username.removePrefix("@").equals(username, true) }
                                ?.profilePhotoMediaId
                            if (!searchPhotoId.isNullOrBlank()) {
                                FynxPreferencesStore.saveRemoteProfilePhotoId(context, username, searchPhotoId)
                                FynxAvatarIdentityStore.publish(username, searchPhotoId)
                                Result.success(key to searchPhotoId)
                            } else {
                                // Preserve the original full-profile fallback when search results
                                // omit a photo ID, including for accounts with a photo.
                                FynxProfileRemoteClient.get(context, username).map { key to it.profilePhotoMediaId }
                            }
                        }
                    }
                }.awaitAll().mapNotNull { it.getOrNull() }.toMap()
                if (resolved.isNotEmpty()) authorPhotos = authorPhotos + resolved
            } finally {
                authorPhotoLookupsInFlight = authorPhotoLookupsInFlight - requestedKeys
            }
        }
    }
    fun loadHomeMarketplace(reset: Boolean = false) {
        if (marketplaceLoadingMore || (!marketplaceHasMore && !reset)) return
        val offset = if (reset) 0 else marketplaceOffset
        marketplaceLoadingMore = true
        scope.launch {
            FynxMarketplaceClient.discoveryPage(context, limit = 12, offset = offset)
                .onSuccess { page ->
                    marketplaceListings = if (reset) page.items else (marketplaceListings + page.items).distinctBy { it.id }
                    marketplaceOffset = offset + page.items.size
                    marketplaceHasMore = page.hasMore
                }
                .onFailure { if (reset) marketplaceListings = emptyList() }
            marketplaceLoadingMore = false
        }
    }

    fun hydratePeopleRecommendations(offset: Int = 0, replace: Boolean = false) {
        if (peopleRecommendationsLoading || (!peopleRecommendationsHasMore && !replace)) return
        peopleRecommendationsLoading = true
        scope.launch {
            FynxBackendClient.get(context, "/api/users/recommendations?limit=30&offset=$offset").onSuccess { raw ->
                val people = JSONObject(raw).optJSONArray("people")
                if (people != null) {
                    val parsed = buildList {
                        for (i in 0 until people.length()) {
                            val p = people.optJSONObject(i) ?: continue
                            val username = p.optString("username").trim()
                            if (username.isBlank()) continue
                            val photo = FynxProfileRemoteClient.cachedProfilePhotoId(context, username)
                            add(HomePeopleRecommendation(username, p.optString("displayName").ifBlank { username }, p.optBoolean("verified"), p.optString("reason"), photo))
                        }
                    }
                    val clean = parsed.filterNot { dismissedPeople.contains(it.username.lowercase()) }
                    val existing = if (replace) emptyList() else peopleRecommendations
                    peopleRecommendations = (existing + clean).distinctBy { it.username.lowercase() }
                    peopleRecommendationsOffset = offset + parsed.size
                    peopleRecommendationsHasMore = parsed.size >= 30
                    // Recommendation rows share the same bounded request budget as
                    // Home post authors and commenters. Successful no-photo profiles are
                    // remembered for this Home session; failures remain retryable.
                    val photoLookups = parsed.filter { person ->
                        val key = person.username.removePrefix("@").trim().lowercase()
                        person.photoId.isNullOrBlank() &&
                            key !in peoplePhotoLookupsChecked &&
                            key !in peoplePhotoLookupsInFlight
                    }.distinctBy { it.username.removePrefix("@").trim().lowercase() }
                    val requestedPhotoKeys = photoLookups.map {
                        it.username.removePrefix("@").trim().lowercase()
                    }.toSet()
                    peoplePhotoLookupsInFlight = peoplePhotoLookupsInFlight + requestedPhotoKeys
                    photoLookups.forEach { person ->
                        val key = person.username.removePrefix("@").trim().lowercase()
                        scope.launch {
                            try {
                                FynxHomeProfilePhotoLimiter.withPermit {
                                    FynxProfileRemoteClient.get(context, person.username)
                                }.onSuccess { profile ->
                                    peoplePhotoLookupsChecked = peoplePhotoLookupsChecked + key
                                    if (!profile.profilePhotoMediaId.isNullOrBlank()) {
                                        peopleRecommendations = peopleRecommendations.map {
                                            if (it.username.equals(person.username, true)) it.copy(photoId = profile.profilePhotoMediaId) else it
                                        }
                                    }
                                }
                            } finally {
                                peoplePhotoLookupsInFlight = peoplePhotoLookupsInFlight - key
                            }
                        }
                    }
                } else if (replace) {
                    peopleRecommendations = emptyList()
                    peopleRecommendationsHasMore = false
                }
            }
            peopleRecommendationsLoading = false
        }
    }
    fun hydrateActiveStatuses() {
        scope.launch {
            FynxStatusClient.list(context).onSuccess { statuses ->
                activeStatusOwners = statuses.filterNot(FynxStatus::isExpired).map { it.ownerUsername.removePrefix("@").trim().lowercase() }.toSet()
            }
        }
    }
    fun openAuthorStatus(username: String) {
        val owner = username.removePrefix("@").trim()
        if (owner.isNotBlank()) onOpenStatusOwner(owner)
    }
    fun hydrateInteractionStates(items: List<FynxRemoteSocialClient.RemotePost>) {
        val ids = items.map { it.id }.filter { it.isNotBlank() && !interactionStates.containsKey(it) }.distinct(); if (ids.isEmpty()) return
        scope.launch { val resolved = ids.map { id -> async(Dispatchers.IO) { id to FynxRemoteSocialClient.interactionState(context, id).getOrNull() } }.awaitAll().mapNotNull { (id, state) -> state?.let { id to it } }.toMap(); if (resolved.isNotEmpty()) interactionStates = interactionStates + resolved }
    }
    fun hydrateReactionStates(items: List<FynxRemoteSocialClient.RemotePost>) {
        val ids = items.map { it.id }.filter { it.isNotBlank() && !reactionStates.containsKey(it) }.distinct(); if (ids.isEmpty()) return
        scope.launch { val resolved = ids.map { id -> async(Dispatchers.IO) { id to FynxHomePostReactionsClient.state(context, id).getOrNull() } }.awaitAll().mapNotNull { (id, state) -> state?.let { id to it } }.toMap(); if (resolved.isNotEmpty()) reactionStates = reactionStates + resolved }
    }
    fun hydratePostMedia(items: List<FynxRemoteSocialClient.RemotePost>) {
        val targets = items.filter { it.id.isNotBlank() && !postMedia.containsKey(it.id) && !it.mediaUrl.isNullOrBlank() }
        if (targets.isEmpty()) return
        scope.launch {
            val resolved = targets.map { post -> async(Dispatchers.IO) { post.id to FynxHomePostMediaClient.list(context, post.id).getOrNull().orEmpty() } }.awaitAll().toMap()
            if (resolved.isNotEmpty()) postMedia = postMedia + resolved
        }
    }
    fun loadDiscoveryVideos(reset: Boolean = false) {
        if (discoveryVideosLoading || (!discoveryVideosHasMore && !reset)) return
        discoveryVideosLoading = true
        val offset = if (reset) 0 else discoveryVideosOffset
        scope.launch {
            val localFixtures = FynxDiscoveryClient.localVisualFixtureVideos(context)
            if (localFixtures != null) {
                val existing = if (reset) emptyList() else discoveryVideos
                discoveryVideos = (existing + localFixtures).distinctBy { it.id }
                discoveryVideosOffset = localFixtures.size
                discoveryVideosHasMore = false
                discoveryVideosLoading = false
                return@launch
            }
            FynxDiscoveryClient.trending(context, 12, offset).onSuccess { page ->
                val videoPosts = page.filter { it.mediaId != null && it.mediaType.equals("video", true) }
                val existing = if (reset) emptyList() else discoveryVideos
                discoveryVideos = (existing + videoPosts).distinctBy { it.id }
                discoveryVideosOffset = offset + page.size
                discoveryVideosHasMore = page.size >= 12
            }
            discoveryVideosLoading = false
        }
    }
    fun openHomeDiscoveryViewer(index: Int) {
        if (discoveryVideos.isEmpty()) return
        homeDiscoveryViewerIndex = index.coerceIn(0, discoveryVideos.lastIndex)
        homeDiscoveryViewerOpen = true
        // The viewer's pager records the initial page and each subsequent page exactly once.
    }
    fun mergeDiscoveryPosts(base: List<FynxRemoteSocialClient.RemotePost>, suggested: List<FynxRemoteSocialClient.RemotePost>): List<FynxRemoteSocialClient.RemotePost> {
        val existing = base.map { it.id }.toSet()
        val clean = suggested.filter { it.id !in existing }.distinctBy { it.id }
        if (clean.isEmpty()) return base
        val result = mutableListOf<FynxRemoteSocialClient.RemotePost>()
        var next = 0
        base.forEachIndexed { index, post ->
            result += post
            if ((index + 1) % 5 == 0 && next < clean.size) result += clean[next++]
        }
        while (next < clean.size && result.size < base.size + 3) result += clean[next++]
        return result
    }
    fun hydrateDiscovery(offset: Int = 0, replace: Boolean = false) {
        if (discoveryLoadingMore) return
        discoveryLoadingMore = true
        scope.launch {
            FynxRemoteSocialClient.discoveryFeed(context, 3, offset).onSuccess { suggested ->
                val base = posts.filterNot { it.isDiscovery }
                val previousDiscovery = if (replace) emptyList() else posts.filter { it.isDiscovery }
                val existing = (base + previousDiscovery).map { it.id }.toSet()
                val additions = suggested.posts.filterNot { it.id in existing }.distinctBy { it.id }
                val mergedDiscovery = previousDiscovery + additions
                posts = mergeDiscoveryPosts(base, mergedDiscovery)
                discoveryOffset = offset + suggested.posts.size
                discoveryHasMore = suggested.hasMore && suggested.posts.isNotEmpty()
                resolveAuthorPhotos(additions)
                hydrateInteractionStates(additions)
                hydrateReactionStates(additions)
                hydratePostMedia(additions)
            }
            discoveryLoadingMore = false
        }
    }

    fun reload(forceRefresh: Boolean = false) {
        val now = System.currentTimeMillis(); if (feedRequestInFlight) return; if (forceRefresh && now - lastFeedRequestAt < FEED_REFRESH_DEBOUNCE_MS) return
        feedRequestInFlight = true; lastFeedRequestAt = now
        scope.launch {
            loading = true
            // Backend health is not the same as device connectivity. Keep attempting the
            // real feed request when the backend probe is down, and use cached posts only
            // when the phone itself is offline.
            val activeNetworkReady = FynxNetworkQuality.current(context) != FynxNetworkQuality.Level.OFFLINE
            if (!activeNetworkReady) {
                val cachedPage = FynxRemoteSocialClient.cachedFeedPage(context, mode = feedMode)
                if (posts.isEmpty() && cachedPage != null) {
                    posts = cachedPage.posts
                    hasMore = cachedPage.hasMore
                    feedNextCursor = cachedPage.nextCursor
                    interactionStates = emptyMap()
                    reactionStates = emptyMap()
                    postMedia = emptyMap()
                }
                error = if (posts.isEmpty()) "You're offline. Connect to a network to load your feed." else null
                loading = false
                feedRequestInFlight = false
                return@launch
            }
            val hadFreshCache = !forceRefresh && FynxRemoteSocialClient.hasCachedFeed(context, mode = feedMode)
            var cachedRevalidationStarted = false
            FynxRemoteSocialClient.feedPage(context, limit = 20, offset = 0, useCache = !forceRefresh, mode = feedMode)
                .onSuccess { page ->
                    posts = page.posts; hasMore = page.hasMore; feedNextCursor = page.nextCursor; error = null
                    interactionStates = emptyMap(); reactionStates = emptyMap(); reactionPickerPostId = null; reactionUsersPostId = null
                    resolveAuthorPhotos(page.posts); hydrateInteractionStates(page.posts); hydrateReactionStates(page.posts); postMedia = emptyMap(); hydratePostMedia(page.posts)
                    discoveryOffset = 0; discoveryHasMore = false
                    if (hadFreshCache) {
                        // Keep pagination locked until cache revalidation settles. Otherwise a
                        // next-page request can race this response and use a stale cursor.
                        cachedRevalidationStarted = true
                        loading = false
                        scope.launch {
                            try {
                                FynxRemoteSocialClient.feedPage(context, limit = 20, offset = 0, useCache = false, mode = feedMode)
                                    .onSuccess { fresh -> posts = fresh.posts; hasMore = fresh.hasMore; feedNextCursor = fresh.nextCursor; error = null; resolveAuthorPhotos(fresh.posts); hydrateInteractionStates(fresh.posts); hydrateReactionStates(fresh.posts); hydratePostMedia(fresh.posts) }
                                    .onFailure { /* Keep the valid cached snapshot visible. */ }
                            } finally {
                                feedRequestInFlight = false
                            }
                        }
                    }
                }
                .onFailure { error = if (it.message?.contains("HTTP 404", true) == true) "Your FYNX feed service is temporarily unavailable." else it.message ?: "Unable to load your feed." }
            loading = false
            if (!cachedRevalidationStarted) feedRequestInFlight = false
        }
    }

    fun changeFeedMode(nextMode: String) {
        val normalized = if (nextMode == "FOLLOWING") "FOLLOWING" else "FOR_YOU"
        if (feedMode == normalized || feedRequestInFlight) return
        feedMode = normalized
        context.getSharedPreferences("fynx_home_feed_view", Context.MODE_PRIVATE).edit().putString("mode", normalized).apply()
        posts = emptyList()
        hasMore = false
        feedNextCursor = null
        error = null
        interactionStates = emptyMap()
        reactionStates = emptyMap()
        postMedia = emptyMap()
        discoveryOffset = 0
        discoveryHasMore = false
        scope.launch { feedListState.scrollToItem(0) }
        reload()
    }

    LaunchedEffect(publishRefreshKey) {
        reload(forceRefresh = publishRefreshKey > 0)
    }
    LaunchedEffect(networkReady) {
        if (networkReady == true) reload()
    }
    LaunchedEffect(posts, initialPostId, initialCommentId) {
        val target = initialPostId?.trim()?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val post = posts.firstOrNull { it.id == target } ?: return@LaunchedEffect
        commentsPost = post
        onInitialPostConsumed()
    }

    fun loadMore() {
        if (loading || loadingMore || (!hasMore && !discoveryHasMore) || feedRequestInFlight) return
        feedRequestInFlight = true
        scope.launch { loadingMore = true; FynxRemoteSocialClient.feedPage(context, limit = 20, offset = 0, useCache = false, beforeCursor = feedNextCursor, mode = feedMode).onSuccess { page -> val existing = posts.map { it.id }.toSet(); val additions = page.posts.filterNot { it.id in existing }; posts = posts + additions; hasMore = page.hasMore; feedNextCursor = page.nextCursor; error = null; resolveAuthorPhotos(additions); hydrateInteractionStates(additions); hydrateReactionStates(additions); hydratePostMedia(additions); if (!page.hasMore && discoveryHasMore && feedMode == "FOR_YOU") hydrateDiscovery(discoveryOffset) }.onFailure { error = it.message ?: "Unable to load more posts." }; loadingMore = false; feedRequestInFlight = false }
    }
    fun runInteraction(id: String, desired: Boolean, isActive: (FynxRemoteSocialClient.SocialInteractionState) -> Boolean, count: (FynxRemoteSocialClient.SocialInteractionState) -> Int, action: suspend () -> Result<Pair<Boolean, Int>>, update: (FynxRemoteSocialClient.SocialInteractionState, Boolean, Int) -> FynxRemoteSocialClient.SocialInteractionState) {
        if (id in interactionBusy) return
        val previous = interactionStates[id] ?: FynxRemoteSocialClient.SocialInteractionState(false, false, 0, 0); val currentCount = count(previous)
        val optimisticCount = when { desired && !isActive(previous) -> currentCount + 1; !desired && isActive(previous) -> (currentCount - 1).coerceAtLeast(0); else -> currentCount }
        interactionStates = interactionStates + (id to update(previous, desired, optimisticCount)); interactionBusy = interactionBusy + id
        scope.launch { action().onSuccess { result -> interactionStates = interactionStates + (id to update(previous, result.first, result.second.coerceAtLeast(0))) }.onFailure { interactionStates = interactionStates + (id to previous); error = it.message ?: "Unable to update this post." }; interactionBusy = interactionBusy - id }
    }
    fun runLike(id: String) {
        if (id in interactionBusy) return; val previous = posts.firstOrNull { it.id == id } ?: return; val optimisticLiked = !previous.likedByCurrentUser; val optimisticCount = (previous.likeCount + if (optimisticLiked) 1 else -1).coerceAtLeast(0)
        posts = posts.map { if (it.id == id) it.copy(likedByCurrentUser = optimisticLiked, likeCount = optimisticCount) else it }; interactionBusy = interactionBusy + id
        scope.launch { FynxRemoteSocialClient.like(context, id, desired = optimisticLiked).onSuccess { result -> val (liked, count) = result; posts = posts.map { if (it.id == id) it.copy(likedByCurrentUser = liked, likeCount = count.coerceAtLeast(0)) else it } }.onFailure { posts = posts.map { if (it.id == id) it.copy(likedByCurrentUser = previous.likedByCurrentUser, likeCount = previous.likeCount) else it }; error = it.message ?: "Unable to update this like." }; interactionBusy = interactionBusy - id }
    }
    fun runReaction(id: String, reaction: String) {
        if (id in interactionBusy) return; val previous = reactionStates[id] ?: FynxHomePostReactionsClient.ReactionState(); val same = previous.currentReaction == reaction; val optimisticCounts = previous.counts.toMutableMap(); previous.currentReaction?.let { current -> optimisticCounts[current] = ((optimisticCounts[current] ?: 0) - 1).coerceAtLeast(0) }; if (!same) optimisticCounts[reaction] = (optimisticCounts[reaction] ?: 0) + 1
        reactionStates = reactionStates + (id to FynxHomePostReactionsClient.ReactionState(optimisticCounts.filterValues { it > 0 }, if (same) null else reaction)); interactionBusy = interactionBusy + id; reactionPickerPostId = null
        scope.launch { val result = if (same) FynxHomePostReactionsClient.clear(context, id) else FynxHomePostReactionsClient.set(context, id, reaction); result.onSuccess { reactionStates = reactionStates + (id to it) }.onFailure { reactionStates = reactionStates + (id to previous); error = it.message ?: "Unable to update this reaction." }; interactionBusy = interactionBusy - id }
    }
    fun runFollow(username: String, following: Boolean) {
        val key = "follow:${username.removePrefix("@").trim().lowercase()}"; if (key in interactionBusy) return; interactionBusy = interactionBusy + key
        scope.launch { FynxRemoteSocialClient.follow(context, username, following).onSuccess { now -> posts = posts.map { if (it.authorUsername.equals(username, true)) it.copy(followedByCurrentUser = now) else it } }.onFailure { error = it.message ?: "Unable to update this follow." }; interactionBusy = interactionBusy - key }
    }
    fun runDelete(id: String) {
        if (id in interactionBusy) return; interactionBusy = interactionBusy + id
        scope.launch { FynxRemoteSocialClient.deletePost(context, id).onSuccess { posts = posts.filterNot { it.id == id }; interactionStates = interactionStates - id; reactionStates = reactionStates - id; deletePost = null }.onFailure { error = it.message ?: "Unable to delete your post." }; interactionBusy = interactionBusy - id }
    }
    fun runShare(post: FynxRemoteSocialClient.RemotePost) {
        if (post.id in interactionBusy) return; interactionBusy = interactionBusy + post.id
        scope.launch { sharePost(context, post).onSuccess { runCatching { FynxDiscoveryClient.recordEngagement(context, "SHARE", post.id) } }.onFailure { error = it.message ?: "No app is available to share this post." }; interactionBusy = interactionBusy - post.id }
    }
    fun openVideoDiscovery(postId: String) {
        if (postId.isBlank()) return
        videoDiscoverySourcePostId = postId
        videoDiscoveryOpen = true
        scope.launch { runCatching { FynxDiscoveryClient.recordView(context, postId) } }
    }
    LaunchedEffect(publishRefreshKey) {
        // CI-only local Discovery fixtures deliberately bypass network availability;
        // normal app sessions continue to use the authenticated trending endpoint.
        if (FynxDiscoveryClient.localVisualFixtureVideos(context) != null) loadDiscoveryVideos(true)
    }

    LaunchedEffect(publishRefreshKey) {
        val network = FynxNetworkQuality.current(context)
        if (network == FynxNetworkQuality.Level.OFFLINE) return@LaunchedEffect

        // Keep usable secondary Home data steady on weak links. A GOOD connection
        // is required before replacing existing secondary snapshots with fresh data.
        val hasExistingSecondaryData = activeStatusOwners.isNotEmpty() ||
            peopleRecommendations.isNotEmpty() ||
            marketplaceListings.isNotEmpty() ||
            discoveryVideos.isNotEmpty()
        hydrateActiveStatuses()
        if (network == FynxNetworkQuality.Level.GOOD || !hasExistingSecondaryData) {
            hydratePeopleRecommendations(0, true)
            loadHomeMarketplace(true)
            loadDiscoveryVideos(true)
        }
    }

    LaunchedEffect(feedListState, posts.size, hasMore, discoveryHasMore, loading, loadingMore, discoveryLoadingMore, feedRequestInFlight) {
        snapshotFlow { feedListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to feedListState.layoutInfo.totalItemsCount }
            .collect { (lastVisibleIndex, totalItems) ->
                if (lastVisibleIndex != null && lastVisibleIndex >= totalItems - 6 && !loading && !loadingMore && !discoveryLoadingMore && !feedRequestInFlight) {
                    if (hasMore) loadMore() else if (discoveryHasMore) hydrateDiscovery(discoveryOffset)
                }
            }
    }

    val homeInsertions = remember(currentUsername, marketplaceListings.isNotEmpty(), peopleRecommendations.isNotEmpty(), discoveryVideos.isNotEmpty(), feedMode) {
        // Keep interleaving deterministic for this account across refreshes/re-entry.
        // Refresh signals must update data, not reshuffle the existing Home structure.
        val seed = currentUsername.trim().lowercase().hashCode().toLong() and 0x7fffffffL
        val available = buildList {
            if (marketplaceListings.isNotEmpty()) add("marketplace")
            if (peopleRecommendations.isNotEmpty()) add("people")
            if (discoveryVideos.isNotEmpty()) add("discovery")
        }
        val ordered = available.sortedBy { type -> seed xor type.hashCode().toLong() }
        val count = when {
            ordered.isEmpty() || posts.isEmpty() -> 0
            posts.size < 3 -> if (discoveryVideos.isNotEmpty() && "discovery" in ordered) 1 else 0
            ordered.size == 1 -> 1
            seed % 5L == 0L -> 0
            posts.size < 8 -> 1
            else -> 2
        }
        // Discovery stays reachable whenever real trending videos exist. Other
        // feed insertions keep their deterministic order in any remaining slot.
        val selected = if (discoveryVideos.isNotEmpty() && "discovery" in ordered) {
            listOf("discovery") + ordered.filterNot { it == "discovery" }.take((count - 1).coerceAtLeast(0))
        } else {
            ordered.take(count)
        }
        if (feedMode == "FOLLOWING" || selected.isEmpty() || posts.isEmpty()) {
            emptyMap()
        } else {
            val first = (2 + (seed % 5L).toInt()).coerceAtMost(posts.lastIndex)
            val second = if (posts.size > 8) {
                (8 + ((seed / 11L) % (posts.size - 8).toLong()).toInt()).coerceAtMost(posts.lastIndex)
            } else {
                (first + 1).coerceAtMost(posts.lastIndex)
            }
            val positions = listOf(first, second).distinct()
            selected.take(positions.size).mapIndexed { index, type -> positions[index] to type }.toMap()
        }
    }

    LazyColumn(
        state = feedListState,
        modifier = modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
                        listOf(
                            Color(0xFFC9D2DE).copy(alpha = 0.16f),
                            Color.Black.copy(alpha = 0.96f),
                            Color(0xFF8797A9).copy(alpha = 0.14f),
                            Color.Black.copy(alpha = 0.93f)
                        )
                    } else {
                        listOf(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.10f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.14f),
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
                        )
                    }
                )
            )
            .navigationBarsPadding()
            // Keep feed content above the floating app navigation overlay.
            .padding(bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp)
    ) {
        header?.let { content -> item(key = "home_ai_status") { content() } }
        item(key = "feed_header") {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = 0.97f)).padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column {
                    Text("Your feed", style = MaterialTheme.typography.titleMedium)
                    Text(if (feedMode == "FOLLOWING") "Latest posts from accounts you follow" else "Posts from your network and across FYNX", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = feedMode == "FOR_YOU", onClick = { changeFeedMode("FOR_YOU") }, enabled = !feedRequestInFlight, label = { Text("For you") })
                    FilterChip(selected = feedMode == "FOLLOWING", onClick = { changeFeedMode("FOLLOWING") }, enabled = !feedRequestInFlight, label = { Text("Following") })
                }
            }
        }
        if (loading) item(key = "feed_loading") { LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Loading Home feed" }) }
        error?.let { message -> item(key = "feed_error") { Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer); TextButton(onClick = { reload(true) }, enabled = !feedRequestInFlight) { Text("Retry") } } } } }
        if (!loading && posts.isEmpty() && error == null) item(key = "feed_empty") { Card(Modifier.fillMaxWidth(), shape = FynxDesign.LargeCardShape, colors = CardDefaults.cardColors(FynxDesign.Surface), border = BorderStroke(1.dp, FynxDesign.Outline.copy(alpha = .55f))) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (feedMode == "FOLLOWING") "Your Following feed is quiet" else "Your feed is ready", style = MaterialTheme.typography.titleMedium); Text(if (feedMode == "FOLLOWING") "Posts from accounts you follow will appear here. Follow people to build this timeline." else "There are no visible posts yet. Create a post or find real people to build your FYNX circle."); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = onCreatePost) { Text("Create Post") }; OutlinedButton(onClick = onOpenFindPeople) { Text("Find People") } } } } }
        if (feedMode == "FOR_YOU" && !loading && posts.isEmpty() && discoveryVideos.isNotEmpty()) {
            item(key = "home_discovery_empty_feed") {
                FynxHomeDiscoverySection(
                    videos = discoveryVideos,
                    loadingMore = discoveryVideosLoading,
                    hasMore = discoveryVideosHasMore,
                    onLoadMore = { loadDiscoveryVideos() },
                    onOpenVideo = { index -> openHomeDiscoveryViewer(index) }
                )
            }
        }
        posts.forEachIndexed { postIndex, post ->
            item(key = post.id) {
            val photoId = authorPhotos[post.authorUsername.removePrefix("@").trim().lowercase()]; val state = interactionStates[post.id] ?: FynxRemoteSocialClient.SocialInteractionState(false, false, 0, 0); val reaction = reactionStates[post.id] ?: FynxHomePostReactionsClient.ReactionState(); val busy = post.id in interactionBusy || "follow:${post.authorUsername.removePrefix("@").trim().lowercase()}" in interactionBusy
            RemotePostCard(post, currentUsername, photoId, activeStatusOwners.contains(post.authorUsername.removePrefix("@").trim().lowercase()), state, reaction, busy, postMedia[post.id].orEmpty(), playbackActive = focusedVideoPostId == post.id && !feedListState.isScrollInProgress, onOpenProfile = { onOpenAuthorProfile(post.authorUsername.removePrefix("@").trim()) }, onOpenMention = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag, onOpenStatus = { openAuthorStatus(post.authorUsername.removePrefix("@").trim()) }, onLike = { runLike(it) }, onComment = { commentsPost = post }, onFollow = { runFollow(post.authorUsername, it) }, onDelete = { deletePost = post }, onOpenAudienceEditor = { audiencePost = post }, onReport = { reportPost = post }, onInterested = { id -> scope.launch { FynxDiscoveryClient.recordInterested(context, id) } }, onNotInterested = { id -> scope.launch { FynxDiscoveryClient.recordNotInterested(context, id) } }, onSave = { id, saved -> runInteraction(id, saved, { it.saved }, { it.savedCount }, { FynxRemoteSocialClient.save(context, id, saved) }) { current, value, count -> current.copy(saved = value, savedCount = count) } }, onRepost = { id, reposted -> runInteraction(id, reposted, { it.reposted }, { it.repostCount }, { FynxRemoteSocialClient.repost(context, id, reposted) }) { current, value, count -> current.copy(reposted = value, repostCount = count) } }, onQuote = { quotePost = post; quoteText = "" }, onShare = { runShare(post) }, onOpenReactionPicker = { reactionPickerPostId = if (reactionPickerPostId == post.id) null else post.id }, onReact = { id, selected -> runReaction(id, selected) }, reactionPickerOpen = reactionPickerPostId == post.id, onOpenReactionUsers = { reactionUsersPostId = post.id }, onOpenMarketplace = onOpenMarketplace, onOpenVideoDiscovery = { openVideoDiscovery(post.id) }, onOpenMediaViewer = { items, index -> mediaViewerPost = post; mediaViewerItems = items; mediaViewerIndex = index })
            if (post.id != posts.lastOrNull()?.id) {
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth(),
                    thickness = 1.dp,
                    color = FynxDesign.Outline.copy(alpha = 0.28f)
                )
            }
        }
            homeInsertions[postIndex]?.let { type ->
                when (type) {
                    "marketplace" -> item(key = "home_marketplace_${postIndex}") {
                        FynxHomeMarketplaceCarousel(
                            listings = marketplaceListings,
                            loadingMore = marketplaceLoadingMore,
                            hasMore = marketplaceHasMore,
                            onLoadMore = { loadHomeMarketplace() },
                            onOpenListing = onOpenMarketplaceListing,
                            onOpenMarketplace = onOpenMarketplace
                        )
                    }
                    "people" -> item(key = "people_recommendations_${postIndex}") {
                        HomePeopleRecommendationsCard(
                            peopleRecommendations,
                            onOpenProfile = { onOpenAuthorProfile(it) },
                            onSeeAll = onOpenFindPeople,
                            onLoadMore = { hydratePeopleRecommendations(peopleRecommendationsOffset) },
                            loadingMore = peopleRecommendationsLoading && peopleRecommendations.isNotEmpty(),
                            onDismiss = { username ->
                                dismissedPeople = dismissedPeople + username.lowercase()
                                peopleRecommendations = peopleRecommendations.filterNot { it.username.equals(username, true) }
                            }
                        )
                    }
                    "discovery" -> item(key = "home_discovery_${postIndex}") {
                        FynxHomeDiscoverySection(
                            videos = discoveryVideos,
                            loadingMore = discoveryVideosLoading,
                            hasMore = discoveryVideosHasMore,
                            onLoadMore = { loadDiscoveryVideos() },
                            onOpenVideo = { index -> openHomeDiscoveryViewer(index) }
                        )
                    }
                }
            }
        }
        if (loadingMore) item(key = "feed_loading_more") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
    reportPost?.let { post ->
        val reasons = listOf("Harassment or bullying", "Scam or fraud", "Hate or abusive content", "Violence or dangerous content", "Spam or misleading content", "Other")
        AlertDialog(
            onDismissRequest = { if (!reportBusy) { reportPost = null; reportNotice = null } },
            title = { Text("Report post") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(reportNotice ?: "Choose why this post should be reviewed by FYNX.")
                    if (reportNotice?.startsWith("Report submitted") != true) reasons.forEach { reason ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !reportBusy) { reportReason = reason }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = reportReason == reason, onClick = { reportReason = reason }, enabled = !reportBusy)
                            Text(reason, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !reportBusy && reportNotice?.startsWith("Report submitted") != true, onClick = {
                    reportBusy = true
                    reportNotice = "Sending report…"
                    scope.launch {
                        FynxSafetyRemoteClient.submitContentReport(context, "SOCIAL_POST", post.id, reportReason)
                            .onSuccess { reportNotice = "Report submitted for review."; reportBusy = false }
                            .onFailure { reportNotice = it.message ?: "Report could not be submitted."; reportBusy = false }
                    }
                }) { Text("Submit report") }
            },
            dismissButton = { TextButton(enabled = !reportBusy, onClick = { reportPost = null; reportNotice = null }) { Text("Close") } }
        )
    }
    quotePost?.let { original ->
        AlertDialog(
            onDismissRequest = { if (!quoteBusy) { quotePost = null; quoteText = "" } },
            title = { Text("Quote post") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = quoteText,
                        onValueChange = { quoteText = it.take(4000) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 6,
                        label = { Text("Add your thoughts") },
                        placeholder = { Text("What would you like to say about this post?") },
                        supportingText = { Text("${quoteText.length}/4000") }
                    )
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Original post", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(original.authorDisplayName.ifBlank { "@${original.authorUsername}" }, style = MaterialTheme.typography.titleSmall)
                            Text(original.text, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            original.mediaUrl?.let { mediaPath -> RemoteSocialMedia(mediaPath, original.mediaType, playbackActive = false) }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !quoteBusy && quoteText.isNotBlank(),
                    onClick = {
                        quoteBusy = true
                        scope.launch {
                            FynxRemoteSocialClient.quotePost(context, original.id, quoteText)
                                .onSuccess { quotePost = null; quoteText = ""; reload(true) }
                                .onFailure { error = it.message ?: "Unable to quote this post." }
                            quoteBusy = false
                        }
                    }
                ) { if (quoteBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Post") }
            },
            dismissButton = { TextButton(onClick = { quotePost = null; quoteText = "" }, enabled = !quoteBusy) { Text("Cancel") } }
        )
    }
    commentsPost?.let { post -> FynxHomeCommentsPanel(post = post, initialCommentId = initialCommentId, onClose = { commentsPost = null }, onCommentCountChanged = { newCount -> posts = posts.map { if (it.id == post.id) it.copy(commentCount = newCount) else it } }, onOpenAuthorProfile = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag) }
    reactionUsersPostId?.let { postId -> ReactionUsersDialog(context = context, postId = postId, onDismiss = { reactionUsersPostId = null }) }
    authorStatusViewer?.let { HomeAuthorStatusDialog(it, onDismiss = { authorStatusViewer = null }) }
    deletePost?.let { post -> AlertDialog(onDismissRequest = { if (post.id !in interactionBusy) deletePost = null }, title = { Text("Delete post?") }, text = { Text("This will permanently remove your post from FYNX. This action cannot be undone.") }, confirmButton = { TextButton(onClick = { runDelete(post.id) }, enabled = post.id !in interactionBusy) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deletePost = null }, enabled = post.id !in interactionBusy) { Text("Cancel") } }) }
    audiencePost?.let { post -> FynxPostAudienceEditor(postId = post.id, currentVisibility = runCatching { FynxPostVisibility.valueOf(post.visibility.uppercase()) }.getOrDefault(FynxPostVisibility.PUBLIC), onDismiss = { audiencePost = null }, onSaved = { next -> posts = posts.map { if (it.id == post.id) it.copy(visibility = next.name) else it }; audiencePost = null }) }
    if (mediaViewerPost != null && mediaViewerItems.isNotEmpty()) {
        FynxPostMediaViewer(
            context = context,
            post = mediaViewerPost!!,
            media = mediaViewerItems.map { FynxPostViewerItem(it.id, it.mediaType, it.position, it.mediaUrl) },
            initialIndex = mediaViewerIndex,
            onDismiss = { mediaViewerPost = null; mediaViewerItems = emptyList() },
            onPostChanged = { liked, likeCount, saved, savedCount, reposted, repostCount, commentCount ->
                val viewerId = mediaViewerPost?.id
                if (viewerId != null) {
                    posts = posts.map { current -> if (current.id == viewerId) current.copy(likedByCurrentUser = liked, likeCount = likeCount, commentCount = commentCount) else current }
                    interactionStates = interactionStates + (viewerId to FynxRemoteSocialClient.SocialInteractionState(saved, reposted, savedCount, repostCount))
                }
            }
        )
    }
    if (homeDiscoveryViewerOpen && discoveryVideos.isNotEmpty()) {
        FynxHomeDiscoveryViewer(context = context, videos = discoveryVideos, initialIndex = homeDiscoveryViewerIndex, onLoadMore = { loadDiscoveryVideos() }, onDismiss = { homeDiscoveryViewerOpen = false }, onOpenAuthorProfile = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag)
    }
    if (videoDiscoveryOpen) {
        VideoDiscoveryDialog(context = context, sourcePostId = videoDiscoverySourcePostId, onDismiss = { videoDiscoveryOpen = false; videoDiscoverySourcePostId = null }, onOpenAuthorProfile = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag)
    }
}

@Composable
private fun ReactionUsersDialog(context: Context, postId: String, onDismiss: () -> Unit) {
    var users by remember(postId) { mutableStateOf<List<FynxHomePostReactionsClient.ReactionUser>>(emptyList()) }
    var loading by remember(postId) { mutableStateOf(true) }
    var error by remember(postId) { mutableStateOf<String?>(null) }

    LaunchedEffect(postId) {
        FynxHomePostReactionsClient.users(context, postId)
            .onSuccess { users = it; error = null }
            .onFailure { error = it.message ?: "Unable to load reaction users." }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Reactions", style = MaterialTheme.typography.titleLarge)
                        Text("People who reacted to this post", style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close reactions") }
                }
                when {
                    loading -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    error != null -> Text(error ?: "Unable to load reactions.", Modifier.fillMaxWidth().padding(20.dp), color = MaterialTheme.colorScheme.error)
                    users.isEmpty() -> Text("No reactions are available.", Modifier.fillMaxWidth().padding(20.dp))
                    else -> Column(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    ) {
                        users.forEach { user ->
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    modifier = Modifier.size(40.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(reactionEmoji(user.reaction), style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(user.displayName.ifBlank { user.username }, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                    Text("@${user.username.removePrefix("@")}", style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary, maxLines = 1)
                                }
                                Text(reactionEmoji(user.reaction), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun reactionEmoji(reaction: String): String = when (reaction.uppercase()) {
    "LOVE" -> "❤️"
    "LAUGH" -> "😂"
    "WOW" -> "😮"
    "SAD" -> "😢"
    else -> "👍"
}

@Composable
private fun VideoDiscoveryDialog(context: Context, sourcePostId: String?, onDismiss: () -> Unit, onOpenAuthorProfile: (String) -> Unit, onOpenHashtag: (String) -> Unit) {
    var videos by remember { mutableStateOf<List<FynxDiscoveryClient.TrendingPost>>(emptyList()) }
    var selectedVideo by remember { mutableStateOf<FynxDiscoveryClient.TrendingPost?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        FynxDiscoveryClient.trending(context, 50).onSuccess { result ->
            videos = result.filter { it.mediaId != null && it.mediaType.equals("video", true) }
            error = null
        }.onFailure { error = it.message ?: "Unable to load video discovery." }
        loading = false
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close video discovery") }
                    Column(Modifier.weight(1f)) {
                        Text("Discover videos", style = MaterialTheme.typography.titleLarge)
                        Text("Real FYNX videos ranked by the existing discovery service", style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary)
                    }
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    error != null -> Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(error ?: "Video discovery unavailable.", color = MaterialTheme.colorScheme.error); Text("Try again after checking your connection.", style = MaterialTheme.typography.bodySmall) }
                    videos.isEmpty() -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) { Text("No discoverable videos are available yet.") }
                    else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(videos, key = { it.id }) { video ->
                            VideoDiscoveryCard(video = video, isSource = video.id == sourcePostId, onOpen = { selectedVideo = video }, onOpenAuthorProfile = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag)
                        }
                    }
                }
            }
        }
    }
    selectedVideo?.let { video ->
        val viewerPost = FynxRemoteSocialClient.RemotePost(
            id = video.id,
            authorId = "",
            authorUsername = video.authorUsername,
            authorDisplayName = video.authorDisplayName,
            text = video.text,
            visibility = "PUBLIC",
            mediaId = video.mediaId,
            mediaType = video.mediaType,
            mediaUrl = video.mediaId?.let { "/api/social/media/" + it },
            timestamp = video.timestamp,
            likeCount = video.likeCount,
            commentCount = video.commentCount,
            likedByCurrentUser = false,
            followedByCurrentUser = false
        )
        FynxPostMediaViewer(
            context = context,
            post = viewerPost,
            media = listOfNotNull(video.mediaId?.let { FynxPostViewerItem(it, "video", 0, "/api/social/media/" + it) }),
            onDismiss = { selectedVideo = null }
        )
    }
}

@Composable
private fun VideoDiscoveryCard(video: FynxDiscoveryClient.TrendingPost, isSource: Boolean, onOpen: () -> Unit, onOpenAuthorProfile: (String) -> Unit, onOpenHashtag: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaPath = video.mediaId?.let { "/api/social/media/$it" }
    Card(Modifier.fillMaxWidth().padding(horizontal = 10.dp), shape = FynxDesign.LargeCardShape) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(video.authorDisplayName.ifBlank { video.authorUsername }, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text("${video.authorUsername.removePrefix("@")} • ${relative(video.timestamp)}", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1)
                }
                if (isSource) Text("From your feed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (video.text.isNotBlank()) FynxExpandableCaption(video.text, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), collapsedMaxLines = 4, textStyle = MaterialTheme.typography.bodyMedium, onOpenAuthorProfile = onOpenAuthorProfile, onOpenHashtag = onOpenHashtag)
            mediaPath?.let { path ->
                RemoteSocialMedia(path, video.mediaType, onOpenMarketplace = null, onOpenMedia = { scope.launch { runCatching { FynxDiscoveryClient.recordView(context, video.id) } }; onOpen() })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("${video.likeCount} likes", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
                Text("${video.commentCount} comments", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
                Text("${video.shareCount} shares", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
            }
        }
    }
}

private fun captionContrastRatio(background: Color, foreground: Color): Float {
    val lighter = maxOf(background.luminance(), foreground.luminance())
    val darker = minOf(background.luminance(), foreground.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
}

@Composable
private fun RemotePostCard(post: FynxRemoteSocialClient.RemotePost, currentUsername: String, profilePhotoMediaId: String?, hasActiveStatus: Boolean, interactionState: FynxRemoteSocialClient.SocialInteractionState, reactionState: FynxHomePostReactionsClient.ReactionState, interactionBusy: Boolean, mediaItems: List<FynxHomePostMediaClient.PostMediaItem>, playbackActive: Boolean, onOpenProfile: () -> Unit, onOpenMention: (String) -> Unit, onOpenHashtag: (String) -> Unit, onOpenStatus: () -> Unit, onLike: (String) -> Unit, onComment: () -> Unit, onFollow: (Boolean) -> Unit, onDelete: () -> Unit, onReport: () -> Unit, onInterested: (String) -> Unit, onNotInterested: (String) -> Unit, onSave: (String, Boolean) -> Unit, onRepost: (String, Boolean) -> Unit, onQuote: () -> Unit, onShare: () -> Unit, onOpenReactionPicker: () -> Unit, onReact: (String, String) -> Unit, onOpenAudienceEditor: () -> Unit, reactionPickerOpen: Boolean, onOpenReactionUsers: () -> Unit, onOpenMarketplace: () -> Unit, onOpenVideoDiscovery: () -> Unit, onOpenMediaViewer: (List<FynxHomePostMediaClient.PostMediaItem>, Int) -> Unit) {
    val context = LocalContext.current
    var menuOpen by remember(post.id) { mutableStateOf(false) }
    var repostMenuOpen by remember(post.id) { mutableStateOf(false) }
    val marketplaceListingId = Regex("""(?m)^Listing ID:\s*(\d+)\s*$""").find(post.text)?.groupValues?.getOrNull(1)
    val mine = post.authorUsername.equals(currentUsername.removePrefix("@"), true); val marketplaceAd = post.text.startsWith(MARKETPLACE_AD_MARKER); val displayText = if (marketplaceAd) post.text.removePrefix(MARKETPLACE_AD_MARKER).trim() else post.text
    val openMarketplaceTarget: (() -> Unit)? = if (marketplaceAd) { { if (marketplaceListingId.isNullOrBlank()) onOpenMarketplace() else context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FynxDeepLinkParser.marketplaceAppLink(marketplaceListingId)))) } } else null
    Column(
        Modifier.fillMaxWidth().background(
            Brush.verticalGradient(
                listOf(
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.075f),
                    MaterialTheme.colorScheme.background.copy(alpha = 0.97f),
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.14f),
                    MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                )
            )
        )
    ) {
        if (post.isDiscovery) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Explore, "Suggested for you", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)); Text("Suggested for you", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        if (!post.repostedByUsername.isNullOrBlank()) {
            val reposterUsername = post.repostedByUsername.orEmpty()
            val reposterName = post.repostedByDisplayName?.takeIf { it.isNotBlank() }
                ?: "@${reposterUsername.removePrefix("@")}"
            Row(
                Modifier.fillMaxWidth().padding(start = 70.dp, end = 12.dp, top = 4.dp, bottom = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(Icons.Default.Repeat, contentDescription = "Reposted by $reposterName", modifier = Modifier.size(14.dp), tint = FynxDesign.TextSecondary)
                Text(
                    if (reposterUsername.equals(currentUsername.removePrefix("@"), true)) "You reposted" else "$reposterName reposted",
                    style = MaterialTheme.typography.labelSmall,
                    color = FynxDesign.TextSecondary,
                    maxLines = 1
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = if (hasActiveStatus) onOpenStatus else onOpenProfile, modifier = Modifier.size(50.dp).semantics { contentDescription = if (hasActiveStatus) "Open ${post.authorDisplayName.ifBlank { post.authorUsername }} status" else "Open ${post.authorDisplayName.ifBlank { post.authorUsername }} profile" }) { Box(Modifier.size(50.dp).border(if (hasActiveStatus) 2.dp else 0.dp, if (hasActiveStatus) Color(0xFF22C55E) else Color.Transparent, CircleShape).padding(if (hasActiveStatus) 2.dp else 0.dp)) { FynxRemoteProfileAvatar(profilePhotoMediaId, post.authorDisplayName.ifBlank { post.authorUsername }, Modifier.size(46.dp).clip(CircleShape), ownerUsername = post.authorUsername) } }
            Spacer(Modifier.width(8.dp)); Column(Modifier.weight(1f)) { Text(post.authorDisplayName.ifBlank { post.authorUsername }, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.clickable { onOpenProfile() }); Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { Text("@${post.authorUsername.removePrefix("@")} • ${relative(post.timestamp)}", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1); val audienceIcon = when (post.visibility.uppercase()) { "PUBLIC" -> Icons.Default.Public; "FRIENDS_ONLY" -> Icons.Default.Group; "SELECTED_PEOPLE" -> Icons.Default.Person; "ONLY_ME" -> Icons.Default.Lock; else -> null }; audienceIcon?.let { icon -> if (post.authorUsername.equals(currentUsername.removePrefix("@"), true)) IconButton(onClick = onOpenAudienceEditor, modifier = Modifier.size(30.dp), enabled = !interactionBusy) { Icon(icon, "Change post audience", modifier = Modifier.size(16.dp), tint = FynxDesign.TextSecondary) } else Icon(icon, contentDescription = when (post.visibility.uppercase()) { "PUBLIC" -> "Public post"; "FRIENDS_ONLY" -> "Friends post"; "SELECTED_PEOPLE" -> "Selected people post"; else -> "Only me post" }, modifier = Modifier.size(14.dp), tint = FynxDesign.TextSecondary) } }; if (!post.location.isNullOrBlank()) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { Icon(Icons.Default.LocationOn, contentDescription = "Post location", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary); Text(post.location, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1) } }; if (!post.feelingActivity.isNullOrBlank()) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { Icon(Icons.Default.SentimentSatisfied, contentDescription = if (post.feelingActivityType == "ACTIVITY") "Post activity" else "Post feeling", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary); Text(if (post.feelingActivityType == "ACTIVITY") "Activity: ${post.feelingActivity}" else "Feeling: ${post.feelingActivity}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1) } } }
            if (mine) {
                Box {
                    IconButton(onClick = { menuOpen = true }, enabled = !interactionBusy) { Icon(Icons.Default.MoreHoriz, "Post options") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (interactionState.saved) "Remove from saved" else "Save post") },
                            onClick = { menuOpen = false; onSave(post.id, !interactionState.saved) },
                            leadingIcon = { Icon(if (interactionState.saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null) }
                        )
                        DropdownMenuItem(
                            text = { Text(if (interactionState.reposted) "Undo repost" else "Repost") },
                            onClick = { menuOpen = false; onRepost(post.id, !interactionState.reposted) },
                            leadingIcon = { Icon(Icons.Default.Repeat, null) }
                        )
                        DropdownMenuItem(
                            text = { Text("Quote post") },
                            onClick = { menuOpen = false; onQuote() },
                            leadingIcon = { Icon(Icons.Default.FormatQuote, null) }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete post") },
                            onClick = { menuOpen = false; onDelete() },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, null) }
                        )
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onFollow(post.followedByCurrentUser) }, enabled = !interactionBusy) { Text(if (post.followedByCurrentUser) "Following" else "Follow") }
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = !interactionBusy) { Icon(Icons.Default.MoreHoriz, "Post options") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (interactionState.saved) "Remove from saved" else "Save post") },
                                onClick = { menuOpen = false; onSave(post.id, !interactionState.saved) },
                                leadingIcon = { Icon(if (interactionState.saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null) }
                            )
                            DropdownMenuItem(text = { Text("I'm interested") }, onClick = { menuOpen = false; onInterested(post.id) })
                            DropdownMenuItem(text = { Text("Share post") }, onClick = { menuOpen = false; onShare() }, leadingIcon = { Icon(Icons.Default.Share, null) })
                            DropdownMenuItem(text = { Text("I'm not interested") }, onClick = { menuOpen = false; onNotInterested(post.id) })
                            DropdownMenuItem(text = { Text("Report post") }, onClick = { menuOpen = false; onReport() })
                        }
                    }
                }
            }
        }
        if (marketplaceAd) Text("MARKETPLACE", Modifier.padding(horizontal = 12.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        if (displayText.isNotBlank()) {
            val backgroundColor = post.textBackgroundColor?.let { Color(it) }
            val requestedForeground = post.textForegroundColor?.let { Color(it) } ?: MaterialTheme.colorScheme.onBackground
            val foregroundColor = if (backgroundColor != null && captionContrastRatio(backgroundColor, requestedForeground) < 4.5f) {
                if (captionContrastRatio(backgroundColor, Color.White) >= captionContrastRatio(backgroundColor, Color.Black)) Color.White else Color.Black
            } else requestedForeground
            if (backgroundColor != null && !post.textBackground.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = backgroundColor,
                    tonalElevation = 0.dp
                ) {
                    FynxExpandableCaption(displayText, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(color = foregroundColor), onOpenAuthorProfile = onOpenMention, onOpenHashtag = onOpenHashtag)
                }
            } else {
                FynxExpandableCaption(displayText, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), onOpenAuthorProfile = onOpenMention, onOpenHashtag = onOpenHashtag)
            }
        }
        post.quotedPost?.let { quoted ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FormatQuote, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(5.dp))
                        Text("Quoted post", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(quoted.authorDisplayName.ifBlank { "@${quoted.authorUsername}" }, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text("@${quoted.authorUsername.removePrefix("@")}", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1)
                    if (quoted.text.isNotBlank()) Text(quoted.text, style = MaterialTheme.typography.bodyMedium, maxLines = 5)
                    quoted.mediaUrl?.let { mediaPath ->
                        RemoteSocialMedia(mediaPath, quoted.mediaType, playbackActive = false)
                    }
                }
            }
        }
        if (mediaItems.isNotEmpty()) {
            PostMediaGrid(mediaItems, playbackActive = playbackActive, onOpenMedia = { index -> onOpenMediaViewer(mediaItems, index) }, onOpenVideoDiscovery = onOpenVideoDiscovery.takeIf { mediaItems.size == 1 }, postId = post.id, musicMediaId = post.musicMediaId, musicTitle = post.musicTitle.orEmpty(), musicArtist = post.musicArtist.orEmpty(), musicDurationMs = post.musicDurationMs)
        } else {
            post.mediaUrl?.let { RemoteSocialMedia(it, post.mediaType, openMarketplaceTarget, playbackActive = playbackActive, soundtrackPostId = post.id, soundtrackMediaId = post.musicMediaId, soundtrackTitle = post.musicTitle.orEmpty(), soundtrackArtist = post.musicArtist.orEmpty(), soundtrackDurationMs = post.musicDurationMs) }
        }
        if (marketplaceAd) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.End) { OutlinedButton(onClick = { openMarketplaceTarget?.invoke() ?: onOpenMarketplace() }) { Icon(Icons.Default.ShoppingBag, null); Spacer(Modifier.width(5.dp)); Text("View in Marketplace") } }
        if (reactionPickerOpen) Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), shape = MaterialTheme.shapes.large, tonalElevation = 2.dp) { Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { ReactionChoice("👍", "LIKE", reactionState.currentReaction == "LIKE", onReact = { onReact(post.id, it) }); ReactionChoice("❤️", "LOVE", reactionState.currentReaction == "LOVE", onReact = { onReact(post.id, it) }); ReactionChoice("😂", "LAUGH", reactionState.currentReaction == "LAUGH", onReact = { onReact(post.id, it) }); ReactionChoice("😮", "WOW", reactionState.currentReaction == "WOW", onReact = { onReact(post.id, it) }); ReactionChoice("😢", "SAD", reactionState.currentReaction == "SAD", onReact = { onReact(post.id, it) }) } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            FeedActionButton(onClick = { onLike(post.id) }, onLongClick = onOpenReactionPicker, enabled = !interactionBusy, icon = if (post.likedByCurrentUser) Icons.Default.Favorite else Icons.Default.FavoriteBorder, label = "Like", longClickLabel = "Open post reactions", count = reactionState.total.coerceAtLeast(post.likeCount), active = post.likedByCurrentUser)
            FeedActionButton(onClick = onComment, enabled = !interactionBusy, icon = Icons.Default.ChatBubbleOutline, label = "Comment", count = post.commentCount)
            if (!mine) FeedActionButton(onClick = { repostMenuOpen = true }, enabled = !interactionBusy, icon = Icons.Default.Repeat, label = "Repost", count = interactionState.repostCount, active = interactionState.reposted)
            FeedActionButton(onClick = onShare, enabled = !interactionBusy, icon = Icons.Default.Share, label = "Share")
            FeedActionButton(onClick = { onSave(post.id, !interactionState.saved) }, enabled = !interactionBusy, icon = if (interactionState.saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, label = if (interactionState.saved) "Saved" else "Save", count = interactionState.savedCount, active = interactionState.saved)
            DropdownMenu(expanded = repostMenuOpen, onDismissRequest = { repostMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (interactionState.reposted) "Undo repost" else "Repost") },
                    onClick = { repostMenuOpen = false; onRepost(post.id, !interactionState.reposted) },
                    leadingIcon = { Icon(Icons.Default.Repeat, null) }
                )
                DropdownMenuItem(
                    text = { Text("Quote post") },
                    onClick = { repostMenuOpen = false; onQuote() },
                    leadingIcon = { Icon(Icons.Default.FormatQuote, null) }
                )
            }
        }
        if (reactionState.total > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) { Text(reactionSummary(reactionState), style = MaterialTheme.typography.labelMedium, color = FynxDesign.TextSecondary, modifier = Modifier.combinedClickable(role = Role.Button, onClickLabel = "Open people who reacted", onClick = onOpenReactionUsers)) }
    }
}

@Composable
private fun PostMediaGrid(items: List<FynxHomePostMediaClient.PostMediaItem>, playbackActive: Boolean, onOpenMedia: (Int) -> Unit, onOpenVideoDiscovery: (() -> Unit)?, postId: String, musicMediaId: String?, musicTitle: String, musicArtist: String, musicDurationMs: Long) {
    val visualItems = items.filter { it.mediaType.equals("image", true) || it.mediaType.equals("video", true) }
    val visual = visualItems.take(4)
    val totalVisualCount = visualItems.size
    if (visual.isEmpty()) return
    @Composable fun Cell(item: FynxHomePostMediaClient.PostMediaItem, index: Int, modifier: Modifier = Modifier, overflowCount: Int = 0) {
        Box(modifier.clip(RoundedCornerShape(4.dp)).clickable { onOpenMedia(index) }) {
            RemoteSocialMedia(item.mediaUrl, item.mediaType, onOpenMedia = { onOpenMedia(index) }, playbackActive = playbackActive && index == visual.indexOfFirst { it.mediaType.equals("video", true) }, soundtrackPostId = postId.takeIf { index == 0 }, soundtrackMediaId = musicMediaId.takeIf { index == 0 }, soundtrackTitle = musicTitle, soundtrackArtist = musicArtist, soundtrackDurationMs = musicDurationMs)
            if (overflowCount > 0) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)), contentAlignment = Alignment.Center) {
                    Text("+$overflowCount", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                }
            }
        }
    }
    when (visual.size) {
        1 -> Cell(visual[0], 0)
        2 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Cell(visual[0], 0, Modifier.weight(1f))
            Cell(visual[1], 1, Modifier.weight(1f))
        }
        3 -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { Box(Modifier.weight(1f)) { Cell(visual[0], 0) }; Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Cell(visual[1], 1); Cell(visual[2], 2) } }
        else -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { Box(Modifier.weight(1f)) { Cell(visual[0], 0) }; Box(Modifier.weight(1f)) { Cell(visual[1], 1) } }; Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { Box(Modifier.weight(1f)) { Cell(visual[2], 2) }; Box(Modifier.weight(1f)) { Cell(visual[3], 3, overflowCount = (totalVisualCount - 4).coerceAtLeast(0)) } } }
    }
    if (totalVisualCount > 1) Text(totalVisualCount.toString() + " media", Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
}

@Composable
private fun ReactionChoice(emoji: String, reaction: String, active: Boolean, onReact: (String) -> Unit) {
    val reactionLabel = when (reaction) {
        "LIKE" -> "like"
        "LOVE" -> "love"
        "LAUGH" -> "laugh"
        "WOW" -> "wow"
        "SAD" -> "sad"
        else -> "reaction"
    }
    TextButton(
        onClick = { onReact(reaction) },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "React with $reactionLabel"
                role = Role.Button
            },
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (active) MaterialTheme.colorScheme.primary else FynxDesign.TextPrimary
        )
    ) {
        Text(emoji, style = MaterialTheme.typography.titleLarge)
    }
}
private fun reactionSummary(state: FynxHomePostReactionsClient.ReactionState): String { val order = listOf("LIKE" to "👍", "LOVE" to "❤️", "LAUGH" to "😂", "WOW" to "😮", "SAD" to "😢"); val visible = order.filter { (key, _) -> (state.counts[key] ?: 0) > 0 }.take(5); return "${visible.joinToString(" ") { it.second }}  ${state.total} reaction${if (state.total == 1) "" else "s"}" }

@Composable
private fun RowScope.FeedActionButton(onClick: () -> Unit, onLongClick: (() -> Unit)? = null, enabled: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, longClickLabel: String? = null, count: Int? = null, active: Boolean = false) {
    Box(Modifier.heightIn(min = 50.dp).weight(1f).combinedClickable(enabled = enabled, role = Role.Button, onClickLabel = label, onLongClickLabel = longClickLabel, onLongClick = onLongClick, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(21.dp), tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (count != null) { Spacer(Modifier.width(4.dp)); Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
    }
}

private fun sharePost(context: Context, post: FynxRemoteSocialClient.RemotePost): Result<Unit> = runCatching { val text = if (post.text.startsWith(MARKETPLACE_AD_MARKER)) "${post.text.removePrefix(MARKETPLACE_AD_MARKER).trim()}\n\nSee this product on FYNX Marketplace." else "${post.authorDisplayName.ifBlank { post.authorUsername }} on FYNX:\n${post.text}".trim(); val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text); putExtra(Intent.EXTRA_TITLE, "Share from FYNX") }; context.startActivity(Intent.createChooser(intent, "Share with…")) }

@Composable
private fun FynxFeedTextureVideo(
    file: File,
    poster: Bitmap?,
    aspectRatio: Float,
    durationMs: Long,
    playbackActive: Boolean,
    muted: Boolean,
    retryNonce: Int,
    onRetryMedia: () -> Unit,
    onPlayingChanged: (Boolean) -> Unit,
    onMutedChanged: (Boolean) -> Unit,
    onOpenFullscreen: (() -> Unit)?,
    fullScreenControls: Boolean,
    soundtrackMediaId: String? = null,
    soundtrackOwnerKey: String? = null,
    soundtrackTitle: String = "",
    soundtrackArtist: String = "",
    soundtrackDurationMs: Long = 0L
) {
    val textureState = remember(file) { mutableStateOf<android.graphics.SurfaceTexture?>(null) }
    val textureViewState = remember(file) { mutableStateOf<TextureView?>(null) }
    val surface = remember(textureState.value) { textureState.value?.let(::Surface) }
    val player = remember(file) { MediaPlayer() }
    var prepared by remember(file) { mutableStateOf(false) }
    var playing by remember(file) { mutableStateOf(false) }
    var playbackPositionMs by remember(file) { mutableLongStateOf(0L) }
    var hasVideoFrame by remember(file) { mutableStateOf(false) }
    var playbackError by remember(file) { mutableStateOf(false) }
    var soundtrackFile by remember(soundtrackMediaId) { mutableStateOf<File?>(null) }
    var soundtrackEnabled by remember(soundtrackMediaId) { mutableStateOf(false) }
    var soundtrackLoading by remember(soundtrackMediaId) { mutableStateOf(false) }
    var soundtrackFailed by remember(soundtrackMediaId) { mutableStateOf(false) }
    var soundtrackManuallyDisabled by remember(soundtrackMediaId) { mutableStateOf(false) }
    var songDetailsOpen by remember(soundtrackMediaId) { mutableStateOf(false) }
    val latestPlaybackActive by rememberUpdatedState(playbackActive)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun startAttachedMusic() {
        val mediaId = soundtrackMediaId?.takeIf { it.isNotBlank() } ?: return
        if (soundtrackManuallyDisabled) return
        soundtrackEnabled = true
        if (soundtrackFile != null || soundtrackLoading) return
        scope.launch {
            soundtrackLoading = true
            soundtrackFailed = false
            val downloaded = withContext(Dispatchers.IO) {
                runCatching { FynxMediaCache.getOrDownload(context, "/api/social/music/media/$mediaId", "audio") }.getOrNull()
            }
            soundtrackFile = downloaded
            soundtrackFailed = downloaded == null
            soundtrackLoading = false
            if (!latestPlaybackActive || downloaded == null) soundtrackEnabled = false
        }
    }

    Box(
        Modifier.fillMaxSize().then(
            if (onOpenFullscreen != null) {
                Modifier.clickable(
                    role = Role.Button,
                    onClickLabel = "Play video full screen",
                    onClick = onOpenFullscreen
                ).semantics(mergeDescendants = true) {
                    contentDescription = if (durationMs > 0L) {
                        "Video preview. Tap to play full screen. Video duration ${formatHomeVideoDuration(durationMs)}"
                    } else {
                        "Video preview. Tap to play full screen"
                    }
                }
            } else Modifier
        )
    ) {
        // Letterboxed areas use a softened frame from this clip rather than empty black bars.
        // Keep a crisp first-frame poster over the player until Android confirms that
        // decoded video pixels have reached the TextureView. A prepared MediaPlayer
        // alone is not proof that a frame was rendered (some H.264 files prepare but
        // produce a black surface for a moment or fail before the first frame).
        FynxVideoAmbientBackdrop(poster = poster, modifier = Modifier.fillMaxSize())
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    textureViewState.value = this
                    isClickable = false
                    isFocusable = false
                    // A transparent TextureView lets the matching blurred video frame show through its fitted side areas.
                    setOpaque(false)
                    // TextureView does not support background drawables; the parent Box provides the black video background.
                    setSurfaceTextureListener(object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(texture: android.graphics.SurfaceTexture, width: Int, height: Int) {
                            textureState.value = texture
                            textureViewState.value?.let { applyFynxFeedVideoFit(it, aspectRatio) }
                        }
                        override fun onSurfaceTextureSizeChanged(texture: android.graphics.SurfaceTexture, width: Int, height: Int) {
                            textureViewState.value?.let { applyFynxFeedVideoFit(it, aspectRatio) }
                        }
                        override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
                            if (textureViewState.value?.surfaceTexture === texture) textureViewState.value = null
                            textureState.value = null
                            return true
                        }
                        override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) {
                            hasVideoFrame = true
                        }
                    })
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { textureViewState.value = it }
        )
        if (!hasVideoFrame) {
            poster?.let { frame ->
                Image(
                    bitmap = frame.asImageBitmap(),
                    contentDescription = "Video preview",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
        if (playbackError) {
            Column(
                Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("This video could not start", color = Color.White, style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onRetryMedia) {
                    Text("Retry video", color = Color.White)
                }
            }
        }
        if (!soundtrackMediaId.isNullOrBlank()) {
            Surface(Modifier.align(Alignment.TopStart).padding(10.dp), shape = RoundedCornerShape(18.dp), color = Color.Black.copy(alpha = 0.68f), tonalElevation = 0.dp) {
                Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MusicNote, contentDescription = "Attached music", tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Column(Modifier.weight(1f, fill = false).clickable { songDetailsOpen = true }) {
                        Text(if (soundtrackTitle.isBlank()) "Music" else if (soundtrackArtist.isBlank()) soundtrackTitle else "$soundtrackTitle · $soundtrackArtist", color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        if (soundtrackLoading) Text("Loading music…", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                        if (soundtrackFailed) Text("Music unavailable — retry", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                    IconButton(enabled = playbackActive && !soundtrackLoading, onClick = {
                        if (soundtrackEnabled) {
                            soundtrackEnabled = false
                            soundtrackManuallyDisabled = true
                            soundtrackOwnerKey?.let { FynxCatalogueMusicPlayback.pause(it) }
                        } else {
                            soundtrackManuallyDisabled = false
                            startAttachedMusic()
                        }
                    }) {
                        Icon(if (soundtrackEnabled) Icons.Default.Pause else Icons.Default.PlayArrow, if (soundtrackEnabled) "Pause attached music" else "Play attached music", tint = Color.White)
                    }
                }
            }
        }
        if (fullScreenControls && durationMs > 0L) {
            val durationLabel = formatHomeVideoDuration(durationMs)
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                    .semantics { contentDescription = "Video duration $durationLabel" },
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.72f),
                tonalElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(durationLabel, color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
            Column(
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = 12.dp, end = 124.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "${formatHomeVideoDuration(playbackPositionMs)} / $durationLabel",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                LinearProgressIndicator(
                    progress = { (playbackPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                        .semantics { contentDescription = "Video playback progress" },
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.32f)
                )
            }
        }
        Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.BottomEnd) {
            IconButton(onClick = { onMutedChanged(!muted) }) {
                Icon(
                    if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    if (fullScreenControls) {
                        if (muted) "Unmute full-screen video" else "Mute full-screen video"
                    } else {
                        if (muted) "Unmute video" else "Mute video"
                    },
                    tint = Color.White
                )
            }
        }
        if (fullScreenControls) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!prepared && !playbackError) {
                    CircularProgressIndicator(Modifier.size(34.dp), color = Color.White, strokeWidth = 3.dp)
                } else if (prepared && !playbackError) {
                    FilledIconButton(
                        onClick = {
                            runCatching {
                                if (playing) { player.pause(); playing = false } else {
                                    player.start(); playing = true
                                    startAttachedMusic()
                                }
                                onPlayingChanged(playing)
                            }
                        },
                        modifier = Modifier.size(56.dp)
                    ) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause full-screen video" else "Play full-screen video") }
                }
            }
        }
    }

    LaunchedEffect(playbackActive, soundtrackOwnerKey) {
        if (!playbackActive) {
            soundtrackEnabled = false
            soundtrackOwnerKey?.let { FynxCatalogueMusicPlayback.pause(it) }
        }
    }
    LaunchedEffect(soundtrackEnabled, playing, playbackPositionMs, soundtrackFile, soundtrackMediaId, soundtrackOwnerKey, muted) {
        val mediaId = soundtrackMediaId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val owner = soundtrackOwnerKey?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val audioFile = soundtrackFile
        if (soundtrackEnabled && playing && audioFile != null) {
            FynxCatalogueMusicPlayback.playAt(context, mediaId, audioFile, owner, playbackPositionMs, if (muted) 0f else 0.85f)
            FynxCatalogueMusicPlayback.syncTo(owner, playbackPositionMs)
        } else FynxCatalogueMusicPlayback.pause(owner)
    }
    LaunchedEffect(textureViewState.value, aspectRatio) {
        textureViewState.value?.let { applyFynxFeedVideoFit(it, aspectRatio) }
    }
    DisposableEffect(surface) {
        onDispose { runCatching { surface?.release() } }
    }

    LaunchedEffect(file, surface, retryNonce) {
        if (surface == null) return@LaunchedEffect
        prepared = false
        playing = false
        hasVideoFrame = false
        playbackError = false
        onPlayingChanged(false)
        runCatching {
            player.reset()
            player.setDataSource(file.absolutePath)
            player.setSurface(surface)
            player.isLooping = true
            player.setVolume(if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f, if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f)
            player.setOnPreparedListener {
                prepared = true
                playbackPositionMs = it.currentPosition.toLong().coerceAtLeast(0L)
                if (playbackActive && !fullScreenControls) runCatching { it.start(); playing = true; onPlayingChanged(true) }
            }
            player.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) hasVideoFrame = true
                false
            }
            player.setOnCompletionListener {
                playing = false
                playbackPositionMs = 0L
                onPlayingChanged(false)
            }
            player.setOnErrorListener { _, _, _ ->
                prepared = false
                playing = false
                playbackError = true
                onPlayingChanged(false)
                true
            }
            player.prepareAsync()
        }.onFailure {
            prepared = false
            playing = false
            playbackError = true
            onPlayingChanged(false)
        }
    }
    LaunchedEffect(muted, prepared, soundtrackEnabled) {
        if (!prepared) return@LaunchedEffect
        // Keep the actual decoder volume in sync with the visible mute control.
        runCatching { player.setVolume(if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f, if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f) }
    }
    LaunchedEffect(playbackActive, prepared) {
        if (!prepared) return@LaunchedEffect
        runCatching {
            if (playbackActive && !playing && !fullScreenControls) { player.start(); playing = true; onPlayingChanged(true) }
            else if (!playbackActive && playing) { player.pause(); playing = false; onPlayingChanged(false) }
        }
    }
    LaunchedEffect(playing, prepared, player) {
        while (playing && prepared) {
            playbackPositionMs = runCatching { player.currentPosition.toLong().coerceAtLeast(0L) }
                .getOrDefault(playbackPositionMs)
            delay(250L)
        }
        if (prepared) {
            playbackPositionMs = runCatching { player.currentPosition.toLong().coerceAtLeast(0L) }
                .getOrDefault(playbackPositionMs)
        }
    }
    LaunchedEffect(muted, prepared, soundtrackEnabled) {
        if (prepared) runCatching { player.setVolume(if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f, if (muted) 0f else if (soundtrackEnabled) 0.35f else 1f) }
    }
    DisposableEffect(file, soundtrackOwnerKey) {
        onDispose { soundtrackOwnerKey?.let { FynxCatalogueMusicPlayback.pause(it) }; runCatching { player.stop() }; runCatching { player.release() }; textureState.value = null }
    }
    if (songDetailsOpen && !soundtrackMediaId.isNullOrBlank()) {
        FynxMusicSongDetailSurface(
            mediaId = soundtrackMediaId,
            title = soundtrackTitle,
            artist = soundtrackArtist,
            durationMs = soundtrackDurationMs,
            onDismiss = { songDetailsOpen = false }
        )
    }
}

private fun formatHomeVideoDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L).toInt()
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    val mm = minutes.toString().padStart(2, '0')
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0) "$hours:$mm:$ss" else "$mm:$ss"
}

private fun applyFynxFeedVideoFit(view: TextureView, sourceAspectRatio: Float) {
    val width = view.width.toFloat()
    val height = view.height.toFloat()
    if (width <= 0f || height <= 0f) return
    val sourceRatio = sourceAspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
    val containerRatio = width / height
    val scaleX = if (sourceRatio < containerRatio) sourceRatio / containerRatio else 1f
    val scaleY = if (sourceRatio > containerRatio) containerRatio / sourceRatio else 1f
    view.setTransform(Matrix().apply { setScale(scaleX, scaleY, width / 2f, height / 2f) })
}

@Composable
internal fun RemoteSocialMedia(path: String, type: String?, onOpenMarketplace: (() -> Unit)? = null, onOpenMedia: (() -> Unit)? = null, playbackActive: Boolean = true, soundtrackPostId: String? = null, soundtrackMediaId: String? = null, soundtrackTitle: String = "", soundtrackArtist: String = "", soundtrackDurationMs: Long = 0L) {
    val context = LocalContext.current
    var file by remember(path) { mutableStateOf<File?>(null) }
    var mediaLoading by remember(path) { mutableStateOf(true) }
    var mediaFailed by remember(path) { mutableStateOf(false) }
    var reloadNonce by remember(path) { mutableIntStateOf(0) }
    var videoAspectRatio by remember(path) { mutableFloatStateOf(16f / 9f) }
    var videoDurationMs by remember(path) { mutableLongStateOf(0L) }
    var videoPoster by remember(path) { mutableStateOf<Bitmap?>(null) }
    var muted by remember(path) { mutableStateOf(true) }
    var fullscreen by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, reloadNonce) {
        mediaLoading = true
        mediaFailed = false
        file = withContext(Dispatchers.IO) { FynxMediaCache.getOrDownload(context, path, type, forceRefresh = reloadNonce > 0) }
        mediaFailed = file == null
        mediaLoading = false
    }
    LaunchedEffect(file, type) {
        if (file != null && type.equals("video", ignoreCase = true)) {
            val visual = readFynxVideoVisual(file!!)
            videoAspectRatio = visual.aspectRatio
            videoDurationMs = visual.durationMs
            videoPoster = visual.poster
        } else {
            videoPoster = null
        }
    }
    if (mediaLoading) Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    else if (mediaFailed || file == null) {
        Column(Modifier.fillMaxWidth().height(220.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.BrokenImage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Media unavailable", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { reloadNonce++ }) { Text("Retry media") }
        }
    }
    else if (type.equals("audio", ignoreCase = true)) AudioPostPlayer(file!!)
    else if (type.equals("video", ignoreCase = true)) {
        val previewAspectRatio = videoAspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Fit the real clip shape inside the post width and a comfortable height.
            // Portrait clips stay narrower and centered; landscape clips use more width.
            val previewHeight = minOf(340.dp, maxWidth / previewAspectRatio)
            val previewWidth = previewHeight * previewAspectRatio
            Box(
                Modifier.align(Alignment.Center)
                    .width(previewWidth)
                    .height(previewHeight)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
            ) {
                FynxFeedTextureVideo(
                    file = file!!,
                    poster = videoPoster,
                    aspectRatio = videoAspectRatio,
                    durationMs = videoDurationMs,
                    playbackActive = playbackActive && !fullscreen,
                    muted = muted,
                    retryNonce = reloadNonce,
                    onRetryMedia = {
                        mediaLoading = true
                        file = null
                        reloadNonce++
                    },
                    onPlayingChanged = {},
                    onMutedChanged = { muted = it },
                    onOpenFullscreen = {
                        if (onOpenMedia != null) onOpenMedia() else fullscreen = true
                    },
                    fullScreenControls = false,
                    soundtrackMediaId = soundtrackMediaId,
                    soundtrackOwnerKey = soundtrackPostId?.let { "home-post:$it:inline" },
                    soundtrackTitle = soundtrackTitle,
                    soundtrackArtist = soundtrackArtist,
                    soundtrackDurationMs = soundtrackDurationMs
                )
            }
        }
    } else {
        var bitmap by remember(file) { mutableStateOf<android.graphics.Bitmap?>(null) }
        LaunchedEffect(file) { bitmap = withContext(Dispatchers.IO) { runCatching { FynxBitmapSampling.decodeFileSampled(file!!, FynxBitmapSampling.FEED_MAX_DIMENSION) }.getOrNull() } }
        bitmap?.let { image ->
            Box(Modifier.fillMaxWidth().aspectRatio((image.width.toFloat() / image.height.toFloat()).coerceIn(0.62f, 1.9f)).clickable { when { onOpenMarketplace != null -> onOpenMarketplace(); onOpenMedia != null -> onOpenMedia(); else -> fullscreen = true } }) {
                Image(image.asImageBitmap(), "Post media", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (!soundtrackMediaId.isNullOrBlank() && !soundtrackPostId.isNullOrBlank()) {
                    MusicPostPlayer(soundtrackPostId, soundtrackMediaId, soundtrackTitle, soundtrackArtist, soundtrackDurationMs, playbackActive, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
    if (fullscreen && file != null) {
        Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (type.equals("video", ignoreCase = true)) {
                    FynxFeedTextureVideo(
                        file = file!!,
                        poster = videoPoster,
                        aspectRatio = videoAspectRatio,
                        durationMs = videoDurationMs,
                        playbackActive = true,
                        muted = muted,
                        retryNonce = reloadNonce,
                        onRetryMedia = {
                            mediaLoading = true
                            file = null
                            reloadNonce++
                        },
                        onPlayingChanged = {},
                        onMutedChanged = { muted = it },
                        onOpenFullscreen = null,
                        fullScreenControls = true,
                        soundtrackMediaId = soundtrackMediaId,
                        soundtrackOwnerKey = soundtrackPostId?.let { "home-post:$it:fullscreen" },
                        soundtrackTitle = soundtrackTitle,
                        soundtrackArtist = soundtrackArtist,
                        soundtrackDurationMs = soundtrackDurationMs
                    )
                } else {
                    var bitmap by remember(file) { mutableStateOf<android.graphics.Bitmap?>(null) }
                    LaunchedEffect(file) { bitmap = withContext(Dispatchers.IO) { runCatching { FynxBitmapSampling.decodeFileSampled(file!!, FynxBitmapSampling.FEED_MAX_DIMENSION) }.getOrNull() } }
                    bitmap?.let { Image(it.asImageBitmap(), "Full screen post media", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                IconButton(onClick = { fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) { Icon(Icons.Default.Close, "Close media viewer", tint = Color.White) }
            }
        }
    }
}

private fun relative(timestamp: Long): String { val minutes = TimeUnit.MILLISECONDS.toMinutes((System.currentTimeMillis() - timestamp).coerceAtLeast(0L)); return when { minutes < 1 -> "now"; minutes < 60 -> "${minutes}m"; minutes < 1440 -> "${minutes / 60}h"; else -> "${minutes / 1440}d" } }

@Composable
private fun MusicPostPlayer(postId: String, mediaId: String, title: String, artist: String, durationMs: Long, playbackActive: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ownerKey = remember(postId) { "home-post:$postId" }
    val latestPlaybackActive by rememberUpdatedState(playbackActive)
    var songDetailsOpen by remember(mediaId) { mutableStateOf(false) }
    var file by remember(mediaId) { mutableStateOf<File?>(null) }
    var loadingAudio by remember(mediaId) { mutableStateOf(false) }
    var audioLoadFailed by remember(mediaId) { mutableStateOf(false) }
    val playback = FynxCatalogueMusicPlayback.snapshot
    val isCurrentTrack = playback.trackKey == mediaId && playback.ownerKey == ownerKey
    val isPlaying = isCurrentTrack && playback.isPlaying
    val isPreparing = isCurrentTrack && playback.isPreparing

    // Only the post currently occupying the feed's active playback slot may own audio.
    // A stale/partially visible post can never pause another post's soundtrack.
    LaunchedEffect(playbackActive, ownerKey) {
        if (!playbackActive) FynxCatalogueMusicPlayback.pause(ownerKey)
    }
    DisposableEffect(ownerKey) {
        onDispose { FynxCatalogueMusicPlayback.pause(ownerKey) }
    }

    fun playOrPause() {
        if (!playbackActive || loadingAudio || isPreparing) return
        val cached = file
        if (cached != null) {
            FynxCatalogueMusicPlayback.toggle(context, mediaId, cached, ownerKey)
            return
        }
        scope.launch {
            loadingAudio = true
            audioLoadFailed = false
            val downloaded = withContext(Dispatchers.IO) {
                runCatching {
                    FynxMediaCache.getOrDownload(context, "/api/social/music/media/" + mediaId, "audio")
                }.getOrNull()
            }
            file = downloaded
            audioLoadFailed = downloaded == null
            loadingAudio = false
            if (latestPlaybackActive) downloaded?.let { FynxCatalogueMusicPlayback.toggle(context, mediaId, it, ownerKey) }
        }
    }

    Card(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.MusicNote, "Music", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Column(
                Modifier.weight(1f).padding(horizontal = 10.dp).clickable { songDetailsOpen = true }
            ) {
                Text(title.ifBlank { "Music" }, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(artist.ifBlank { "Unknown artist" }, style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary, maxLines = 1)
                Text("View song details", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (loadingAudio) Text("Loading preview…", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
                if (isPreparing) Text("Preparing audio…", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
                if (audioLoadFailed) Text("Preview unavailable — tap play to retry", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                if (isCurrentTrack && playback.error != null) Text("Could not play this track", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            Text(formatMusicDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary)
            IconButton(
                enabled = playbackActive && !loadingAudio && !isPreparing,
                onClick = { playOrPause() }
            ) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (loadingAudio) "Loading music" else if (isPlaying) "Pause music" else "Play music"
                )
            }
        }
    }
    if (songDetailsOpen) {
        FynxMusicSongDetailSurface(
            mediaId = mediaId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            onDismiss = { songDetailsOpen = false }
        )
    }
}

private fun formatMusicDuration(durationMs: Long): String {
    val seconds = (durationMs.coerceAtLeast(0L) / 1000L).toInt()
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun AudioPostPlayer(file: File) {
    val player = remember(file) {
        MediaPlayer().apply {
            setDataSource(file.absolutePath)
            prepare()
        }
    }
    var playing by remember(file) { mutableStateOf(false) }

    DisposableEffect(player) {
        player.setOnCompletionListener {
            playing = false
            runCatching { player.seekTo(0) }
        }
        onDispose {
            runCatching { player.release() }
        }
    }

    val durationSeconds = (player.duration / 1000).coerceAtLeast(0)

    Surface(
        modifier = Modifier
            .fillMaxWidth(0.82f)
            .widthIn(min = 220.dp, max = 340.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    runCatching {
                        if (player.isPlaying) {
                            player.pause()
                            playing = false
                        } else {
                            if (player.currentPosition >= player.duration) player.seekTo(0)
                            player.start()
                            playing = true
                        }
                    }
                },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (playing) "Pause voice note" else "Play voice note",
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.width(4.dp))

            val waveformHeights = listOf(12, 18, 24, 15, 28, 20, 32, 17, 25, 13, 22, 30, 18, 26, 15, 23, 12, 20)
            var playbackProgress by remember(file) { mutableFloatStateOf(0f) }
            val waveTransition = rememberInfiniteTransition(label = "voice_wave")
            val wavePhase by waveTransition.animateFloat(
                initialValue = 0f,
                targetValue = waveformHeights.size.toFloat(),
                animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
                label = "voice_wave_phase"
            )
            LaunchedEffect(playing, player) {
                while (playing) {
                    playbackProgress = if (player.duration > 0) {
                        (player.currentPosition.toFloat() / player.duration.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    delay(50L)
                }
                playbackProgress = if (player.duration > 0) {
                    (player.currentPosition.toFloat() / player.duration.toFloat()).coerceIn(0f, 1f)
                } else 0f
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                waveformHeights.forEachIndexed { index, baseHeight ->
                    val distance = kotlin.math.abs(index - wavePhase)
                    val pulse = if (playing) (kotlin.math.sin((index + wavePhase) * 0.72f) + 1f) * 0.18f else 0f
                    val height = (baseHeight * (0.82f + pulse)).coerceIn(7f, 34f)
                    val passed = index < playbackProgress * waveformHeights.size
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(height.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(
                                if (passed || (playing && distance < 0.9f))
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                            )
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
            ) {
                Text(
                    text = "${durationSeconds}s",
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}


@Composable
private fun HomeAuthorStatusDialog(statuses: List<FynxStatus>, onDismiss: () -> Unit) {
    if (statuses.isEmpty()) return
    var index by remember(statuses) { mutableIntStateOf(0) }
    val status = statuses[index.coerceIn(0, statuses.lastIndex)]
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(status.textStyle.backgroundColor))) {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(status.ownerDisplayName.ifBlank { status.ownerUsername }, style = MaterialTheme.typography.titleMedium, color = Color(status.textStyle.foregroundColor))
                Spacer(Modifier.height(16.dp))
                when (status.type) {
                    FynxStatusType.TEXT -> Text(status.text.orEmpty(), color = Color(status.textStyle.foregroundColor), style = MaterialTheme.typography.headlineSmall)
                    FynxStatusType.PHOTO -> status.contentUri?.let { FynxRemoteMedia(it, "image", Modifier.fillMaxWidth().heightIn(max = 560.dp)) }
                    FynxStatusType.VIDEO -> status.contentUri?.let { FynxRemoteMedia(it, "video", Modifier.fillMaxWidth().heightIn(max = 560.dp)) }
                    FynxStatusType.VOICE -> Text("Voice Status", color = Color(status.textStyle.foregroundColor))
                    FynxStatusType.MUSIC -> Text(status.musicTitle?.ifBlank { "Music Status" } ?: "Music Status", color = Color(status.textStyle.foregroundColor))
                }
                status.text?.takeIf { status.type != FynxStatusType.TEXT && it.isNotBlank() }?.let { Text(it, color = Color(status.textStyle.foregroundColor), modifier = Modifier.padding(top = 12.dp)) }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp)) { TextButton(onClick = onDismiss) { Text("Close") } }
            Row(Modifier.align(Alignment.CenterStart).padding(8.dp)) { IconButton(onClick = { if (index > 0) index-- }, enabled = index > 0) { Icon(Icons.Default.ArrowBack, "Previous Status") } }
            Row(Modifier.align(Alignment.CenterEnd).padding(8.dp)) { IconButton(onClick = { if (index < statuses.lastIndex) index++ }, enabled = index < statuses.lastIndex) { Icon(Icons.Default.ArrowForward, "Next Status") } }
        }
    }
}


@Composable
private fun FynxHomeMarketplaceCarousel(
    listings: List<FynxMarketplaceClient.Listing>,
    loadingMore: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onOpenListing: (String) -> Unit,
    onOpenMarketplace: () -> Unit
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = FynxDesign.LargeCardShape) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Marketplace", style = MaterialTheme.typography.titleMedium)
                    Text("Products real FYNX sellers have posted.", style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary)
                }
                TextButton(onClick = onOpenMarketplace, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("See all", style = MaterialTheme.typography.labelMedium) }
            }
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
                itemsIndexed(listings, key = { _, listing -> listing.id }) { index, listing ->
                    if (index >= listings.lastIndex - 3 && hasMore && !loadingMore) { LaunchedEffect(listings.size) { onLoadMore() } }
                    Card(
                        Modifier.width(164.dp).clickable { onOpenListing(listing.id) },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (listing.mediaIds.isNotEmpty()) {
                                FynxRemoteMedia(mediaUrl = FynxMarketplaceClient.mediaUrl(context, listing.mediaIds.first()), type = "auto", modifier = Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
                            } else {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Icon(Icons.Default.ShoppingBag, "Product", Modifier.size(34.dp), tint = MaterialTheme.colorScheme.primary) }
                            }
                            Column(Modifier.padding(horizontal = 9.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(listing.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                Text(listing.currency.uppercase() + " " + String.format(Locale.US, "%,.2f", listing.price), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                Text(listing.sellerDisplayName.ifBlank { "@" + listing.sellerUsername.removePrefix("@") }, style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1)
                            }
                        }
                    }
                }
                if (loadingMore) item { Box(Modifier.width(164.dp).height(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            }
        }
    }
}

@Composable
private fun HomePeopleRecommendationsCard(items: List<HomePeopleRecommendation>, onOpenProfile: (String) -> Unit, onSeeAll: () -> Unit, onLoadMore: () -> Unit, loadingMore: Boolean, onDismiss: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busyUsername by remember { mutableStateOf<String?>(null) }
    var followedUsers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var friendRequests by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionError by remember { mutableStateOf<String?>(null) }

    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = FynxDesign.LargeCardShape) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("People You May Know", style = MaterialTheme.typography.titleMedium)
                    Text("People connected to your existing FYNX network.", style = MaterialTheme.typography.bodySmall, color = FynxDesign.TextSecondary)
                }
                TextButton(onClick = onSeeAll, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("See all", style = MaterialTheme.typography.labelMedium) }
            }
            actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
                items(items, key = { it.username }) { person ->
                    if (items.indexOf(person) >= items.size - 4 && items.size >= 26 && loadingMore.not()) { LaunchedEffect(items.size) { onLoadMore() } }
                    val key = person.username.removePrefix("@").trim().lowercase()
                    val isFollowing = key in followedUsers
                    val requestSent = key in friendRequests
                    Column(Modifier.width(154.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(64.dp).clip(CircleShape).clickable { onOpenProfile(person.username) }) { FynxRemoteProfileAvatar(person.photoId, person.displayName, Modifier.fillMaxSize(), ownerUsername = person.username) }
                        Text(person.displayName, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.clickable { onOpenProfile(person.username) })
                        Text("@$key", style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1)
                        Text(person.reason.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = FynxDesign.TextSecondary, maxLines = 1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Button(enabled = busyUsername == null && !isFollowing, onClick = { busyUsername = key; actionError = null; scope.launch { FynxRemoteSocialClient.follow(context, person.username, true).onSuccess { followedUsers = followedUsers + key; busyUsername = null }.onFailure { actionError = it.message ?: "Could not follow this account." ; busyUsername = null } } }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 3.dp)) { Text(if (isFollowing) "Following" else "Follow", maxLines = 1) }
                            OutlinedButton(enabled = busyUsername == null && !requestSent, onClick = { busyUsername = key; actionError = null; scope.launch { FynxSocialClient.sendRequest(context, person.username).onSuccess { friendRequests = friendRequests + key; busyUsername = null }.onFailure { actionError = it.message ?: "Friend request could not be sent." ; busyUsername = null } } }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 3.dp)) { Text(if (requestSent) "Requested" else "Add friend", maxLines = 1) }
                        }
                        TextButton(enabled = busyUsername == null, onClick = { onDismiss(person.username) }, contentPadding = PaddingValues(horizontal = 2.dp)) { Text("Not now", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
    }
}