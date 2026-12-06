package com.fynx.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.ImageView
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the existing Home experience intact while providing a real, large social post composer. */
@Composable
fun FynxHomeSocialHubPanel(
    currentUsername: String,
    networkReady: Boolean? = null,
    initialCaption: String? = null,
    onCaptionConsumed: () -> Unit = {},
    cameraRequest: Int = 0,
    cameraInitialMode: CameraMode = CameraMode.PHOTO,
    onCameraRequestConsumed: () -> Unit = {},
    onOpenChats: () -> Unit = {},
    onOpenStories: () -> Unit = {},
    onOpenStatusOwner: (String) -> Unit = {},
    onCreateStatus: () -> Unit = {},
    onOpenStatusWithMedia: (Uri, String) -> Unit = { _, _ -> },
    onOpenProfile: () -> Unit = {},
    onOpenMarketplace: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenFindPeople: () -> Unit = {},
    onOpenAi: () -> Unit = {},
    onOpenAuthorProfile: (String) -> Unit = {},
    onOpenHashtag: (String) -> Unit = {},
    onOpenFastCamera: () -> Unit = {},
    initialPostId: String? = null,
    initialCommentId: String? = null,
    onInitialPostConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configuredPostVisibility = remember { FynxPreferencesStore.loadVisibility(context, "privacy_posts_visibility") }
    val postingAllowed = configuredPostVisibility != "Nobody"
    val defaultPostVisibility = if (configuredPostVisibility == "Everyone") FynxPostVisibility.PUBLIC else FynxPostVisibility.FRIENDS_ONLY
    var showComposer by remember { mutableStateOf(false) }
    var showCamera by remember { mutableStateOf(false) }
    var showFastCamera by remember { mutableStateOf(false) }
    var activeCameraInitialMode by remember { mutableStateOf(cameraInitialMode) }
    // Tracks whether the camera was opened from an existing composer.
    // Home's header camera starts a fresh camera session; the composer camera
    // returns to the existing draft when dismissed without capturing media.
    var cameraOpenedFromComposer by remember { mutableStateOf(false) }
    var showVoiceRecorder by remember { mutableStateOf(false) }
    var capturedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var capturedTypes by remember { mutableStateOf<List<String>>(emptyList()) }
    /** Maps attached media to its clean editable source and camera text/style metadata. */
    var cameraMediaEdits by remember { mutableStateOf<Map<String, FynxCameraMediaDraftEdit>>(emptyMap()) }
    var cameraEditingMediaUri by remember { mutableStateOf<Uri?>(null) }
    var selectedVisualIndex by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf(defaultPostVisibility) }
    var audience by remember { mutableStateOf(if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS) }
    var selectedAudienceIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var textBackground by remember { mutableStateOf<FynxPostTextBackground?>(null) }
    var postLocation by remember { mutableStateOf<String?>(null) }
    var locationLoading by remember { mutableStateOf(false) }
    var selectedCatalogueMusic by remember { mutableStateOf<FynxMusicCatalogueTrack?>(null) }
    var musicPlaying by remember { mutableStateOf(false) }
    var musicPreviewId by remember { mutableStateOf<Long?>(null) }
    var showMusicPicker by remember { mutableStateOf(false) }
    var musicSearch by remember { mutableStateOf("") }
    var musicCatalogue by remember { mutableStateOf<List<FynxMusicCatalogueTrack>>(emptyList()) }
    var musicLoading by remember { mutableStateOf(false) }
    var musicError by remember { mutableStateOf<String?>(null) }
    var musicRetryKey by remember { mutableIntStateOf(0) }
    var selectedFeelingActivity by remember { mutableStateOf<FynxFeelingActivityOption?>(null) }
    var showFeelingActivityPicker by remember { mutableStateOf(false) }
    var feelingActivitySearch by remember { mutableStateOf("") }
    var showPeoplePicker by remember { mutableStateOf(false) }
    var audienceFriends by remember { mutableStateOf<List<FynxFriend>>(emptyList()) }
    var audienceLoading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var posting by remember { mutableStateOf(false) }
    var publishDestination by remember { mutableStateOf("FEED") }
    var feedPublished by remember { mutableStateOf(false) }
    var statusPublished by remember { mutableStateOf(false) }
    var statusPublishId by remember { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var showComposerPreview by remember { mutableStateOf(false) }
    var aiCaptionBusy by remember { mutableStateOf(false) }
    var aiCaptionError by remember { mutableStateOf<String?>(null) }
    var aiCaptionSuggestion by remember { mutableStateOf<String?>(null) }
    var showDraftsDialog by remember { mutableStateOf(false) }
    var savedPostDrafts by remember { mutableStateOf<List<FynxLocalPostDraft>>(emptyList()) }
    var editingDraftId by remember { mutableStateOf<String?>(null) }
    var draftSaving by remember { mutableStateOf(false) }
    var draftNotice by remember { mutableStateOf<String?>(null) }
    var showPostLinkDialog by remember { mutableStateOf(false) }
    var postLinkInput by remember { mutableStateOf("") }
    var postLinkError by remember { mutableStateOf<String?>(null) }
    var showDisclosureInfo by remember { mutableStateOf(false) }
    var showCoverInfo by remember { mutableStateOf(false) }
    var showMorePostOptions by remember { mutableStateOf(false) }
    var networkLevel by remember { mutableStateOf(FynxNetworkQuality.current(context)) }
    var mentionQuery by remember { mutableStateOf<String?>(null) }
    var mentionSuggestions by remember { mutableStateOf<List<FynxSocialClient.User>>(emptyList()) }
    var mentionSuggestionsLoading by remember { mutableStateOf(false) }
    LaunchedEffect(text, showComposer) {
        mentionQuery = if (showComposer) Regex("(?:^|\\s)@([A-Za-z0-9_]{0,32})$").find(text)?.groupValues?.getOrNull(1) else null
    }
    LaunchedEffect(mentionQuery, showComposer) {
        val query = mentionQuery.orEmpty()
        mentionSuggestions = emptyList()
        if (!showComposer || query.length < 2) { mentionSuggestionsLoading = false; return@LaunchedEffect }
        mentionSuggestionsLoading = true
        delay(250L)
        FynxSocialClient.searchUsers(context, query).onSuccess { users ->
            if (mentionQuery == query) mentionSuggestions = users.take(8)
        }
        mentionSuggestionsLoading = false
    }

    val statusMediaCandidates = capturedUris.mapIndexedNotNull { index, uri ->
        capturedTypes.getOrNull(index)?.takeIf { it == "image" || it == "video" }?.let { uri to it }
    }
    val statusTargetValid = statusMediaCandidates.size <= 1 &&
        capturedTypes.none { it == "audio" } && text.length <= FYNX_STATUS_MAX_TEXT_LENGTH &&
        (text.isNotBlank() || statusMediaCandidates.isNotEmpty() || selectedCatalogueMusic != null)

    DisposableEffect(Unit) {
        val handler: (Long, String, String, Long) -> Unit = { mediaId, title, artist, durationMs ->
            if (!posting && mediaId > 0L) {
                // Legacy Home feed posts expose the media asset ID, not catalogue ID.
                // The current create-post contract accepts this exact media ID.
                // ID 0 is an explicit unknown sentinel and is never persisted as identity.
                selectedCatalogueMusic = FynxMusicCatalogueTrack(
                    id = 0L,
                    mediaId = mediaId,
                    title = title,
                    artist = artist,
                    durationMs = durationMs
                )
                musicPlaying = false
                musicPreviewId = null
                showMusicPicker = false
                showComposer = true
                notice = null
            }
        }
        FynxMusicSongNavigation.onUseTrack = handler
        onDispose {
            if (FynxMusicSongNavigation.onUseTrack === handler) {
                FynxMusicSongNavigation.onUseTrack = null
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) { networkLevel = FynxNetworkQuality.current(context); delay(5_000L) }
    }

    val gallery = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(FYNX_MAX_POST_MEDIA_ITEMS)
    ) { uris ->
        if (uris.isNotEmpty()) {
            // Preserve media already attached to this draft and append only what fits.
            val selected = uris.distinct().filterNot { it in capturedUris }
            val availableSlots = (FYNX_MAX_POST_MEDIA_ITEMS - capturedUris.size).coerceAtLeast(0)
            val accepted = selected.take(availableSlots)
            accepted.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            if (accepted.isNotEmpty()) {
                val nextUris = (capturedUris + accepted).take(FYNX_MAX_POST_MEDIA_ITEMS)
                capturedUris = nextUris
                capturedTypes = nextUris.map { uri -> FynxMultiMediaPostClient.mediaKind(context, uri) }
                selectedVisualIndex = nextUris.size - accepted.size
                showComposer = true
            }
            if (selected.size > accepted.size) {
                notice = if (availableSlots == 0) {
                    "A post can contain up to $FYNX_MAX_POST_MEDIA_ITEMS photos or videos. Remove an item before adding more."
                } else {
                    "A post can contain up to $FYNX_MAX_POST_MEDIA_ITEMS photos or videos. Added ${accepted.size}; ${selected.size - accepted.size} selected item(s) were not added."
                }
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true || permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            locationLoading = true
            scope.launch {
                FynxPostLocationClient.currentPlace(context).onSuccess { postLocation = it; notice = null }.onFailure { notice = it.message ?: "Could not determine your location." }
                locationLoading = false
            }
        } else notice = "Location permission was not granted."
    }

    LaunchedEffect(cameraRequest) {
        if (cameraRequest > 0) {
            activeCameraInitialMode = cameraInitialMode
            // Home camera is a fresh "Add description..." entry point.
            // Clear any abandoned composer state before opening it so a previous
            // draft/media selection can never leak into a new camera session.
            if (!posting) {
                capturedUris = emptyList()
                capturedTypes = emptyList()
                selectedVisualIndex = 0
                text = ""
                aiCaptionSuggestion = null
                aiCaptionError = null
                textBackground = null
                postLocation = null
                selectedCatalogueMusic = null
                musicPlaying = false
                selectedFeelingActivity = null
                feelingActivitySearch = ""
                showFeelingActivityPicker = false
                selectedAudienceIds = emptySet()
                audience = if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS
                visibility = defaultPostVisibility
                notice = null
            }
            cameraOpenedFromComposer = false
            // Every camera entry point opens this same CameraX surface. After
            // capture/edit, Next returns here to choose Status, Feed or Both.
            showComposer = false
            showFastCamera = false
            showCamera = true
            onCameraRequestConsumed()
        }
    }

    LaunchedEffect(showMusicPicker, musicSearch, musicRetryKey) {
        if (showMusicPicker) {
            musicLoading = true
            musicError = null
            kotlinx.coroutines.delay(300)
            if (!FynxBackendClient.hasAccessToken(context)) {
                musicCatalogue = emptyList()
                musicError = "Sign in to FYNX to browse published music."
            } else {
                FynxMusicCatalogueClient.listPublished(context, musicSearch)
                    .onSuccess { musicCatalogue = it; musicError = null }
                    .onFailure { error ->
                        musicCatalogue = emptyList()
                        musicError = error.message ?: "Music catalogue could not be loaded. Check your connection and retry."
                    }
            }
            musicLoading = false
        }
    }
    LaunchedEffect(showMusicPicker) {
        if (!showMusicPicker) musicPreviewId = null
    }

    LaunchedEffect(showPeoplePicker) {
        if (showPeoplePicker) {
            audienceLoading = true
            notice = null
            val result = withTimeoutOrNull(10_000L) {
                FynxPostAudienceClient.friends(context)
            }
            if (result == null) {
                notice = "People could not be loaded right now. Please try again."
            } else {
                result.onSuccess {
                    audienceFriends = it
                }.onFailure {
                    notice = it.message ?: "Could not load your friends."
                }
            }
            audienceLoading = false
        }
    }

    if (showMusicPicker) {
        FynxMusicPickerSurface(
            tracks = musicCatalogue,
            search = musicSearch,
            loading = musicLoading,
            error = musicError,
            previewingTrackId = musicPreviewId,
            onSearchChange = { musicSearch = it },
            onPreview = { musicPreviewId = it.id },
            onStopPreview = { musicPreviewId = null },
            onSelect = { track ->
                selectedCatalogueMusic = track
                musicPlaying = false
                musicPreviewId = null
                showMusicPicker = false
                musicSearch = ""
                musicError = null
                notice = null
            },
            onRetry = { musicRetryKey++ },
            onDismiss = {
                if (!posting) {
                    showMusicPicker = false
                    musicSearch = ""
                    musicPreviewId = null
                }
            }
        )
    }

    if (showFeelingActivityPicker) {
        val filteredOptions = FynxFeelingActivityLibrary.options.filter {
            feelingActivitySearch.isBlank() ||
                it.label.contains(feelingActivitySearch.trim(), ignoreCase = true) ||
                it.type.contains(feelingActivitySearch.trim(), ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = {
                showFeelingActivityPicker = false
                feelingActivitySearch = ""
            },
            title = { Text("Feeling / Activity") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = feelingActivitySearch,
                        onValueChange = { feelingActivitySearch = it.take(50) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Search") },
                        placeholder = { Text("Find a feeling or activity") }
                    )
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        filteredOptions.forEach { option ->
                            TextButton(
                                onClick = {
                                    selectedFeelingActivity = option
                                    showFeelingActivityPicker = false
                                    feelingActivitySearch = ""
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(option.icon, style = MaterialTheme.typography.titleMedium)
                                    Column(Modifier.weight(1f)) {
                                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            if (option.type == "FEELING") "Feeling" else "Activity",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        if (filteredOptions.isEmpty()) {
                            Text("No matching feeling or activity.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    selectedFeelingActivity = null
                    showFeelingActivityPicker = false
                    feelingActivitySearch = ""
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFeelingActivityPicker = false
                    feelingActivitySearch = ""
                }) { Text("Cancel") }
            }
        )
    }

    selectedFeelingActivity?.let { option ->
        if (showComposer) {
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(option.icon, style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(
                            if (option.type == "FEELING") "Feeling ${option.label}" else "Activity: ${option.label}",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "Attached to this post",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { selectedFeelingActivity = null }, enabled = !posting) {
                        Icon(Icons.Default.Close, "Remove feeling or activity")
                    }
                }
            }
        }
    }

    LaunchedEffect(initialCaption) {
        if (!initialCaption.isNullOrBlank()) { text = initialCaption.trim().take(4000); capturedUris = emptyList(); capturedTypes = emptyList(); cameraMediaEdits = emptyMap(); cameraEditingMediaUri = null; selectedVisualIndex = 0; notice = null; showComposer = true; onCaptionConsumed() }
    }


    fun recomputeTypes(nextUris: List<Uri> = capturedUris) {
        // Use the same MIME/extension resolver as the real upload client.
        // Camera and voice captures are file:// URIs, where ContentResolver.getType()
        // may be null; falling back to "image" would make a captured video/audio
        // appear as the wrong media type in the composer.
        capturedTypes = nextUris.map { FynxMultiMediaPostClient.mediaKind(context, it) }
        val visualCount = capturedTypes.count { it == "image" || it == "video" }
        selectedVisualIndex = selectedVisualIndex.coerceIn(0, (visualCount - 1).coerceAtLeast(0))
    }

    fun cleanupTransientCameraEditSources(edits: Map<String, FynxCameraMediaDraftEdit> = cameraMediaEdits) {
        val cachePrefix = runCatching { context.cacheDir.canonicalPath + java.io.File.separator }.getOrNull() ?: return
        edits.values.forEach { edit ->
            val path = edit.sourceUri.path ?: return@forEach
            val canonical = runCatching { java.io.File(path).canonicalPath }.getOrNull() ?: return@forEach
            if (canonical.startsWith(cachePrefix)) runCatching { java.io.File(canonical).delete() }
        }
    }

    fun removeCapturedUri(uri: Uri) {
        if (posting) return
        cleanupTransientCameraEditSources(cameraMediaEdits.filterKeys { it == uri.toString() })
        capturedUris = capturedUris.filterNot { it == uri }
        cameraMediaEdits = cameraMediaEdits - uri.toString()
        recomputeTypes()
    }

    fun clearComposer() {
        if (!posting) {
            cleanupTransientCameraEditSources()
            showComposer = false
            showComposerPreview = false
            capturedUris = emptyList()
            capturedTypes = emptyList()
            cameraMediaEdits = emptyMap()
            cameraEditingMediaUri = null
            selectedVisualIndex = 0
            text = ""
                aiCaptionSuggestion = null
                aiCaptionError = null
            textBackground = null
            postLocation = null
            selectedCatalogueMusic = null
            musicPlaying = false
            selectedFeelingActivity = null
            feelingActivitySearch = ""
            showFeelingActivityPicker = false
            selectedAudienceIds = emptySet()
            audience = if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS
            visibility = defaultPostVisibility
            notice = null
            editingDraftId = null
            publishDestination = "FEED"
            feedPublished = false
            statusPublished = false
            statusPublishId = java.util.UUID.randomUUID().toString()
        }
    }

    fun finishComposerAfterSuccess() {
        cleanupTransientCameraEditSources()
        showComposer = false
        showComposerPreview = false
        capturedUris = emptyList()
        capturedTypes = emptyList()
        cameraMediaEdits = emptyMap()
        cameraEditingMediaUri = null
        selectedVisualIndex = 0
        text = ""
                aiCaptionSuggestion = null
                aiCaptionError = null
        textBackground = null
        postLocation = null
        selectedCatalogueMusic = null
        musicPlaying = false
        selectedFeelingActivity = null
        feelingActivitySearch = ""
        showFeelingActivityPicker = false
        selectedAudienceIds = emptySet()
        audience = if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS
        visibility = defaultPostVisibility
        notice = null
        editingDraftId = null
        publishDestination = "FEED"
        feedPublished = false
        statusPublished = false
        statusPublishId = java.util.UUID.randomUUID().toString()
    }

    fun restoreSavedPostDraft(draft: FynxLocalPostDraft) {
        cleanupTransientCameraEditSources()
        text = draft.caption
        visibility = runCatching { FynxPostVisibility.valueOf(draft.visibility) }.getOrDefault(FynxPostVisibility.FRIENDS_ONLY)
        audience = runCatching { FynxPostAudience.valueOf(draft.audience) }.getOrDefault(FynxPostAudience.FRIENDS)
        selectedAudienceIds = draft.selectedAudienceIds.toSet()
        postLocation = draft.location
        textBackground = FynxPostTextBackground.entries.firstOrNull { it.key == draft.textBackgroundKey }
        capturedUris = draft.mediaPaths.map { Uri.fromFile(java.io.File(it)) }
        capturedTypes = draft.mediaTypes
        cameraMediaEdits = draft.mediaPaths.mapIndexedNotNull { index, finalPath ->
            val sourcePath = draft.mediaEditSourcePaths.getOrNull(index) ?: return@mapIndexedNotNull null
            val editJson = draft.mediaEditStates.getOrNull(index) ?: return@mapIndexedNotNull null
            val mediaUri = Uri.fromFile(java.io.File(finalPath))
            val edit = decodeFynxCameraMediaDraftEdit(Uri.fromFile(java.io.File(sourcePath)), editJson)
                ?: return@mapIndexedNotNull null
            mediaUri.toString() to edit
        }.toMap()
        cameraEditingMediaUri = null
        selectedVisualIndex = 0
        selectedCatalogueMusic = if (draft.musicId != null && draft.musicMediaId != null) {
            FynxMusicCatalogueTrack(
                id = draft.musicId,
                mediaId = draft.musicMediaId,
                title = draft.musicTitle.orEmpty(),
                artist = draft.musicArtist.orEmpty(),
                durationMs = draft.musicDurationMs
            )
        } else null
        selectedFeelingActivity = null
        publishDestination = draft.publishDestination
        feedPublished = draft.feedPublished
        statusPublished = draft.statusPublished
        statusPublishId = draft.statusPublishId ?: java.util.UUID.randomUUID().toString()
        editingDraftId = draft.id
        notice = null
        showComposer = true
        showDraftsDialog = false
    }

    fun saveCurrentPostDraft() {
        if (posting || draftSaving) return
        val media = capturedUris.mapIndexed { index, uri ->
            uri to capturedTypes.getOrElse(index) { FynxMultiMediaPostClient.mediaKind(context, uri) }
        }
        draftSaving = true
        draftNotice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                FynxLocalPostDraftStore.save(
                    context = context,
                    existingId = editingDraftId,
                    caption = text,
                    visibility = visibility,
                    audience = audience,
                    selectedAudienceIds = selectedAudienceIds,
                    location = postLocation,
                    textBackground = textBackground,
                    media = media,
                    music = selectedCatalogueMusic,
                    mediaEdits = cameraMediaEdits,
                    publishDestination = publishDestination,
                    feedPublished = feedPublished,
                    statusPublished = statusPublished,
                    statusPublishId = statusPublishId
                )
            }
            result.onSuccess { draft ->
                editingDraftId = draft.id
                savedPostDrafts = FynxLocalPostDraftStore.list(context)
                draftNotice = "Draft saved on this device."
            }.onFailure { failure ->
                draftNotice = failure.message ?: "Draft could not be saved."
            }
            draftSaving = false
        }
    }

    fun requestComposerLocation() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            locationLoading = true
            scope.launch {
                FynxPostLocationClient.currentPlace(context)
                    .onSuccess { postLocation = it; notice = null }
                    .onFailure { notice = it.message ?: "Could not determine your location." }
                locationLoading = false
            }
        } else {
            locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    fun sharePostCaption() {
        val payload = text.trim().ifBlank {
            if (capturedUris.isNotEmpty()) "A photo or video from FYNX." else ""
        }
        if (payload.isBlank()) {
            notice = "Add a caption before sharing."
            return
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "FYNX post")
            putExtra(Intent.EXTRA_TEXT, payload)
        }
        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share to")) }
            .onFailure { notice = "No sharing app is available." }
    }

    Box(Modifier.fillMaxSize()) {
        HomePanel(
            currentUsername = currentUsername,
            networkReady = networkReady,
            initialPostId = initialPostId,
            initialCommentId = initialCommentId,
            onInitialPostConsumed = onInitialPostConsumed,
            onOpenChats = onOpenChats,
            onOpenStories = onOpenStories,
            onOpenStatusOwner = onOpenStatusOwner,
            onCreateStatus = onCreateStatus,
            onOpenProfile = onOpenProfile,
            onOpenMarketplace = onOpenMarketplace,
            onOpenNotifications = onOpenNotifications,
            onOpenFindPeople = onOpenFindPeople,
            onOpenAi = onOpenAi,
            onOpenCamera = {
                activeCameraInitialMode = CameraMode.PHOTO
                if (!posting) {
                    cleanupTransientCameraEditSources()
                    capturedUris = emptyList()
                    capturedTypes = emptyList()
                    cameraMediaEdits = emptyMap()
                    cameraEditingMediaUri = null
                    selectedVisualIndex = 0
                    text = ""
                aiCaptionSuggestion = null
                aiCaptionError = null
                    textBackground = null
                    postLocation = null
                    selectedCatalogueMusic = null
                    musicPlaying = false
                    selectedFeelingActivity = null
                    showFeelingActivityPicker = false
                    selectedAudienceIds = emptySet()
                    audience = if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS
                    visibility = defaultPostVisibility
                    notice = null
                }
                cameraOpenedFromComposer = false
                showComposer = false
                showCamera = true
            },
            onCreatePost = { showComposer = true; notice = null },
            onOpenFastCamera = {
                activeCameraInitialMode = CameraMode.PHOTO
                if (!posting) {
                    cleanupTransientCameraEditSources()
                    capturedUris = emptyList()
                    capturedTypes = emptyList()
                    cameraMediaEdits = emptyMap()
                    cameraEditingMediaUri = null
                    selectedVisualIndex = 0
                    text = ""
                aiCaptionSuggestion = null
                aiCaptionError = null
                    textBackground = null
                    postLocation = null
                    selectedCatalogueMusic = null
                    musicPlaying = false
                    selectedFeelingActivity = null
                    showFeelingActivityPicker = false
                    selectedAudienceIds = emptySet()
                    audience = if (configuredPostVisibility == "Everyone") FynxPostAudience.EVERYONE else FynxPostAudience.FRIENDS
                    visibility = defaultPostVisibility
                    notice = null
                }
                cameraOpenedFromComposer = false
                showComposer = false
                showFastCamera = true
            },
            onOpenAuthorProfile = onOpenAuthorProfile,
            onOpenHashtag = onOpenHashtag
        )
    }

    if (showComposer) {
        Dialog(
            onDismissRequest = { clearComposer() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = !posting, dismissOnClickOutside = !posting)
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                // Dialog windows draw edge-to-edge on API 35; reserve a visible footer gap even when
                // the platform reports a zero navigation inset for the dialog decor.
                Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 64.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { clearComposer() }, enabled = !posting) {
                            Icon(Icons.Default.ArrowBack, "Back")
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text("New post", style = MaterialTheme.typography.titleLarge)
                        }
                        // Balance the back affordance so the title remains truly centred.
                        Spacer(Modifier.width(48.dp))
                    }

                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!postingAllowed) Text("Posting is disabled by your Posts privacy setting.", color = MaterialTheme.colorScheme.error)

                        val composerVisualItems = capturedUris.mapIndexedNotNull { index, uri ->
                            capturedTypes.getOrNull(index)?.takeIf { it == "image" || it == "video" }?.let { type -> Triple(index, uri, type) }
                        }
                        val selectedComposerVisual = composerVisualItems.getOrNull(
                            selectedVisualIndex.coerceIn(0, (composerVisualItems.size - 1).coerceAtLeast(0))
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Post caption", style = MaterialTheme.typography.labelLarge)
                            val canImproveCaption = !posting && postingAllowed &&
                                !aiCaptionBusy && text.isNotBlank() &&
                                networkLevel != FynxNetworkQuality.Level.OFFLINE
                            Surface(
                                modifier = Modifier.clickable(enabled = canImproveCaption) {
                                    val requestedCaption = text.trim()
                                    if (requestedCaption.isNotBlank()) {
                                        aiCaptionBusy = true
                                        aiCaptionError = null
                                        aiCaptionSuggestion = null
                                        scope.launch {
                                            AiAssistantClient.improvePostCaption(context, requestedCaption)
                                                .onSuccess { suggestion ->
                                                    if (text.trim() == requestedCaption) {
                                                        aiCaptionSuggestion = suggestion.trim().take(4000)
                                                    } else {
                                                        aiCaptionError = "Your caption changed while FYNX AI was preparing it. Please try again."
                                                    }
                                                }
                                                .onFailure { failure ->
                                                    aiCaptionError = failure.message?.takeIf { it.isNotBlank() }
                                                        ?: "FYNX AI could not improve this caption. Please try again."
                                                }
                                            aiCaptionBusy = false
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                color = if (canImproveCaption) Color(0xFFEAF3FF) else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (aiCaptionBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Default.AutoAwesome, null, tint = if (canImproveCaption) Color(0xFF007FFF) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                    Text(if (aiCaptionBusy) "Improving…" else "Improve with AI", style = MaterialTheme.typography.labelLarge, color = if (canImproveCaption) Color(0xFF0069D9) else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        aiCaptionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                        BasicTextField(
                            value = text,
                            onValueChange = { value ->
                                if (value != text) { aiCaptionSuggestion = null; aiCaptionError = null }
                                text = value.take(4000)
                                if (text.isBlank()) textBackground = null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 190.dp, max = 420.dp)
                                .padding(top = 4.dp)
                                .background(
                                    color = textBackground?.let { Color(it.color) } ?: MaterialTheme.colorScheme.background,
                                    shape = RoundedCornerShape(0.dp)
                                )
                                .padding(horizontal = if (textBackground != null) 18.dp else 0.dp, vertical = 14.dp),
                            enabled = !posting && postingAllowed,
                            textStyle = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 18.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                lineHeight = 26.sp,
                                color = textBackground?.let { Color(it.foregroundColor) } ?: MaterialTheme.colorScheme.onBackground,
                                textAlign = if (textBackground != null) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start
                            ),
                            decorationBox = { innerTextField ->
                                Box(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    if (text.isEmpty()) {
                                        Text(
                                            "Add description...",
                                            style = MaterialTheme.typography.titleLarge.copy(
                                                fontSize = 18.sp,
                                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                                lineHeight = 26.sp
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                        selectedComposerVisual?.let { media ->
                            Box(
                                Modifier.width(136.dp).height(190.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(enabled = !posting) { showComposerPreview = true }
                            ) {
                                if (media.third == "video") {
                                    AndroidView(
                                        factory = { VideoView(it).apply { setVideoURI(media.second); setOnPreparedListener { player -> player.isLooping = true; start() } } },
                                        update = { view ->
                                            if (view.tag != media.second.toString()) {
                                                view.tag = media.second.toString()
                                                view.setVideoURI(media.second)
                                                view.start()
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    AndroidView(
                                        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
                                        update = { view -> view.setImageURI(media.second) },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Surface(
                                    Modifier.align(Alignment.TopStart).padding(8.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFF25364A).copy(alpha = 0.48f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
                                ) {
                                    Text("Preview", Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
                                }
                                Surface(
                                    onClick = { showCoverInfo = true },
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(7.dp),
                                    shape = RoundedCornerShape(9.dp),
                                    color = Color(0xFF25364A).copy(alpha = 0.48f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                                ) {
                                    Text(
                                        "Edit cover",
                                        Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelLarge,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                        }
                        }
                        mentionQuery?.takeIf { it.length >= 2 }?.let { query ->
                            if (mentionSuggestionsLoading) Text("Finding FYNX accounts…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else if (mentionSuggestions.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Mention a real account", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                mentionSuggestions.forEach { user ->
                                    Surface(modifier = Modifier.fillMaxWidth().clickable(enabled = !posting) {
                                        val start = text.lastIndexOf('@')
                                        if (start >= 0) text = text.substring(0, start) + "@" + user.username.removePrefix("@") + " "
                                        mentionQuery = null
                                        mentionSuggestions = emptyList()
                                    }, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)) {
                                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(user.displayName.ifBlank { user.username }, style = MaterialTheme.typography.labelLarge)
                                                Text("@${user.username.removePrefix("@")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text("Mention", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            } else Text("No matching FYNX accounts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val activeHashtagQuery = Regex("(?:^|\\s)#([A-Za-z0-9_]{0,30})$").find(text)?.groupValues?.getOrNull(1)
                        if (activeHashtagQuery != null) {
                            val suggestions = listOf("fynx","fashion","food","business","technology","music","travel","photography","community","creators").filter { it.startsWith(activeHashtagQuery, ignoreCase = true) }.take(6)
                            if (suggestions.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Hashtag suggestions", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    suggestions.forEach { tag -> AssistChip(onClick = {
                                        val start = text.lastIndexOf('#')
                                        if (start >= 0) text = text.substring(0, start) + "#$tag "
                                    }, label = { Text("#$tag") }, enabled = !posting) }
                                }
                            }
                        }

                        aiCaptionSuggestion?.takeIf { it.isNotBlank() }?.let { suggestion ->
                            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF3FF))) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF007FFF), modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("FYNX AI suggestion", style = MaterialTheme.typography.titleSmall, color = Color(0xFF1C2434))
                                    }
                                    Text(suggestion, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF1C2434))
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = { aiCaptionSuggestion = null }) { Text("Keep my caption") }
                                        Button(onClick = { text = suggestion.take(4000); aiCaptionSuggestion = null; aiCaptionError = null }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF))) { Text("Use caption") }
                                    }
                                }
                            }
                        }
                        selectedComposerVisual?.let { media ->
                            TextButton(
                                onClick = {
                                    cameraEditingMediaUri = media.second
                                    cameraOpenedFromComposer = true
                                    showComposerPreview = false
                                    showComposer = false
                                    showCamera = true
                                },
                                enabled = !posting && !draftSaving,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (cameraMediaEdits.containsKey(media.second.toString())) "Edit text on media" else "Add text to media")
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AssistChip(
                                onClick = { text = (text.trimEnd() + if (text.isBlank()) "# " else " # ").take(4000) },
                                enabled = !posting && postingAllowed,
                                label = { Text("# Hashtags") }
                            )
                            AssistChip(
                                onClick = { text = (text.trimEnd() + if (text.isBlank()) "@ " else " @ ").take(4000) },
                                enabled = !posting && postingAllowed,
                                label = { Text("@ Mention") }
                            )
                        }                        
                        selectedCatalogueMusic?.let { music ->
                            Card(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Default.MusicNote, contentDescription = "Selected FYNX music", tint = MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f)) {
                                        Text(music.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                        Text(music.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    FynxRemoteAudio(
                                        mediaUrl = "/api/social/music/media/" + music.mediaId,
                                        modifier = Modifier.width(112.dp),
                                        maxDurationMs = music.durationMs.coerceAtLeast(1_000L)
                                    )
                                    IconButton(onClick = { selectedCatalogueMusic = null; musicPlaying = false }, enabled = !posting) {
                                        Icon(Icons.Default.Close, "Remove music")
                                    }
                                }
                            }
                        }




                        if (capturedUris.isNotEmpty()) {
                            val audioCount = capturedTypes.count { it == "audio" }
                            val visualItems = composerVisualItems

                            Column(
                                Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (visualItems.size > 1) {
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        visualItems.forEachIndexed { visualIndex, (_, uri, type) ->
                                            Box(Modifier.size(72.dp).clickable(enabled = !posting) { selectedVisualIndex = visualIndex }) {
                                                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))) {
                                                    if (type == "video") {
                                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                            Icon(Icons.Default.VideoLibrary, "Video " + (visualIndex + 1), modifier = Modifier.size(28.dp))
                                                        }
                                                    } else {
                                                        AndroidView(
                                                            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
                                                            update = { view -> view.setImageURI(uri) },
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    }
                                                }
                                                IconButton(onClick = { removeCapturedUri(uri) }, enabled = !posting, modifier = Modifier.align(Alignment.TopEnd).size(44.dp)) {
                                                    Icon(Icons.Default.Close, "Remove media")
                                                }
                                            }
                                        }
                                    }
                                } else if (visualItems.size == 1) {
                                    TextButton(onClick = { removeCapturedUri(visualItems.first().second) }, enabled = !posting) {
                                        Icon(Icons.Default.Close, null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Remove photo/video")
                                    }
                                }
                                Text(
                                    capturedUris.size.toString() + " item" + (if (capturedUris.size == 1) "" else "s") + " ready" +
                                        (if (audioCount > 0) " • " + audioCount + " audio" else ""),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF3FF)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF007FFF).copy(alpha = 0.24f))
                        ) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Publish to", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1C2434))
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = publishDestination == "FEED", onClick = { publishDestination = "FEED" }, enabled = !posting && !feedPublished && !statusPublished, label = { Text("Home Feed") })
                                    FilterChip(selected = publishDestination == "STATUS", onClick = { publishDestination = "STATUS" }, enabled = !posting && !feedPublished && !statusPublished, label = { Text("Status") })
                                    FilterChip(selected = publishDestination == "BOTH", onClick = { publishDestination = "BOTH" }, enabled = !posting && !feedPublished && !statusPublished, label = { Text("Both") })
                                }
                                Text(
                                    when {
                                        publishDestination != "FEED" && statusMediaCandidates.size > 1 -> "Status supports one photo or video at a time. Remove extra media to share to Status."
                                        publishDestination != "FEED" && capturedTypes.any { it == "audio" } -> "Voice attachments are not available in this photo/video Status share."
                                        publishDestination != "FEED" && text.length > FYNX_STATUS_MAX_TEXT_LENGTH -> "Status captions are limited to 700 characters. Shorten the caption to continue."
                                        feedPublished && publishDestination == "BOTH" -> "Home Feed is published. Complete the Status share to finish this post."
                                        statusPublished && publishDestination == "BOTH" -> "Status is published. Complete the Home Feed post to finish."
                                        publishDestination == "BOTH" -> "The same edited media and caption will be shared to both destinations."
                                        publishDestination == "STATUS" -> "Share this update to your 24-hour Status story."
                                        else -> "Publish this update to your Home Feed."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (publishDestination != "FEED" && !statusTargetValid) MaterialTheme.colorScheme.error else Color(0xFF475569)
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f))

                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !posting) { showDisclosureInfo = true }.padding(vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Campaign, contentDescription = null, modifier = Modifier.size(25.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Content disclosure and ads", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                Text("Paid partnership labeling is not supported yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !posting && !locationLoading) { requestComposerLocation() }.padding(vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(25.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Location", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                Text(
                                    when {
                                        locationLoading -> "Getting your location…"
                                        postLocation != null -> postLocation.orEmpty()
                                        else -> "Add a location to this post"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            if (postLocation != null && !locationLoading) {
                                TextButton(onClick = { postLocation = null }, enabled = !posting) { Text("Remove") }
                            } else {
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (postLocation != null) {
                            Row(Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 8.dp)) {
                                AssistChip(
                                    onClick = { postLocation = null },
                                    enabled = !posting,
                                    label = { Text(postLocation.orEmpty(), maxLines = 1) },
                                    trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove location", modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !posting) { showPeoplePicker = true }.padding(vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(25.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (audience == FynxPostAudience.EVERYONE) "Everyone can view this post" else "Who can view this post",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                                )
                                Text(audience.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }


                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !posting) { sharePostCaption() }.padding(vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(25.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Share to", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                Text("Share your caption with another app", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        
                        if (networkLevel == FynxNetworkQuality.Level.OFFLINE) Text("You are offline. Reconnect before publishing this post.", color = MaterialTheme.colorScheme.error)
                        notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    // Keep the two frequently needed composer actions fixed above the publish bar.
                    // A long media/caption form must never hide Add link or More options below the fold.
                    Row(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { postLinkInput = ""; showPostLinkDialog = true },
                            enabled = !posting,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add link")
                        }
                        OutlinedButton(
                            onClick = { showMorePostOptions = true },
                            enabled = !posting,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .semantics(mergeDescendants = true) { contentDescription = "More options" }
                                .testTag("camera-post-more-options-row"),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Icon(Icons.Default.MoreHoriz, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("More options")
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .imePadding()
                            // Keep both button hit targets clear of Android gesture navigation.
                            .padding(bottom = 32.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                savedPostDrafts = FynxLocalPostDraftStore.list(context)
                                draftNotice = null
                                showDraftsDialog = true
                            },
                            enabled = !posting,
                            modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF292B31),
                                contentColor = Color.White
                            )
                        ) { Text("▣  Drafts", style = MaterialTheme.typography.titleMedium) }
                        Button(
                            enabled = !posting && networkLevel != FynxNetworkQuality.Level.OFFLINE &&
                                (((publishDestination == "STATUS" || publishDestination == "BOTH") && statusTargetValid) || (publishDestination == "FEED" && postingAllowed)) &&
                                (publishDestination == "STATUS" || publishDestination == "BOTH" || audience != FynxPostAudience.SELECTED || selectedAudienceIds.isNotEmpty()) &&
                                (text.isNotBlank() || capturedUris.isNotEmpty() || selectedCatalogueMusic != null),
                            onClick = {
                                if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.OFFLINE) {
                                    notice = "You are offline. Reconnect before publishing this post."
                                    return@Button
                                }
                                val needsFeed = publishDestination == "FEED" || publishDestination == "BOTH"
                                val needsStatus = publishDestination == "STATUS" || publishDestination == "BOTH"
                                posting = true
                                notice = null
                                scope.launch {
                                    val failures = mutableListOf<String>()
                                    if (needsFeed && !feedPublished) {
                                        val feedResult = withContext(Dispatchers.IO) {
                                            FynxMultiMediaPostClient.createPost(context, text, visibility, capturedUris, selectedAudienceIds.toList(), textBackground, postLocation, null, selectedCatalogueMusic, selectedFeelingActivity)
                                        }
                                        feedResult.onSuccess { feedPublished = true }
                                            .onFailure { failures += "Home Feed: " + (it.message ?: "Post could not be published.") }
                                    }
                                    if (needsStatus && !statusPublished) {
                                        val selectedStatusMedia = statusMediaCandidates.firstOrNull()
                                        val statusAudience = when (audience.name) {
                                            "EVERYONE" -> FynxStatusAudience.EVERYONE
                                            "ONLY_ME" -> FynxStatusAudience.ONLY_ME
                                            else -> FynxStatusAudience.FRIENDS
                                        }
                                        val statusResult = withContext(Dispatchers.IO) {
                                            FynxSharedStatusPublisher.publish(
                                                context = context,
                                                username = currentUsername,
                                                statusId = statusPublishId,
                                                caption = text,
                                                mediaUri = selectedStatusMedia?.first,
                                                mediaType = selectedStatusMedia?.second,
                                                audience = statusAudience,
                                                music = selectedCatalogueMusic
                                            )
                                        }
                                        statusResult.onSuccess { statusPublished = true }
                                            .onFailure { failures += "Status: " + (it.message ?: "Status could not be published.") }
                                    }
                                    if (failures.isEmpty()) {
                                        editingDraftId?.let { savedId ->
                                            withContext(Dispatchers.IO) { runCatching { FynxLocalPostDraftStore.delete(context, savedId) } }
                                        }
                                        finishComposerAfterSuccess()
                                    } else {
                                        notice = when {
                                            needsFeed && needsStatus && feedPublished && !statusPublished ->
                                                "Home Feed published successfully. Status still needs attention. " + failures.joinToString(" ")
                                            needsFeed && needsStatus && statusPublished && !feedPublished ->
                                                "Status published successfully. Home Feed still needs attention. " + failures.joinToString(" ")
                                            else -> failures.joinToString(" ")
                                        }
                                        posting = false
                                        if (feedPublished || statusPublished) saveCurrentPostDraft()
                                    }
                                    posting = false
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF007FFF), contentColor = Color.White)
                        ) {
                            Text(
                                when {
                                    posting -> "Publishing…"
                                    publishDestination == "BOTH" && feedPublished -> "Finish Status"
                                    publishDestination == "BOTH" && statusPublished -> "Finish Feed"
                                    publishDestination == "STATUS" -> "Share to Status"
                                    publishDestination == "BOTH" -> "Publish to both"
                                    else -> "Post"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }
        }
    }


    if (showPostLinkDialog) {
        AlertDialog(
            onDismissRequest = { showPostLinkDialog = false },
            title = { Text("Add link") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add a web address to your caption. It will be published as text in the post description.")
                    OutlinedTextField(
                        value = postLinkInput,
                        onValueChange = { postLinkInput = it.take(500); postLinkError = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Website URL") },
                        placeholder = { Text("https://example.com") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrect = false
                        ),
                        isError = postLinkError != null
                    )
                    postLinkError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val candidate = postLinkInput.trim()
                    val parsed = runCatching { Uri.parse(candidate) }.getOrNull()
                    if (parsed == null || parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()) {
                        postLinkError = "Enter a valid http or https web address."
                    } else {
                        val updated = (text.trimEnd() + if (text.isBlank()) candidate else "\n" + candidate)
                        if (updated.length > 4000) {
                            postLinkError = "The caption and link exceed the 4,000 character limit."
                        } else {
                            text = updated
                            showPostLinkDialog = false
                            postLinkInput = ""
                            postLinkError = null
                        }
                    }
                }, enabled = !posting) { Text("Add to caption") }
            },
            dismissButton = { TextButton(onClick = { showPostLinkDialog = false }) { Text("Cancel") } }
        )
    }

    if (showDisclosureInfo) {
        AlertDialog(
            onDismissRequest = { showDisclosureInfo = false },
            title = { Text("Content disclosure and ads") },
            text = {
                Text("The current FYNX publishing model does not yet support paid-partnership or branded-content disclosure fields. This post will not be marked as sponsored. Do not use this post flow to label a paid promotion until that publishing support is added.")
            },
            confirmButton = { Button(onClick = { showDisclosureInfo = false }) { Text("Got it") } }
        )
    }

    if (showCoverInfo) {
        AlertDialog(
            onDismissRequest = { showCoverInfo = false },
            title = { Text("Edit cover") },
            text = {
                Text("FYNX currently publishes the selected photo or video using its generated media preview. A custom video-cover field is not supported by the current publishing API, so the cover cannot be changed here yet.")
            },
            confirmButton = { Button(onClick = { showCoverInfo = false }) { Text("OK") } }
        )
    }

    if (showMorePostOptions) {
        AlertDialog(
            onDismissRequest = { showMorePostOptions = false },
            title = { Text("More options") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Add to your post", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ComposerAction("Marketplace", Icons.Default.Storefront, onClick = { showMorePostOptions = false; onOpenMarketplace() }, enabled = !posting, compact = true)
                    ComposerAction("Status", Icons.Default.Image, onClick = { showMorePostOptions = false; showComposer = false; onCreateStatus() }, enabled = !posting, compact = true)
                    TextButton(
                        onClick = { showMorePostOptions = false; showMusicPicker = true; notice = null },
                        enabled = !posting && postingAllowed,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.MusicNote, null); Spacer(Modifier.width(10.dp)); Text(if (selectedCatalogueMusic == null) "Add music" else "Change music") }
                    TextButton(
                        onClick = { showMorePostOptions = false; showPeoplePicker = true },
                        enabled = !posting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.People, null); Spacer(Modifier.width(10.dp)); Text("Tag people") }
                    TextButton(
                        onClick = { showMorePostOptions = false; showFeelingActivityPicker = true },
                        enabled = !posting && postingAllowed,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.SentimentSatisfied, null); Spacer(Modifier.width(10.dp)); Text("Feeling / Activity") }
                    TextButton(
                        onClick = {
                            showMorePostOptions = false
                            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        },
                        enabled = !posting && postingAllowed && capturedUris.size < FYNX_MAX_POST_MEDIA_ITEMS,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Image, null); Spacer(Modifier.width(10.dp)); Text("Add photo or video") }
                    TextButton(
                        onClick = {
                            showMorePostOptions = false
                            if (!posting && postingAllowed) {
                                activeCameraInitialMode = CameraMode.PHOTO
                                cameraOpenedFromComposer = true
                                showComposer = false
                                showCamera = true
                                showFastCamera = false
                                notice = null
                            }
                        },
                        enabled = !posting && postingAllowed && capturedUris.size < FYNX_MAX_POST_MEDIA_ITEMS,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.CameraAlt, null); Spacer(Modifier.width(10.dp)); Text("Take photo or video") }
                    TextButton(
                        onClick = {
                            showMorePostOptions = false
                            if (capturedUris.isNotEmpty()) notice = "Voice posts must contain only one audio recording. Remove the current media first."
                            else { showComposer = false; showVoiceRecorder = true }
                        },
                        enabled = !posting && postingAllowed && capturedUris.isEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Mic, null); Spacer(Modifier.width(10.dp)); Text("Record voice post") }
                    TextButton(
                        onClick = { showMorePostOptions = false; requestComposerLocation() },
                        enabled = !posting && !locationLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.LocationOn, null); Spacer(Modifier.width(10.dp)); Text("Add location") }
                    if (text.isNotBlank()) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("Text background", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FynxPostTextBackground.entries.forEach { option ->
                                FilterChip(
                                    selected = textBackground == option,
                                    onClick = { textBackground = if (textBackground == option) null else option },
                                    label = { Text(option.label) },
                                    enabled = !posting
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMorePostOptions = false }) { Text("Done") } }
        )
    }

    if (showDraftsDialog) {
        AlertDialog(
            onDismissRequest = { if (!draftSaving) showDraftsDialog = false },
            title = { Text("Drafts") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    draftNotice?.let { Text(it, color = if (it.startsWith("Draft saved")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                    if (savedPostDrafts.isEmpty()) {
                        Text("No saved drafts yet. Save this post to continue editing it later on this device.")
                    } else {
                        savedPostDrafts.forEach { draft ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(draft.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                    Text(
                                        listOf(
                                            draft.mediaTypes.size.takeIf { it > 0 }?.let { "$it media" },
                                            draft.audience.replace('_', ' ').lowercase()
                                        ).filterNotNull().joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = {
                                            restoreSavedPostDraft(draft)
                                            draftNotice = null
                                        }) { Text("Open") }
                                        TextButton(onClick = {
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { runCatching { FynxLocalPostDraftStore.delete(context, draft.id) } }
                                                result.onSuccess {
                                                    savedPostDrafts = FynxLocalPostDraftStore.list(context)
                                                    if (editingDraftId == draft.id) editingDraftId = null
                                                }.onFailure { draftNotice = it.message ?: "Draft could not be deleted." }
                                            }
                                        }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { saveCurrentPostDraft() },
                    enabled = !draftSaving && !posting && (text.isNotBlank() || capturedUris.isNotEmpty() || selectedCatalogueMusic != null)
                ) { Text(if (draftSaving) "Saving…" else if (editingDraftId == null) "Save current draft" else "Update draft") }
            },
            dismissButton = {
                TextButton(onClick = { if (!draftSaving) showDraftsDialog = false }) { Text("Done") }
            }
        )
    }

    if (showPeoplePicker) {
        AlertDialog(
            onDismissRequest = { if (!audienceLoading) showPeoplePicker = false },
            title = { Text("Who can see this post?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(FynxPostAudience.EVERYONE, FynxPostAudience.FRIENDS, FynxPostAudience.SELECTED, FynxPostAudience.ONLY_ME).forEach { option ->
                        val allowed = true
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !audienceLoading && allowed) {
                                audience = option
                                if (option != FynxPostAudience.SELECTED) selectedAudienceIds = emptySet()
                                visibility = when (option) {
                                    FynxPostAudience.EVERYONE -> FynxPostVisibility.PUBLIC
                                    FynxPostAudience.FRIENDS -> FynxPostVisibility.FRIENDS_ONLY
                                    FynxPostAudience.SELECTED -> FynxPostVisibility.SELECTED_PEOPLE
                                    FynxPostAudience.ONLY_ME -> FynxPostVisibility.ONLY_ME
                                }
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = audience == option, onClick = null, enabled = allowed && !audienceLoading)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(option.label)
                                if (option == FynxPostAudience.SELECTED) Text("Choose specific accepted friends.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (audience == FynxPostAudience.SELECTED) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("Choose friends", style = MaterialTheme.typography.titleSmall)
                        if (audienceLoading) CircularProgressIndicator(Modifier.size(22.dp))
                        else if (audienceFriends.isEmpty()) Text("You have no accepted friends to select yet.", style = MaterialTheme.typography.bodySmall)
                        else audienceFriends.forEach { friend ->
                            val checked = friend.id in selectedAudienceIds
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { selectedAudienceIds = if (checked) selectedAudienceIds - friend.id else selectedAudienceIds + friend.id },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { value -> selectedAudienceIds = if (value) selectedAudienceIds + friend.id else selectedAudienceIds - friend.id })
                                Spacer(Modifier.width(8.dp))
                                Column { Text(friend.displayName); Text("@" + friend.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (audience == FynxPostAudience.SELECTED && selectedAudienceIds.isEmpty()) notice = "Select at least one friend, or choose another audience."
                        else showPeoplePicker = false
                    },
                    enabled = !audienceLoading
                ) { Text("Done") }
            }
        )
    }

    if (showComposerPreview) {
        Dialog(
            onDismissRequest = { showComposerPreview = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Post preview", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { showComposerPreview = false }) { Text("Back to edit") }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(currentUsername, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text("• " + audience.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (text.isNotBlank()) {
                        Text(
                            text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(textBackground?.let { Color(it.color) } ?: Color.Transparent, RoundedCornerShape(0.dp))
                                .padding(horizontal = if (textBackground != null) 18.dp else 0.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 22.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                lineHeight = 30.sp,
                                color = textBackground?.let { Color(it.foregroundColor) } ?: MaterialTheme.colorScheme.onBackground,
                                textAlign = if (textBackground != null) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start
                            )
                        )
                    }
                    val previewVisuals = capturedUris.mapIndexedNotNull { index, uri ->
                        capturedTypes.getOrNull(index)?.takeIf { it == "image" || it == "video" }?.let { type -> Triple(index, uri, type) }
                    }
                    val previewVisual = previewVisuals.getOrNull(selectedVisualIndex.coerceIn(0, (previewVisuals.size - 1).coerceAtLeast(0)))
                    if (previewVisual != null) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 420.dp).clip(RoundedCornerShape(12.dp))) {
                            if (previewVisual.third == "video") {
                                AndroidView(
                                    factory = { VideoView(it).apply { setVideoURI(previewVisual.second); setOnPreparedListener { player -> player.isLooping = true; start() } } },
                                    update = { view -> if (view.tag != previewVisual.second.toString()) { view.tag = previewVisual.second.toString(); view.setVideoURI(previewVisual.second); view.start() } },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                AndroidView(
                                    factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                                    update = { view -> view.setImageURI(previewVisual.second) },
                                    modifier = Modifier.fillMaxWidth().wrapContentHeight()
                                )
                            }
                        }
                    }
                    selectedCatalogueMusic?.let {
                        Text("♫ " + it.title + " • " + it.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    postLocation?.let {
                        Text("📍 " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    selectedFeelingActivity?.let {
                        Text(it.icon + " " + it.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("This is how your post content will be arranged before you publish.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showVoiceRecorder) {
        FynxVoicePostRecorder(
            onRecorded = { uri ->
                capturedUris = (capturedUris.filterNot { it == uri } + uri).take(FYNX_MAX_POST_MEDIA_ITEMS)
                recomputeTypes()
                showVoiceRecorder = false
                showComposer = true
            },
            onDismiss = { showVoiceRecorder = false; showComposer = true }
        )
    }

    if (showCamera || showFastCamera) {
        Dialog(
            onDismissRequest = {
                showCamera = false
                showFastCamera = false
                if (cameraOpenedFromComposer && !posting) {
                    showComposer = true
                }
                cameraEditingMediaUri = null
                cameraOpenedFromComposer = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            // Draw the camera's dark canvas edge-to-edge, including behind the status bar.
            // The camera panel already insets its own controls; padding this parent would leave
            // the system-bar strip outside the dark surface and expose the underlying window.
            Surface(Modifier.fillMaxSize(), color = Color(0xFF000000)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF000000))) {
                    FynxCameraCapturePanel(
                        fastCapture = showFastCamera,
                        initialMode = activeCameraInitialMode,
                        initialMediaUri = cameraEditingMediaUri?.let { cameraMediaEdits[it.toString()]?.sourceUri ?: it },
                        initialMediaType = cameraEditingMediaUri?.let { uri -> capturedTypes.getOrNull(capturedUris.indexOf(uri)) },
                        initialTextOverlays = cameraEditingMediaUri?.let { cameraMediaEdits[it.toString()]?.overlays }.orEmpty(),
                        initialVideoStyle = cameraEditingMediaUri?.let { cameraMediaEdits[it.toString()]?.videoStyle } ?: "NATURAL",
                        initialVideoCaptionText = cameraEditingMediaUri?.let { cameraMediaEdits[it.toString()]?.captionText }.orEmpty(),
                        selectedMusic = selectedCatalogueMusic,
                        onChooseMusic = { showMusicPicker = true; notice = null },
                        onClearMusic = { selectedCatalogueMusic = null; musicPlaying = false },
                        showYourStoryAction = cameraEditingMediaUri == null,
                        onShareToStatus = { uri, type ->
                            showCamera = false
                            showFastCamera = false
                            cameraOpenedFromComposer = false
                            onOpenStatusWithMedia(uri, type)
                        },
                        onCaptured = { uri, type ->
                            val editTarget = cameraEditingMediaUri
                            val nextUris = if (editTarget != null) {
                                capturedUris.map { if (it == editTarget) uri else it }
                            } else (capturedUris + uri).distinct().take(FYNX_MAX_POST_MEDIA_ITEMS)
                            cameraMediaEdits = cameraMediaEdits - (editTarget?.toString().orEmpty())
                            capturedUris = nextUris
                            recomputeTypes(nextUris)
                            selectedVisualIndex = nextUris.indexOf(uri).coerceAtLeast(0)
                            cameraEditingMediaUri = null
                            showCamera = false
                            showFastCamera = false
                            showComposer = true
                        },
                        onCapturedWithTextEdits = { uri, type, sourceUri, overlays, videoStyle, captionText ->
                            val editTarget = cameraEditingMediaUri
                            val nextUris = if (editTarget != null) {
                                capturedUris.map { if (it == editTarget) uri else it }
                            } else (capturedUris + uri).distinct().take(FYNX_MAX_POST_MEDIA_ITEMS)
                            var nextEdits = cameraMediaEdits - (editTarget?.toString().orEmpty())
                            val hasEditableState = overlays.isNotEmpty() || videoStyle != "NATURAL" || captionText.isNotBlank()
                            if (hasEditableState) {
                                nextEdits = nextEdits + (uri.toString() to FynxCameraMediaDraftEdit(
                                    sourceUri = sourceUri,
                                    overlays = overlays,
                                    videoStyle = videoStyle,
                                    captionText = captionText
                                ))
                            }
                            cameraMediaEdits = nextEdits
                            capturedUris = nextUris
                            recomputeTypes(nextUris)
                            selectedVisualIndex = nextUris.indexOf(uri).coerceAtLeast(0)
                            cameraEditingMediaUri = null
                            showCamera = false
                            showFastCamera = false
                            showComposer = true
                        },
                        onDismiss = {
                            showCamera = false
                            showFastCamera = false
                            if (cameraOpenedFromComposer && !posting) {
                                showComposer = true
                            }
                            cameraEditingMediaUri = null
                            cameraOpenedFromComposer = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ComposerQuickChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        label = { Text(label, maxLines = 1) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) }
    )
}

@Composable
private fun ComposerAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(if (compact) 68.dp else 76.dp).minimumInteractiveComponentSize(),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(if (compact) 24.dp else 28.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}