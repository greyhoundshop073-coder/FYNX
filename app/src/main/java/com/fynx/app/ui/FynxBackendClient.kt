package com.fynx.app.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import org.json.JSONObject

object FynxBackendClient {
    // Instrumentation-only seam. Null in production; keeps transport recovery tests local.
    @Volatile
    internal var requestExecutorForTests: (suspend (Context, String, String, String?, String?) -> String)? = null

    private const val PREFS = "fynx_backend"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_BASE_URL_EXPLICIT = "base_url_explicit"
    private const val LEGACY_ACCESS_TOKEN = "access_token"
    private const val DEBUG_TEST_BASE_URL = "https://br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech"
    private const val MAX_IDEMPOTENT_RETRIES = 2
    private const val RETRY_DELAY_MS = 750L
    private const val NETWORK_VALIDATION_WAIT_MS = 6_000L
    private const val NETWORK_VALIDATION_POLL_MS = 500L
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    // Gemini may take longer than ordinary API calls; keep the mobile request alive beyond the server's 45s provider deadline.
    private const val AI_RESPONSE_READ_TIMEOUT_MS = 90_000
    private const val WEAK_CONNECT_TIMEOUT_MS = 20_000
    private const val WEAK_READ_TIMEOUT_MS = 45_000
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val MAX_CONCURRENT_REQUESTS = 6
    private const val MAX_WEAK_CONCURRENT_REQUESTS = 2

    private val requestSemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
    private val weakRequestSemaphore = Semaphore(MAX_WEAK_CONCURRENT_REQUESTS)
    data class DownloadedMedia(val contentType: String?, val byteCount: Long)

    fun isAccessDeniedOrMissing(error: Throwable): Boolean {
        val httpError = generateSequence(error) { it.cause }
            .filterIsInstance<FynxHttpException>()
            .firstOrNull()
        return httpError?.status == 403 || httpError?.status == 404
    }

    internal fun isNeonTestingBackendUrl(value: String): Boolean =
        runCatching { URL(value.trim()).host.equals("br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech", ignoreCase = true) }
            .getOrDefault(false)

