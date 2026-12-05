package com.fynx.app.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Close

import android.graphics.BitmapFactory
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.content.Intent
import androidx.core.content.FileProvider
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import android.graphics.ImageDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private const val MAX_REMOTE_MEDIA_BYTES = 12L * 1024L * 1024L
private const val MAX_REMOTE_MEDIA_CACHE_BYTES = 100L * 1024L * 1024L
private const val MAX_REMOTE_DOCUMENT_CACHE_BYTES = 50L * 1024L * 1024L

private fun trimRemoteDocumentCache(directory: File, protectedFile: File) {
    val files = directory.listFiles()?.filter { it.isFile } ?: return
    var total = files.sumOf { it.length() }
    if (total <= MAX_REMOTE_DOCUMENT_CACHE_BYTES) return
    files.asSequence()
        .filter { it.absolutePath != protectedFile.absolutePath }
        .sortedBy { it.lastModified() }
        .forEach { candidate ->
            if (total > MAX_REMOTE_DOCUMENT_CACHE_BYTES) {
                val size = candidate.length()
                if (candidate.delete()) total -= size
            }
        }
}

private fun trimRemoteMediaCache(cacheFile: File) {
    val directory = cacheFile.parentFile ?: return
    val files = directory.listFiles()?.filter { it.isFile } ?: return
    var total = files.sumOf { it.length() }
    if (total <= MAX_REMOTE_MEDIA_CACHE_BYTES) return
    files.asSequence()
        .filter { it.absolutePath != cacheFile.absolutePath }
        .sortedBy { it.lastModified() }
        .forEach { candidate ->
            if (total <= MAX_REMOTE_MEDIA_CACHE_BYTES) return@forEach
            val size = candidate.length()
            if (candidate.delete()) total -= size
        }
}

private fun resolveFynxMediaUrl(context: android.content.Context, mediaUrl: String): String {
    val value = mediaUrl.trim()
    if (value.isBlank()) return value
    if (value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)) return value
    return if (value.startsWith("/")) FynxBackendClient.baseUrl(context) + value else FynxBackendClient.baseUrl(context) + "/" + value
}

internal fun fynxAccountCacheSegment(accountKey: String): String =
    MessageDigest.getInstance("SHA-256").digest(accountKey.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private fun remoteMediaCacheFile(context: android.content.Context, resolvedUrl: String, extension: String): File? {
    val accountKey = FynxAuthStore.accountStorageKey(context) ?: return null
    if (accountKey.isBlank()) return null
    val safeAccount = fynxAccountCacheSegment(accountKey)
    val directory = File(context.filesDir, "fynx_media_remote_$safeAccount")
    if (!directory.exists() && !directory.mkdirs()) return null
    val digest = MessageDigest.getInstance("SHA-256").digest(resolvedUrl.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    return File(directory, "media_${digest.take(32)}$extension")
}

private suspend fun downloadRemoteMedia(context: android.content.Context, resolvedUrl: String, destination: File): Result<FynxBackendClient.DownloadedMedia> =
    FynxBackendClient.downloadToFile(context, resolvedUrl, destination, MAX_REMOTE_MEDIA_BYTES)

private fun saveRemoteMediaToGallery(context: android.content.Context, source: File, contentType: String?, type: String, resolvedUrl: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !source.isFile || source.length() <= 0L) return false
    val accountKey = FynxAuthStore.accountStorageKey(context) ?: return false
    val digest = MessageDigest.getInstance("SHA-256").digest(resolvedUrl.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    val account = fynxAccountCacheSegment(accountKey)
    val savedKey = "${account}_${digest.take(32)}"
    val prefs = context.getSharedPreferences("fynx_auto_saved_media", android.content.Context.MODE_PRIVATE)
    if (prefs.getBoolean(savedKey, false)) return true
    val header = ByteArray(12)
    val headerLength = runCatching { source.inputStream().use { it.read(header) } }.getOrDefault(0)
    val hex = header.take(headerLength.coerceAtLeast(0)).joinToString("") { "%02X".format(it) }
    val ascii = runCatching { String(header, Charsets.US_ASCII) }.getOrDefault("")
    val detectedMime = when {
        hex.startsWith("FFD8FF") -> "image/jpeg"
        hex.startsWith("89504E47") -> "image/png"
        ascii.startsWith("GIF8") -> "image/gif"
        ascii.substring(8).startsWith("WEBP") -> "image/webp"
        ascii.substring(4, 8) == "ftyp" && (ascii.substring(8).startsWith("heic") || ascii.substring(8).startsWith("heix") || ascii.substring(8).startsWith("mif1")) -> "image/heic"
        ascii.substring(4, 8) == "ftyp" -> "video/mp4"
        else -> null
    }
    val mime = contentType?.takeIf { it.startsWith("image/") || it.startsWith("video/") } ?: detectedMime ?: when (type.lowercase()) {
        "video", "video_note" -> "video/mp4"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }
    val isVideo = mime.startsWith("video/")
    val extension = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "video/quicktime" -> "mov"
        "video/webm" -> "webm"
        else -> if (isVideo) "mp4" else "jpg"
    }
    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "FYNX_${digest.take(16)}.$extension")
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) "${Environment.DIRECTORY_MOVIES}/FYNX" else "${Environment.DIRECTORY_PICTURES}/FYNX")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = context.contentResolver.insert(collection, values) ?: return false
    return try {
        val output = context.contentResolver.openOutputStream(uri) ?: throw IllegalStateException("Gallery destination unavailable")
        output.use { stream -> source.inputStream().use { input -> input.copyTo(stream) } }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        prefs.edit().putBoolean(savedKey, true).apply()
        true
    } catch (_: Throwable) {
        runCatching { context.contentResolver.delete(uri, null, null) }
        false
    }
}

