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

internal fun recoverGroupVoiceRetryPayload(
    payload: Map<String, String>,
    localFileExists: Boolean
): Map<String, String> {
    if (payload["temporaryVoiceFile"] != "true") return payload
    return if (localFileExists) {
        payload + ("deliveryState" to "failed")
    } else {
        payload + mapOf("deliveryState" to "failed", "localFileMissing" to "true")
    }
}


internal fun recoverGroupAttachmentRetryPayload(payload: Map<String, String>, attachmentFileExists: Boolean): Map<String, String> {
    if (payload["stagedAttachmentFile"] != "true") return payload
    return if (attachmentFileExists) {
        payload + ("deliveryState" to "failed") - "localFileMissing"
    } else {
        payload + mapOf("deliveryState" to "failed", "localFileMissing" to "true")
    }
}
