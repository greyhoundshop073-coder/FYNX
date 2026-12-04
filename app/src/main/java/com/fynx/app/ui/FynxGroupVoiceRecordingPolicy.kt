package com.fynx.app.ui

internal const val MAX_GROUP_VOICE_DURATION_MS = 120_000L

internal fun groupVoiceRecordingDurationMs(
    startedAtMs: Long,
    nowMs: Long,
    pausedTotalMs: Long,
    pausedAtMs: Long
): Long {
    if (startedAtMs <= 0L) return 0L
    val currentPause = if (pausedAtMs > 0L) (nowMs - pausedAtMs).coerceAtLeast(0L) else 0L
    return (nowMs - startedAtMs - pausedTotalMs - currentPause)
        .coerceIn(0L, MAX_GROUP_VOICE_DURATION_MS)
}