    fun availability(context: Context): FynxBackendAvailability = if (baseUrl(context).isBlank()) FynxBackendAvailability.DISABLED else FynxBackendAvailability.CONFIGURED
    fun baseUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_BASE_URL, null)?.trim()?.trimEnd('/')
        val normalized = stored?.trimEnd('/')?.takeIf { it.isNotBlank() }
        val isDebuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

        // The canonical FYNX app now uses the deployed Neon Function API.
        // Migrate saved Railway/Render endpoints so existing installations do not
        // keep calling an offline service after updating the app.
        val retiredBackendUrls = setOf(
            "https://fynx-backend-testing-testing.up.railway.app",
            "https://ai-creative-studio-572v.onrender.com"
        )
        if (normalized in retiredBackendUrls) {
            // Persist the replacement URL, not just return it for this request.
            // Otherwise each app start can rediscover the retired host, and callers
            // inspecting preferences still see no migrated endpoint.
            val replacementUrl = if (isDebuggable) DEBUG_TEST_BASE_URL else com.fynx.app.BuildConfig.FYNX_PRODUCTION_BASE_URL
            prefs.edit()
                .putString(KEY_BASE_URL, replacementUrl)
                .putBoolean(KEY_BASE_URL_EXPLICIT, false)
                .apply()
            return replacementUrl
        }

        if (isDebuggable) {
            // Only honor a debug override when this version explicitly configured it.
            val explicitlyConfigured = prefs.getBoolean(KEY_BASE_URL_EXPLICIT, false)
            val safeExplicitOverride = explicitlyConfigured &&
                normalized != null &&
                normalized != DEBUG_TEST_BASE_URL
            if (safeExplicitOverride) return checkNotNull(normalized)
            if (normalized != DEBUG_TEST_BASE_URL || !explicitlyConfigured) {
                prefs.edit()
                    .putString(KEY_BASE_URL, DEBUG_TEST_BASE_URL)
                    .putBoolean(KEY_BASE_URL_EXPLICIT, false)
                    .apply()
            }
            return DEBUG_TEST_BASE_URL
        }

        // Release builds never fall back to the testing API. A custom HTTPS endpoint
        // may be explicitly configured, but the known Neon test endpoint is rejected.
        val configuredProductionUrl = normalized ?: com.fynx.app.BuildConfig.FYNX_PRODUCTION_BASE_URL.trimEnd('/')
        return configuredProductionUrl.takeUnless(::isNeonTestingBackendUrl).orEmpty()
    }
    fun configureBaseUrl(context: Context, value: String) { val normalized = value.trim().trimEnd('/'); require(normalized.isBlank() || normalized.startsWith("https://")) { "FYNX backend must use HTTPS." }; context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BASE_URL, normalized).putBoolean(KEY_BASE_URL_EXPLICIT, true).apply() }
    fun saveAccessToken(context: Context, token: String?) { if (token.isNullOrBlank()) { FynxAuthStore.clear(context); return }; FynxSecureTokenStore.save(context, token) }
    fun accessToken(context: Context): String? = FynxSecureTokenStore.load(context) ?: migrateLegacyAccessToken(context)
    fun hasAccessToken(context: Context): Boolean = accessToken(context) != null
    fun isNetworkAvailable(context: Context): Boolean = hasNetwork(context)
    fun isUnauthorizedFailure(error: Throwable): Boolean = generateSequence(error) { it.cause }.any { it is FynxUnauthorizedException }

    /** Only transport failures and explicitly retryable HTTP statuses may enter the offline outbox. */
    internal fun isOfflineQueueableHttpStatus(status: Int): Boolean =
        status in setOf(408, 425, 429, 500, 502, 503, 504)

    internal fun isNetworkUnavailableFailure(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.any { current ->
            current is FynxNetworkUnavailableException ||
                current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketException ||
                current is SocketTimeoutException ||
                current is InterruptedIOException
        }

    internal fun isOfflineQueueableFailure(error: Throwable?): Boolean {
        var current = error
        while (current != null) {
            when (current) {
                is FynxUnauthorizedException -> return false
                is FynxHttpException -> return isOfflineQueueableHttpStatus(current.status)
                is FynxNetworkUnavailableException,
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                is SocketException,
                is SocketTimeoutException,
                is InterruptedIOException -> return true
            }
            current = current.cause
        }
        return false
    }
    suspend fun health(context: Context): Result<String> = get(context, "/health")
    suspend fun get(context: Context, path: String): Result<String> = request(context, "GET", path, null)
    suspend fun postJson(context: Context, path: String, body: String): Result<String> = request(context, "POST", path, body)
    internal suspend fun postJsonForSession(context: Context, path: String, body: String, sessionToken: String?): Result<String> =
        request(context, "POST", path, body, sessionToken, useRequestTokenOverride = true)
    internal suspend fun postJsonIdempotentForSession(context: Context, path: String, body: String, sessionToken: String?): Result<String> =
        request(context, "POST", path, body, sessionToken, useRequestTokenOverride = true, retrySafePost = true)

    /** Upload bytes to a short-lived FYNX-issued object-storage URL without forwarding the user's bearer token. */
    internal suspend fun putSignedMedia(
        context: Context,
        signedUrl: String,
        mimeType: String,
        bytes: ByteArray,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            require(bytes.isNotEmpty()) { "The selected media is empty." }
            require(bytes.size <= 12 * 1024 * 1024) { "Media is too large. Maximum size is 12 MB." }
            val target = URL(signedUrl.trim())
            require(target.protocol.equals("https", true) && isTrustedObjectStorageHost(target.host)) {
                "FYNX upload URL is not a trusted object-storage endpoint."
            }
            val normalizedMime = mimeType.trim().lowercase()
            require(Regex("^(image/(jpeg|png|webp|gif)|video/(mp4|webm|quicktime)|audio/(mp4|mpeg|aac|x-m4a|wav))$").matches(normalizedMime)) {
                "Unsupported media type."
            }
            awaitValidatedNetwork(context)
            var attempt = 0
            var completed: Result<Unit>? = null
            while (completed == null) {
                try {
                    requestSemaphore.withPermit {
                        if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK) {
                            weakRequestSemaphore.withPermit { putSignedMediaOnce(context, target, normalizedMime, bytes, onProgress) }
                        } else {
                            putSignedMediaOnce(context, target, normalizedMime, bytes, onProgress)
                        }
                    }
                    completed = Result.success(Unit)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (!isRetryableFailure(error) || attempt >= MAX_IDEMPOTENT_RETRIES) {
                        completed = Result.failure(error)
                    } else {
                        attempt++
                        awaitValidatedNetwork(context)
                        delay(RETRY_DELAY_MS * attempt)
                    }
                }
            }
            checkNotNull(completed)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }
    suspend fun postJsonStream(context: Context, path: String, body: String, onEvent: suspend (String) -> Unit): Result<String> {
        // Capture the initiating account before the IO dispatcher can resume this request.
        val requestToken = if (isPublicAuthPath(path)) null else accessToken(context)
        return withContext(Dispatchers.IO) {
            try {
                val root = baseUrl(context)
                require(root.isNotBlank()) { "FYNX backend is not configured." }
                require(root.startsWith("https://")) { "FYNX backend must use HTTPS." }
                require(path.startsWith("/")) { "Backend path must start with /." }
                awaitValidatedNetwork(context)
                val response = requestSemaphore.withPermit {
                    if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK) {
                        weakRequestSemaphore.withPermit { executeStreamingRequest(context, root, path, body, requestToken, onEvent) }
                    } else {
                        executeStreamingRequest(context, root, path, body, requestToken, onEvent)
                    }
                }
                Result.success(response)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Result.failure(error)
            }
        }
    }
    suspend fun patchJson(context: Context, path: String, body: String): Result<String> = request(context, "PATCH", path, body)
    suspend fun delete(context: Context, path: String): Result<String> = request(context, "DELETE", path, null)
    suspend fun currentUserId(context: Context): Result<String> = get(context, "/api/me").mapCatching { raw -> JSONObject(raw).getJSONObject("user").getString("id") }

    suspend fun downloadToFile(context: Context, mediaUrl: String, destination: File, maxBytes: Long = 12L * 1024L * 1024L): Result<DownloadedMedia> {
        val requestToken = accessToken(context)
        return withContext(Dispatchers.IO) {
            try {
                val root = baseUrl(context).trimEnd('/'); require(root.startsWith("https://")) { "FYNX backend must use HTTPS." }; val candidate = mediaUrl.trim(); require(candidate.isNotBlank()) { "Media URL is empty." }
                val absoluteUrl = if (candidate.startsWith("http://") || candidate.startsWith("https://")) candidate else { require(candidate.startsWith("/")) { "Media path must start with /." }; root + candidate }
                val target = URL(absoluteUrl); val configured = URL(root); require(target.protocol.equals("https", true)) { "FYNX media must use HTTPS." }; require(target.host.equals(configured.host, true)) { "FYNX media host is not trusted." }
                awaitValidatedNetwork(context); val parent = destination.parentFile ?: throw IOException("Media destination has no parent directory"); if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) throw IOException("Unable to create media destination directory")
                val temporary = File(parent, ".${destination.name}.part"); var attempt = 0; var completed: Result<DownloadedMedia>? = null
                while (completed == null) {
                    try {
                        val result: DownloadedMedia = requestSemaphore.withPermit { if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK) weakRequestSemaphore.withPermit { downloadOnce(context, target, temporary, maxBytes, requestToken) } else downloadOnce(context, target, temporary, maxBytes, requestToken) }
                        if (destination.exists() && !destination.delete()) throw IOException("Unable to replace downloaded media"); if (!temporary.renameTo(destination)) throw IOException("Unable to finalize downloaded media"); completed = Result.success(result)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        temporary.delete(); if (!isRetryableFailure(error) || attempt >= MAX_IDEMPOTENT_RETRIES) completed = Result.failure(error) else { attempt++; awaitValidatedNetwork(context); delay(RETRY_DELAY_MS * attempt) }
                    }
                }
                checkNotNull(completed)
            } catch (error: Exception) { if (error is CancellationException) throw error; Result.failure(error) }
        }
    }

    internal fun isTrustedObjectStorageHost(host: String): Boolean {
        val normalized = host.trim()
        val r2 = Regex("^(?:[a-z0-9][a-z0-9-]{1,61}[a-z0-9]\\.)?[0-9a-f]{32}\\.r2\\.cloudflarestorage\\.com$", RegexOption.IGNORE_CASE).matches(normalized)
        val neon = Regex("^[a-z0-9][a-z0-9-]{1,62}\\.storage\\.c-[a-z0-9-]+\\.[a-z0-9-]+\\.aws\\.neon\\.tech$", RegexOption.IGNORE_CASE).matches(normalized)
        return r2 || neon
    }

    private suspend fun downloadOnce(
        context: Context,
        target: URL,
        temporary: File,
        maxBytes: Long,
        requestToken: String?
    ): DownloadedMedia {
        val weakNetwork = FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK
        fun openConnection(url: URL, includeFynxToken: Boolean): HttpURLConnection =
            (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = if (weakNetwork) WEAK_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
                readTimeout = if (weakNetwork) WEAK_READ_TIMEOUT_MS else READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "image/*,video/*,audio/*,*/*")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("Connection", "close")
                setRequestProperty("User-Agent", "FYNX-Android/1")
                if (includeFynxToken) requestToken?.let { setRequestProperty("Authorization", "Bearer $it") }
            }

        var connection = openConnection(target, true)
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { connection.disconnect() }
        try {
            var status = connection.responseCode
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                if (shouldClearRejectedAccessToken(requestToken, accessToken(context))) FynxAuthStore.clear(context)
                throw FynxUnauthorizedException()
            }

            // FYNX authorizes the media request first, then redirects to a short-lived
            // signed Neon/R2 URL. Never forward the FYNX bearer token to object storage.
            if (status == HttpURLConnection.HTTP_MOVED_TEMP) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                require(location.isNotBlank()) { "FYNX media redirect did not include a location." }
                val signedTarget = URL(location)
                require(signedTarget.protocol.equals("https", true) && isTrustedObjectStorageHost(signedTarget.host)) {
                    "FYNX media redirect is not a trusted object-storage endpoint."
                }
                connection.disconnect()
                connection = openConnection(signedTarget, false)
                status = connection.responseCode
            }

            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            if (status !in 200..299) {
                throw FynxHttpException(status, stream?.use { it.bufferedReader().readText().take(600) }.orEmpty())
            }
            val declaredLength = connection.contentLengthLong
            require(declaredLength < 0L || declaredLength <= maxBytes) { "FYNX media is too large" }
            temporary.delete()
            var total = 0L
            stream?.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IOException("FYNX media is too large")
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            } ?: throw IOException("FYNX media response was empty")
            if (total <= 0L || temporary.length() != total) throw IOException("FYNX media download was incomplete")
            return DownloadedMedia(connection.contentType?.substringBefore(';')?.trim()?.lowercase(), total)
        } finally {
            cancellationHandle.dispose()
            connection.disconnect()
        }
    }

    private suspend fun putSignedMediaOnce(context: Context, target: URL, mimeType: String, bytes: ByteArray, onProgress: (Float) -> Unit) {
        val weakNetwork = FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK
        val connection = (target.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = if (weakNetwork) WEAK_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
            readTimeout = if (weakNetwork) WEAK_READ_TIMEOUT_MS else READ_TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = false
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Content-Type", mimeType)
            setRequestProperty("Cache-Control", "private, max-age=60")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Connection", "close")
            setRequestProperty("User-Agent", "FYNX-Android/1")
        }
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { connection.disconnect() }
        try {
            connection.outputStream.use { output ->
                val chunkSize = 32 * 1024
                var offset = 0
                onProgress(0f)
                while (offset < bytes.size) {
                    val count = minOf(chunkSize, bytes.size - offset)
                    output.write(bytes, offset, count)
                    offset += count
                    onProgress(offset.toFloat() / bytes.size.toFloat())
                }
                output.flush()
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val body = connection.errorStream?.use { it.bufferedReader().readText().take(600) }.orEmpty()
                throw FynxHttpException(status, body)
            }
        } finally {
            cancellationHandle.dispose()
            connection.disconnect()
        }
    }


    private suspend fun request(
        context: Context,
        method: String,
        path: String,
        body: String?,
        requestTokenOverride: String? = null,
        useRequestTokenOverride: Boolean = false,
        retrySafePost: Boolean = false
    ): Result<String> {
        // Snapshot before IO dispatch unless a longer user journey explicitly supplies
        // the session token captured at its entry point.
        val requestToken = if (useRequestTokenOverride) requestTokenOverride else if (isPublicAuthPath(path)) null else accessToken(context)
        return withContext(Dispatchers.IO) {
            try {
                val root = baseUrl(context); require(root.isNotBlank()) { "FYNX backend is not configured." }; require(root.startsWith("https://")) { "FYNX backend must use HTTPS." }; require(path.startsWith("/")) { "Backend path must start with /." }
                val testExecutor = requestExecutorForTests
                if (testExecutor == null) awaitValidatedNetwork(context)
                var attempt = 0; var completed: Result<String>? = null
                while (completed == null) {
                    try {
                        val response: String = if (testExecutor != null) {
                            testExecutor(context, method, path, body, requestToken)
                        } else {
                            requestSemaphore.withPermit { if (FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK) weakRequestSemaphore.withPermit { executeRequest(context, root, method, path, body, requestToken) } else executeRequest(context, root, method, path, body, requestToken) }
                        }
                        completed = Result.success(response)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        val retryable = method == "GET" || method == "DELETE" || (method == "POST" && retrySafePost)
                        if (!retryable || !isRetryableFailure(error) || attempt >= MAX_IDEMPOTENT_RETRIES) completed = Result.failure(error) else { attempt++; delay(RETRY_DELAY_MS * attempt); awaitValidatedNetwork(context) }
                    }
                }
                checkNotNull(completed)
            } catch (error: Exception) { if (error is CancellationException) throw error; Result.failure(error) }
        }
    }

    internal fun shouldClearRejectedAccessToken(rejectedToken: String?, currentToken: String?): Boolean =
        !rejectedToken.isNullOrBlank() && rejectedToken == currentToken

    internal fun isRequestSessionCurrent(
        expectedAccountKey: String?,
        currentAccountKey: String?,
        expectedToken: String?,
        currentToken: String?
    ): Boolean = !expectedAccountKey.isNullOrBlank() &&
        expectedAccountKey == currentAccountKey && expectedToken == currentToken

    private suspend fun awaitValidatedNetwork(context: Context) { if (hasNetwork(context)) return; var waited = 0L; while (waited < NETWORK_VALIDATION_WAIT_MS) { delay(NETWORK_VALIDATION_POLL_MS); waited += NETWORK_VALIDATION_POLL_MS; if (hasNetwork(context)) return }; throw FynxNetworkUnavailableException() }
    private fun isPublicAuthPath(path: String): Boolean =
        path == "/health" ||
            path == "/ready" ||
            path == "/api/auth/login" ||
            path == "/api/auth/register" ||
            path == "/api/auth/email/verify" ||
            path == "/api/auth/email/verification/resend" ||
            path == "/api/auth/password-reset/request" ||
            path == "/api/auth/password-reset/confirm"
    private suspend fun executeStreamingRequest(
        context: Context,
        root: String,
        path: String,
        body: String,
        requestToken: String?,
        onEvent: suspend (String) -> Unit
    ): String {
        val weakNetwork = FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK
        val token = requestToken
        val connection = (URL(root + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = if (weakNetwork) WEAK_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
            readTimeout = AI_RESPONSE_READ_TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Connection", "close")
            setRequestProperty("User-Agent", "FYNX-Android/1")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { connection.disconnect() }
        try {
            val payload = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                if (shouldClearRejectedAccessToken(token, accessToken(context))) FynxAuthStore.clear(context)
                throw FynxUnauthorizedException()
            }
            if (status !in 200..299) {
                val errorBody = connection.errorStream?.use { input ->
                    val output = StringBuilder()
                    val buffer = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0 || total >= 600) break
                        val accepted = minOf(count, 600 - total)
                        output.append(String(buffer, 0, accepted, Charsets.UTF_8))
                        total += accepted
                    }
                    output.toString()
                }.orEmpty()
                throw FynxHttpException(status, errorBody)
            }

            // Older backends may ignore Accept: text/event-stream. Preserve the
            // previous JSON response contract instead of turning that into a hard failure.
            if (!connection.contentType.orEmpty().contains("text/event-stream", ignoreCase = true)) {
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                connection.inputStream.use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_RESPONSE_BYTES) throw IOException("FYNX AI response is too large.")
                        output.write(buffer, 0, count)
                    }
                }
                return output.toString(Charsets.UTF_8.name())
            }

            var totalBytes = 0
            var lastEvent: String? = null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val eventData = line.removePrefix("data:").trimStart()
                    if (eventData.isBlank() || eventData == "[DONE]") continue
                    totalBytes += eventData.toByteArray(Charsets.UTF_8).size
                    if (totalBytes > MAX_RESPONSE_BYTES) throw IOException("FYNX AI stream is too large.")
                    lastEvent = eventData
                    onEvent(eventData)
                }
            }
            return lastEvent ?: throw IOException("FYNX AI stream ended without a completed response.")
        } finally {
            cancellationHandle.dispose()
            connection.disconnect()
        }
    }

    private suspend fun executeRequest(context: Context, root: String, method: String, path: String, body: String?, requestToken: String?): String {
        val weakNetwork = FynxNetworkQuality.current(context) == FynxNetworkQuality.Level.WEAK
        val connection = (URL(root + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = if (weakNetwork) WEAK_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
            readTimeout = when {
                path.startsWith("/api/assistant/conversations/") && path.endsWith("/message") -> AI_RESPONSE_READ_TIMEOUT_MS
                weakNetwork -> WEAK_READ_TIMEOUT_MS
                else -> READ_TIMEOUT_MS
            }
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Connection", "close")
            setRequestProperty("User-Agent", "FYNX-Android/1")
            requestToken?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { connection.disconnect() }
        try {
            if (body != null) { val payload = body.toByteArray(Charsets.UTF_8); connection.doOutput = true; connection.setFixedLengthStreamingMode(payload.size); connection.setRequestProperty("Content-Type", "application/json; charset=utf-8"); connection.outputStream.use { it.write(payload) } }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { input -> val output = StringBuilder(); val buffer = ByteArray(16 * 1024); var total = 0; while (true) { val count = input.read(buffer); if (count < 0) break; total += count; if (total > MAX_RESPONSE_BYTES) throw IOException("FYNX backend response is too large"); output.append(String(buffer, 0, count, Charsets.UTF_8)) }; output.toString() }.orEmpty()
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                // A local saved-device session may have no server token yet. A tokenless 401
                // must not erase that local session; clear only a token the server rejected.
                if (shouldClearRejectedAccessToken(requestToken, accessToken(context))) FynxAuthStore.clear(context)
                throw FynxUnauthorizedException()
            }
            if (status !in 200..299) throw FynxHttpException(status, response)
            return response
        } finally { cancellationHandle.dispose(); connection.disconnect() }
    }

    /** INTERNET means a usable transport may exist while Android is still validating it. Let the request itself prove reachability. */
    private fun hasNetwork(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = manager.activeNetwork
        if (active != null) {
            val capabilities = manager.getNetworkCapabilities(active)
            if (capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return true
        }
        return manager.allNetworks.any { network ->
            if (network == active) return@any false
            val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    private fun isRetryableFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is FynxHttpException) {
                if (current.status in setOf(408, 425, 429, 500, 502, 503, 504)) return true
                current = current.cause
                continue
            }
            if (current is SocketTimeoutException || current is ConnectException ||
                current is UnknownHostException || current is IOException) return true
            current = current.cause
        }
        return false
    }
    private fun migrateLegacyAccessToken(context: Context): String? { val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); val legacy = prefs.getString(LEGACY_ACCESS_TOKEN, null)?.takeIf { it.isNotBlank() } ?: return null; return runCatching { FynxSecureTokenStore.save(context, legacy); prefs.edit().remove(LEGACY_ACCESS_TOKEN).apply(); legacy }.getOrNull() }
    private class FynxNetworkUnavailableException : IOException("FYNX network connection is unavailable")
    private class FynxUnauthorizedException : IOException("FYNX session expired")
    private class FynxHttpException(val status: Int, body: String) : IOException("FYNX backend returned HTTP $status${body.takeIf { it.isNotBlank() }?.let { ": ${it.take(600)}" } ?: ""}")
}