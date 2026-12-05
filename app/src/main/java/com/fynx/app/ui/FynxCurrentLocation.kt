package com.fynx.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume

private const val FYNX_LOCATION_MAX_AGE_MS = 120_000L
private const val FYNX_LOCATION_TIMEOUT_MS = 12_000L

/**
 * Reject stale or future-dated cached/provider results. Kept pure so timestamp boundaries
 * can be covered by JVM tests without Android location services.
 */
internal fun isFynxLocationTimestampFresh(
    locationTimeMillis: Long,
    nowMillis: Long,
    maxAgeMillis: Long = FYNX_LOCATION_MAX_AGE_MS
): Boolean {
    val ageMillis = nowMillis - locationTimeMillis
    return ageMillis in 0..maxAgeMillis
}

/**
 * Prefer a fresh, one-shot location fix. A cached fix is used only on Android versions
 * without LocationManager.getCurrentLocation; callers must request foreground permission first.
 * Provider callbacks are bounded so a disabled/stalled location service cannot hang sharing.
 */
@SuppressLint("MissingPermission")
suspend fun getFynxCurrentLocation(
    context: Context,
    fineGranted: Boolean,
    coarseGranted: Boolean
): Location? {
    if (!fineGranted && !coarseGranted) return null
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        val now = System.currentTimeMillis()
        return runCatching {
            if (fineGranted) manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
        }.getOrNull()?.takeIf { isFynxLocationTimestampFresh(it.time, now) } ?: runCatching {
            manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()?.takeIf { isFynxLocationTimestampFresh(it.time, now) }
    }
    val providers = buildList {
        if (fineGranted) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }
    if (providers.isEmpty()) return null
    val executor: Executor = ContextCompat.getMainExecutor(context)
    return withTimeoutOrNull(FYNX_LOCATION_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            var index = 0
            var activeSignal: CancellationSignal? = null
            fun requestNext() {
                if (!continuation.isActive) return
                if (index >= providers.size) {
                    continuation.resume(null)
                    return
                }
                val provider = providers[index++]
                val signal = CancellationSignal()
                activeSignal = signal
                try {
                    manager.getCurrentLocation(provider, signal, executor) { location ->
                        if (!continuation.isActive) return@getCurrentLocation
                        if (location != null && isFynxLocationTimestampFresh(location.time, System.currentTimeMillis())) {
                            continuation.resume(location)
                        } else {
                            requestNext()
                        }
                    }
                } catch (_: SecurityException) {
                    requestNext()
                } catch (_: IllegalArgumentException) {
                    requestNext()
                }
            }
            continuation.invokeOnCancellation { activeSignal?.cancel() }
            requestNext()
        }
    }
}