private fun formatFynxMediaTime(milliseconds: Int): String {
    val totalSeconds = milliseconds.coerceAtLeast(0) / 1000
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

internal fun clampFynxMediaSeekPosition(position: Int, duration: Int): Int =
    position.coerceIn(0, duration.coerceAtLeast(0))

@Composable
fun FynxRemoteMedia(
    mediaUrl: String,
    type: String,
    modifier: Modifier = Modifier,
    loopVideo: Boolean = true,
    onVideoCompleted: (() -> Unit)? = null,
    contentScale: ContentScale = ContentScale.Fit,
    rounded: Boolean = true,
    autoPlay: Boolean = true,
    playbackActive: Boolean = true,
    allowImagePreview: Boolean = true,
    allowVideoPreview: Boolean = false,
    autoSaveToGallery: Boolean = false,
    expiresAt: Long? = null
) {
    val context = LocalContext.current
    val resolvedUrl = remember(mediaUrl) { resolveFynxMediaUrl(context, mediaUrl) }
    var kind by remember(resolvedUrl, type) { mutableStateOf("loading") }
    var bitmap by remember(resolvedUrl, type) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var animatedDrawable by remember(resolvedUrl, type) { mutableStateOf<Drawable?>(null) }
    var localFile by remember(resolvedUrl, type) { mutableStateOf<File?>(null) }
    var reloadNonce by remember(resolvedUrl, type) { mutableIntStateOf(0) }
    var videoView by remember(resolvedUrl, type) { mutableStateOf<android.widget.VideoView?>(null) }
    var preparedPlayer by remember(resolvedUrl, type) { mutableStateOf<android.media.MediaPlayer?>(null) }
    var videoPlaying by remember(resolvedUrl, type) { mutableStateOf(false) }
    val currentBitmap by rememberUpdatedState(bitmap)
    val currentAnimatedDrawable by rememberUpdatedState(animatedDrawable)
    val currentLocalFile by rememberUpdatedState(localFile)
    val currentVideoView by rememberUpdatedState(videoView)
    LaunchedEffect(resolvedUrl, expiresAt) {
        val expiry = expiresAt ?: return@LaunchedEffect
        val remaining = expiry - System.currentTimeMillis()
        if (remaining > 0L) delay(remaining)
        withContext(Dispatchers.IO) {
            remoteMediaCacheFile(context, resolvedUrl, ".media")?.delete()
            remoteMediaCacheFile(context, resolvedUrl, ".image")?.delete()
        }
        currentVideoView?.stopPlayback()
        currentLocalFile?.delete()
        currentBitmap?.takeUnless { it.isRecycled }?.recycle()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (currentAnimatedDrawable as? AnimatedImageDrawable)?.stop()
        }
        bitmap = null
        animatedDrawable = null
        localFile = null
        kind = "error"
    }
    LaunchedEffect(resolvedUrl, type, reloadNonce, autoSaveToGallery, expiresAt) {
        kind = "loading"; bitmap = null; animatedDrawable = null; localFile = null; videoView = null; videoPlaying = false
        try {
            val loaded = withContext(Dispatchers.IO) {
                val isKnownVideo = type.equals("video", true)
                val extension = if (isKnownVideo) ".media" else ".image"
                val cacheTarget = remoteMediaCacheFile(context, resolvedUrl, extension)
                val target = cacheTarget ?: File.createTempFile("fynx_media_", ".media", context.cacheDir)
                if (expiresAt != null && expiresAt <= System.currentTimeMillis()) {
                    cacheTarget?.delete()
                    target.delete()
                    throw IllegalStateException("This group media has expired")
                }
                val result = if (cacheTarget?.exists() == true && cacheTarget.length() in 1..MAX_REMOTE_MEDIA_BYTES) {
                    cacheTarget.setLastModified(System.currentTimeMillis())
                    Result.success(FynxBackendClient.DownloadedMedia(null, cacheTarget.length()))
                } else if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.OFFLINE || !FynxBackendClient.hasAccessToken(context)) {
                    Result.failure(IllegalStateException("Media is offline and not cached"))
                } else {
                    cacheTarget?.delete()
                    downloadRemoteMedia(context, resolvedUrl, target).onSuccess {
                        if (cacheTarget != null) trimRemoteMediaCache(cacheTarget)
                    }
                }
                result.getOrThrow().let { downloaded ->
                    if (expiresAt != null && expiresAt <= System.currentTimeMillis()) {
                        cacheTarget?.delete()
                        target.delete()
                        throw IllegalStateException("This group media has expired")
                    }
                    val contentType = downloaded.contentType.orEmpty()
                    if (autoSaveToGallery) runCatching { saveRemoteMediaToGallery(context, target, contentType, type, resolvedUrl) }
                    val isVideo = isKnownVideo || (type.equals("auto", true) && contentType.startsWith("video/"))
                    val isGif = type.equals("gif", true) || contentType.equals("image/gif", true)
                    if (isVideo) MediaLoadResult.Video(target)
                    else if (isGif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(target)
                        MediaLoadResult.Gif(ImageDecoder.decodeDrawable(source), target)
                    } else {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(target.absolutePath, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("Unable to decode media")
                        val maxDimension = 2048
                        var sample = 1
                        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
                        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
                        val decoded = BitmapFactory.decodeFile(target.absolutePath, options) ?: throw IllegalStateException("Unable to decode media")
                        if (cacheTarget == null) target.delete()
                        MediaLoadResult.Image(decoded)
                    }
                }
            }
            when (loaded) {
                is MediaLoadResult.Image -> { bitmap = loaded.bitmap; animatedDrawable = null; localFile = null; kind = "image" }
                is MediaLoadResult.Gif -> { animatedDrawable = loaded.drawable; bitmap = null; localFile = loaded.file; kind = "gif" }
                is MediaLoadResult.Video -> { localFile = loaded.file; bitmap = null; animatedDrawable = null; kind = "video" }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Throwable) { kind = "error" }
    }
    LaunchedEffect(playbackActive, videoView, kind) {
        val view = videoView ?: return@LaunchedEffect
        if (kind != "video") return@LaunchedEffect
        if (playbackActive && autoPlay) { if (!view.isPlaying) runCatching { view.start(); videoPlaying = true } }
        else if (!playbackActive) { if (view.isPlaying) runCatching { view.pause() }; videoPlaying = false }
    }
    DisposableEffect(resolvedUrl, type) {
        onDispose {
            videoView?.stopPlayback()
            preparedPlayer = null
            videoView = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (currentAnimatedDrawable as? AnimatedImageDrawable)?.stop()
            }
            currentBitmap?.takeUnless { it.isRecycled }?.recycle()
        }
    }
    when (kind) {
        "gif" -> animatedDrawable?.let { drawable ->
            val imageModifier = if (rounded) modifier.clip(RoundedCornerShape(14.dp)) else modifier
            AndroidView(
                factory = { ctx -> android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setImageDrawable(drawable); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) (drawable as? AnimatedImageDrawable)?.start() } },
                update = { view -> if (view.drawable !== drawable) view.setImageDrawable(drawable); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) (drawable as? AnimatedImageDrawable)?.takeIf { !it.isRunning }?.start() },
                modifier = imageModifier
            )
        }
        "image" -> bitmap?.let {
            var showFullScreen by remember(resolvedUrl) { mutableStateOf(false) }
            val imageModifier = (if (rounded) modifier.clip(RoundedCornerShape(14.dp)) else modifier)
                .then(if (allowImagePreview) Modifier.clickable { showFullScreen = true } else Modifier)
            Image(it.asImageBitmap(), "Open image", imageModifier, contentScale = contentScale)
            if (showFullScreen) {
                var imageScale by remember(resolvedUrl) { mutableFloatStateOf(1f) }
                var imageOffset by remember(resolvedUrl) { mutableStateOf(Offset.Zero) }
                Dialog(onDismissRequest = { showFullScreen = false }) {
                    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = "Full-screen image. Pinch to zoom, drag to move, double tap to zoom or reset.",
                                modifier = Modifier.fillMaxSize()
                                    .pointerInput(resolvedUrl) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            val nextScale = (imageScale * zoom).coerceIn(1f, 6f)
                                            imageScale = nextScale
                                            imageOffset = if (nextScale <= 1f) Offset.Zero else imageOffset + pan
                                        }
                                    }
                                    .pointerInput(resolvedUrl) {
                                        detectTapGestures(onDoubleTap = {
                                            if (imageScale > 1f) {
                                                imageScale = 1f
                                                imageOffset = Offset.Zero
                                            } else {
                                                imageScale = 2.5f
                                            }
                                        })
                                    }
                                    .graphicsLayer {
                                        scaleX = imageScale
                                        scaleY = imageScale
                                        translationX = imageOffset.x
                                        translationY = imageOffset.y
                                    },
                                contentScale = ContentScale.Fit
                            )
                            IconButton(
                                onClick = { showFullScreen = false },
                                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                                    .background(Color.Black.copy(alpha = 0.56f), CircleShape)
                            ) {
                                Icon(Icons.Default.Close, "Close full-screen image", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
        "video" -> localFile?.let { file ->
            var showFullScreenVideo by remember(file.absolutePath) { mutableStateOf(false) }
            var fullScreenVideoView by remember(file.absolutePath) { mutableStateOf<android.widget.VideoView?>(null) }
            var fullScreenVideoPlaying by remember(file.absolutePath) { mutableStateOf(false) }
            var fullScreenVideoDuration by remember(file.absolutePath) { mutableIntStateOf(0) }
            var fullScreenVideoPosition by remember(file.absolutePath) { mutableIntStateOf(0) }
            var fullScreenVideoSeeking by remember(file.absolutePath) { mutableStateOf(false) }
            var fullScreenVideoSeekPreview by remember(file.absolutePath) { mutableFloatStateOf(0f) }
            LaunchedEffect(showFullScreenVideo, fullScreenVideoView) {
                while (showFullScreenVideo) {
                    fullScreenVideoView?.let { player ->
                        fullScreenVideoDuration = player.duration.coerceAtLeast(0)
                        if (!fullScreenVideoSeeking) fullScreenVideoPosition = player.currentPosition.coerceAtLeast(0)
                        fullScreenVideoPlaying = player.isPlaying
                    }
                    delay(250)
                }
            }
            val closeFullScreenVideo = {
                val position = clampFynxMediaSeekPosition(
                    fullScreenVideoView?.currentPosition ?: fullScreenVideoPosition,
                    fullScreenVideoDuration
                )
                showFullScreenVideo = false
                videoView?.seekTo(position)
                if (playbackActive) videoView?.start()
            }
            val videoModifier = if (rounded) modifier.clip(RoundedCornerShape(14.dp)) else modifier
            Box(videoModifier) {
                AndroidView(
                    factory = { ctx ->
                        FynxPassiveVideoView(ctx).apply {
                            tag = file.absolutePath
                            setVideoPath(file.absolutePath)
                            setOnPreparedListener { player -> preparedPlayer = player; player.isLooping = loopVideo; if (autoPlay && playbackActive) { player.start(); videoPlaying = true } }
                            setOnCompletionListener { videoPlaying = false; onVideoCompleted?.invoke() }
                            setOnErrorListener { _, _, _ -> videoPlaying = false; true }
                            videoView = this
                        }
                    },
                    update = { view ->
                        if (view.tag != file.absolutePath) {
                            view.tag = file.absolutePath
                            view.setVideoPath(file.absolutePath)
                            view.setOnPreparedListener { player -> preparedPlayer = player; player.isLooping = loopVideo; if (autoPlay && playbackActive) { player.start(); videoPlaying = true } else videoPlaying = false }
                            view.setOnCompletionListener { videoPlaying = false; onVideoCompleted?.invoke() }
                            view.setOnErrorListener { _, _, _ -> videoPlaying = false; true }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    IconButton(onClick = {
                        videoView?.pause()
                        videoPlaying = false
                        if (allowVideoPreview) showFullScreenVideo = true else videoView?.start()
                    }) {
                        Icon(Icons.Default.PlayArrow, "Open full-screen video", tint = Color.White)
                    }
                }
                if (showFullScreenVideo && allowVideoPreview) {
                    Dialog(onDismissRequest = { closeFullScreenVideo() }) {
                        Surface(Modifier.fillMaxSize(), color = Color.Black) {
                            Box(Modifier.fillMaxSize()) {
                                AndroidView(
                                    factory = { ctx ->
                                        android.widget.VideoView(ctx).apply {
                                            setVideoPath(file.absolutePath)
                                            setOnPreparedListener { player ->
                                                player.isLooping = loopVideo
                                                fullScreenVideoDuration = player.duration.coerceAtLeast(0)
                                                fullScreenVideoPosition = 0
                                                player.start()
                                                fullScreenVideoPlaying = true
                                            }
                                            setOnCompletionListener {
                                                fullScreenVideoPlaying = false
                                                onVideoCompleted?.invoke()
                                            }
                                            setOnErrorListener { _, _, _ ->
                                                fullScreenVideoPlaying = false
                                                true
                                            }
                                            fullScreenVideoView = this
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                                Surface(
                                    color = Color.Black.copy(alpha = 0.58f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.align(Alignment.Center)
                                ) {
                                    IconButton(onClick = {
                                        val player = fullScreenVideoView
                                        if (player?.isPlaying == true) {
                                            player.pause()
                                            fullScreenVideoPlaying = false
                                        } else {
                                            player?.start()
                                            fullScreenVideoPlaying = true
                                        }
                                    }) {
                                        Icon(
                                            if (fullScreenVideoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            if (fullScreenVideoPlaying) "Pause full-screen video" else "Play full-screen video",
                                            tint = Color.White
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(Color.Black.copy(alpha = 0.72f))
                                        .padding(horizontal = 18.dp, vertical = 14.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(formatFynxMediaTime(fullScreenVideoPosition), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                        Slider(
                                            value = (if (fullScreenVideoSeeking) fullScreenVideoSeekPreview else fullScreenVideoPosition.toFloat())
                                                .coerceIn(0f, fullScreenVideoDuration.coerceAtLeast(1).toFloat()),
                                            onValueChange = { value ->
                                                fullScreenVideoSeeking = true
                                                fullScreenVideoSeekPreview = value
                                            },
                                            onValueChangeFinished = {
                                                val target = clampFynxMediaSeekPosition(fullScreenVideoSeekPreview.toInt(), fullScreenVideoDuration)
                                                fullScreenVideoView?.seekTo(target)
                                                fullScreenVideoPosition = target
                                                fullScreenVideoSeeking = false
                                            },
                                            valueRange = 0f..fullScreenVideoDuration.coerceAtLeast(1).toFloat(),
                                            enabled = fullScreenVideoDuration > 0,
                                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                                        )
                                        Text(formatFynxMediaTime(fullScreenVideoDuration), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                IconButton(
                                    onClick = { closeFullScreenVideo() },
                                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                                        .background(Color.Black.copy(alpha = 0.56f), CircleShape)
                                ) {
                                    Icon(Icons.Default.Close, "Close full-screen video", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
            DisposableEffect(fullScreenVideoView, showFullScreenVideo) {
                onDispose {
                    fullScreenVideoView?.stopPlayback()
                    fullScreenVideoView = null
                }
            }
        }
        "error" -> Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Icon(Icons.Default.BrokenImage, "Media unavailable"); Text("Media unavailable", style = MaterialTheme.typography.labelSmall); TextButton(onClick = { reloadNonce++ }) { Text("Retry") } }
        }
        else -> Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}

object FynxStatusNavigation {
    var opener: ((String) -> Unit)? = null
}

private object FynxStatusPresenceStore {
    private var loadedAt = 0L
    private var activeOwners: Set<String> = emptySet()

    suspend fun activeOwners(context: android.content.Context): Set<String> {
        val now = System.currentTimeMillis()
        if (now - loadedAt < 30_000L) return activeOwners
        return runCatching { FynxStatusClient.list(context).getOrNull() }.getOrNull()?.filterNot(FynxStatus::isExpired)?.map { it.ownerUsername.removePrefix("@").trim().lowercase() }?.filter { it.isNotBlank() }?.toSet()?.also { activeOwners = it; loadedAt = now } ?: activeOwners
    }
}

@Composable
fun FynxRemoteProfileAvatar(
    mediaId: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    ownerUsername: String? = null,
    onStatusClick: (() -> Unit)? = null,
    allowImagePreview: Boolean = false
) {
    val context = LocalContext.current
    val normalizedOwner = ownerUsername?.removePrefix("@")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
    val avatarRevisions by FynxAvatarIdentityStore.revisions().collectAsState()
    val revision = normalizedOwner?.let { avatarRevisions[it] }
    val resolvedMediaId = if (normalizedOwner != null) {
        // Re-read the authoritative per-account cache whenever Profile publishes a change.
        FynxProfileRemoteClient.cachedProfilePhotoId(context, normalizedOwner)
    } else {
        mediaId?.takeIf { it.isNotBlank() }
    }
    // Hydrate username-only avatars through the shared resolver; duplicate requests are coalesced.
    LaunchedEffect(normalizedOwner, resolvedMediaId) {
        if (normalizedOwner != null && resolvedMediaId.isNullOrBlank()) {
            FynxProfileRemoteClient.hydrateAvatarIfMissing(context, normalizedOwner)
        }
    }
    var hasActiveStatus by remember(ownerUsername) { mutableStateOf(false) }
    LaunchedEffect(ownerUsername) {
        val owner = ownerUsername?.removePrefix("@")?.trim()?.lowercase().orEmpty()
        if (owner.isBlank()) hasActiveStatus = false
        else hasActiveStatus = runCatching { FynxStatusPresenceStore.activeOwners(context).contains(owner) }.getOrDefault(false)
    }
    // Keep revision as an explicit composition key so a published avatar removal also clears the old media.
    key(normalizedOwner, revision, resolvedMediaId) {
        val avatar: @Composable () -> Unit = {
            if (resolvedMediaId.isNullOrBlank()) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text(contentDescription.orEmpty().trim().firstOrNull()?.uppercase() ?: "F", color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            } else {
                FynxRemoteMedia("/api/media/${resolvedMediaId.trim()}", "image", Modifier.fillMaxSize().clip(RoundedCornerShape(50)), allowImagePreview = allowImagePreview)
            }
        }
        Box(modifier = modifier.then(if (hasActiveStatus) Modifier.border(2.dp, Color(0xFF22C55E), RoundedCornerShape(50)).padding(2.dp) else Modifier).clip(RoundedCornerShape(50)).then(if (hasActiveStatus && onStatusClick != null) Modifier.clickable { onStatusClick() } else Modifier), contentAlignment = Alignment.Center) { avatar() }
    }
}

internal fun resolveFynxDocumentMimeType(cachedMime: String?, mimeTypeHint: String?): String {
    fun validMime(value: String?): String? = value?.trim()?.lowercase()?.takeIf {
        it.matches(Regex("^[a-z0-9!#private sealed interface MediaLoadResult { data class Image(val bitmap: android.graphics.Bitmap) : MediaLoadResult; data class Gif(val drawable: Drawable, val file: File) : MediaLoadResult; data class Video(val file: File) : MediaLoadResult }^_.+-]+/[a-z0-9!#private sealed interface MediaLoadResult { data class Image(val bitmap: android.graphics.Bitmap) : MediaLoadResult; data class Gif(val drawable: Drawable, val file: File) : MediaLoadResult; data class Video(val file: File) : MediaLoadResult }^_.+-]+$"))
    }
    return validMime(cachedMime) ?: validMime(mimeTypeHint) ?: "application/octet-stream"
}

private sealed interface MediaLoadResult { data class Image(val bitmap: android.graphics.Bitmap) : MediaLoadResult; data class Gif(val drawable: Drawable, val file: File) : MediaLoadResult; data class Video(val file: File) : MediaLoadResult }


@Composable
fun FynxRemoteDocument(
    mediaUrl: String,
    modifier: Modifier = Modifier,
    displayName: String? = null,
    mimeTypeHint: String? = null,
    byteSizeHint: Long? = null
) {
    val context = LocalContext.current
    val resolvedUrl = remember(mediaUrl) { resolveFynxMediaUrl(context, mediaUrl) }
    val scope = rememberCoroutineScope()
    var opening by remember(resolvedUrl) { mutableStateOf(false) }
    var error by remember(resolvedUrl) { mutableStateOf<String?>(null) }
    var sizeLabel by remember(resolvedUrl) { mutableStateOf<String?>(null) }
    val hintedType = mimeTypeHint?.substringAfter("/")?.uppercase()?.replace("-", " ")
    val hintedSize = byteSizeHint?.takeIf { it > 0L }?.let {
        android.text.format.Formatter.formatShortFileSize(context, it)
    }
    val metadataHint = listOfNotNull(hintedType, hintedSize).joinToString(" · ").takeIf { it.isNotBlank() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = {
            if (opening) return@Surface
            val accountKey = FynxAuthStore.accountStorageKey(context)?.trim().orEmpty()
            if (accountKey.isBlank()) {
                error = "Sign in to open this file."
                return@Surface
            }
            opening = true
            error = null
            scope.launch {
                try {
                    val safeAccount = fynxAccountCacheSegment(accountKey)
                    val directory = File(context.cacheDir, "fynx-documents/$safeAccount")
                    if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("File cache is unavailable.")
                    val digest = MessageDigest.getInstance("SHA-256")
                        .digest(resolvedUrl.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val target = File(directory, "fynx_document_${digest.take(32)}")
                    val mimeFile = File(directory, "fynx_document_${digest.take(32)}.mime")
                    var mime = mimeFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.contains("/") }
                    if (!target.isFile || target.length() <= 0L) {
                        val downloaded = downloadRemoteMedia(context, resolvedUrl, target).getOrThrow()
                        check(FynxAuthStore.accountStorageKey(context)?.trim() == accountKey) {
                            "Your account changed while the file was downloading."
                        }
                        mime = downloaded.contentType?.takeIf { it.contains("/") }
                            ?: mimeTypeHint?.takeIf { it.contains("/") }
                            ?: "application/octet-stream"
                        mimeFile.writeText(mime)
                        trimRemoteDocumentCache(directory, target)
                    }
                    check(FynxAuthStore.accountStorageKey(context)?.trim() == accountKey) {
                        "Your account changed while the file was opening. Reopen it from the active account."
                    }
                    val contentType = resolveFynxDocumentMimeType(mime, mimeTypeHint)
                    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentType) ?: "bin"
                    val openedFile = if (target.extension.isBlank()) {
                        val withExtension = File(directory, "fynx_document_${digest.take(32)}.$extension")
                        if (!withExtension.exists()) target.copyTo(withExtension, overwrite = true)
                        withExtension
                    } else target
                    val typeLabel = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                        ?.substringAfter("/")?.uppercase()?.replace("-", " ") ?: extension.uppercase()
                    val actualSize = openedFile.length().takeIf { it > 0L } ?: byteSizeHint
                    sizeLabel = actualSize?.let { "$typeLabel · ${android.text.format.Formatter.formatShortFileSize(context, it)}" } ?: typeLabel
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", openedFile)
                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentType)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(intent, "Open file"))
                } catch (failure: Throwable) {
                    error = when (failure) {
                        is android.content.ActivityNotFoundException -> "No installed app can open this file type."
                        else -> failure.message?.takeIf { it.isNotBlank() } ?: "File could not be opened. Tap to retry."
                    }
                } finally {
                    opening = false
                }
            }
        }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Icon( Icons.Default.AttachFile, contentDescription = "File attachment", modifier = Modifier.padding(10.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(displayName?.takeIf { it.isNotBlank() } ?: "File attachment", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    error ?: sizeLabel?.let { "Tap to open · $it" } ?: metadataHint ?: "Tap to download and open",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }
            if (opening) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text("Open", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

internal fun formatFynxAudioTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(totalSeconds / 60L, seconds)
}

@Composable
fun FynxRemoteAudio(mediaUrl: String, modifier: Modifier = Modifier, maxDurationMs: Long? = null) {
    val context = LocalContext.current
    val resolvedUrl = remember(mediaUrl) { resolveFynxMediaUrl(context, mediaUrl) }
    val scope = rememberCoroutineScope()
    var player by remember(resolvedUrl) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(resolvedUrl) { mutableStateOf(false) }
    var loading by remember(resolvedUrl) { mutableStateOf(false) }
    var error by remember(resolvedUrl) { mutableStateOf<String?>(null) }
    var positionMs by remember(resolvedUrl) { mutableLongStateOf(0L) }
    var durationMs by remember(resolvedUrl) { mutableLongStateOf(maxDurationMs?.coerceAtLeast(0L) ?: 0L) }
    var isSeeking by remember(resolvedUrl) { mutableStateOf(false) }
    var temporaryAudioFile by remember(resolvedUrl) { mutableStateOf<File?>(null) }
    val playbackSession = remember(resolvedUrl) { java.util.concurrent.atomic.AtomicBoolean(true) }
    val activePlayer by rememberUpdatedState(player)
    val activeTemporaryAudioFile by rememberUpdatedState(temporaryAudioFile)

    DisposableEffect(resolvedUrl) {
        onDispose {
            playbackSession.set(false)
            activePlayer?.let { current ->
                runCatching { current.setOnPreparedListener(null); current.setOnCompletionListener(null); current.setOnErrorListener(null); current.release() }
            }
            activeTemporaryAudioFile?.delete()
        }
    }
    LaunchedEffect(playing, player) {
        while (playing) {
            if (!isSeeking) positionMs = player?.currentPosition?.toLong() ?: positionMs
            delay(120L)
        }
    }

    Row(modifier = modifier.padding(horizontal = 2.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(modifier = Modifier.size(42.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
            IconButton(enabled = !loading, onClick = {
                if (playing) { player?.pause(); playing = false; return@IconButton }
                if (player != null) {
                    if ((player?.currentPosition ?: 0) >= (player?.duration ?: Int.MAX_VALUE)) { player?.seekTo(0); positionMs = 0L }
                    player?.start(); playing = true; return@IconButton
                }
                loading = true
                error = null
                scope.launch {
                    var createdPlayer: MediaPlayer? = null
                    var createdTemporaryFile: File? = null
                    try {
                        val accountKey = FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() }
                            ?: throw IllegalStateException("Sign in to play this voice message.")
                        val cached = remoteMediaCacheFile(context, resolvedUrl, ".audio")
                        if (cached != null && cached.exists() && cached.length() !in 1..MAX_REMOTE_MEDIA_BYTES) cached.delete()
                        val target = cached ?: File.createTempFile("fynx_audio_", ".audio", context.cacheDir).also { createdTemporaryFile = it }
                        if (cached?.exists() != true) downloadRemoteMedia(context, resolvedUrl, target).getOrThrow()
                        check(FynxAuthStore.accountStorageKey(context) == accountKey) { "Your account changed while the voice message was downloading." }
                        if (!playbackSession.get()) { createdTemporaryFile?.delete(); return@launch }
                        temporaryAudioFile = createdTemporaryFile
                        val next = MediaPlayer()
                        createdPlayer = next
                        player = next
                        next.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
                        next.setDataSource(target.absolutePath)
                        next.setOnPreparedListener { prepared ->
                            if (!playbackSession.get()) {
                                runCatching { prepared.release() }
                                createdTemporaryFile?.delete()
                                return@setOnPreparedListener
                            }
                            if (FynxAuthStore.accountStorageKey(context) != accountKey) {
                                runCatching { prepared.release() }
                                createdTemporaryFile?.delete()
                                temporaryAudioFile = null
                                player = null
                                loading = false
                                playing = false
                                error = "Your account changed. Reopen this conversation to play the voice message."
                                return@setOnPreparedListener
                            }
                            durationMs = prepared.duration.toLong().coerceAtLeast(0L)
                            positionMs = 0L
                            loading = false
                            prepared.start()
                            playing = true
                        }
                        next.setOnCompletionListener { completed ->
                            if (!playbackSession.get()) return@setOnCompletionListener
                            playing = false
                            positionMs = durationMs
                            runCatching { completed.seekTo(0) }
                        }
                        next.setOnErrorListener { failedPlayer, _, _ ->
                            runCatching { failedPlayer.release() }
                            createdTemporaryFile?.delete()
                            temporaryAudioFile = null
                            if (playbackSession.get()) {
                                if (player === failedPlayer) player = null
                                loading = false
                                playing = false
                                error = "Audio unavailable. Tap to retry."
                            }
                            true
                        }
                        next.prepareAsync()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        createdPlayer?.let { runCatching { it.release() } }
                        createdTemporaryFile?.delete()
                        throw cancelled
                    } catch (failure: Throwable) {
                        createdPlayer?.let { runCatching { it.release() } }
                        createdTemporaryFile?.delete()
                        if (playbackSession.get()) {
                            player = null
                            loading = false
                            playing = false
                            error = failure.message?.takeIf { it.isNotBlank() } ?: "Audio unavailable. Tap to retry."
                        }
                    }
                }
            }) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause voice message" else "Play voice message")
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Voice message", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                if (loading) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
            }
            Slider(
                value = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                onValueChange = { fraction -> isSeeking = true; if (durationMs > 0L) positionMs = (fraction * durationMs).toLong().coerceIn(0L, durationMs) },
                onValueChangeFinished = { player?.seekTo(positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()); isSeeking = false },
                enabled = player != null && durationMs > 0L && !loading,
                modifier = Modifier.fillMaxWidth().height(20.dp)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatFynxAudioTime(positionMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(error ?: formatFynxAudioTime(durationMs), style = MaterialTheme.typography.labelSmall, color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        }
    }
}
