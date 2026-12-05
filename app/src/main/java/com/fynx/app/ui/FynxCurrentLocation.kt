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
            val signals = mutableListOf<CancellationSignal>()
            var remainingProviders = providers.size
            var completed = false

            fun finish(location: Location?) {
                if (completed || !continuation.isActive) return
                if (location != null) {
                    completed = true
                    continuation.resume(location)
                    signals.forEach { signal -> runCatching { signal.cancel() } }
                } else {
                    remainingProviders -= 1
                    if (remainingProviders <= 0) {
                        completed = true
                        continuation.resume(null)
                    }
                }
            }

            continuation.invokeOnCancellation {
                signals.forEach { signal -> runCatching { signal.cancel() } }
            }

            // Ask enabled providers concurrently. A slow GPS fix must not prevent a
            // faster network fix from being used; the first fresh result wins.
            providers.forEach { provider ->
                if (completed || !continuation.isActive) return@forEach
                val signal = CancellationSignal()
                signals += signal
                try {
                    manager.getCurrentLocation(provider, signal, executor) { location ->
                        val freshLocation = location?.takeIf {
                            isFynxLocationTimestampFresh(it.time, System.currentTimeMillis())
                        }
                        finish(freshLocation)
                    }
                } catch (_: SecurityException) {
                    finish(null)
                } catch (_: IllegalArgumentException) {
                    finish(null)
                }
            }
        }
    }
}
