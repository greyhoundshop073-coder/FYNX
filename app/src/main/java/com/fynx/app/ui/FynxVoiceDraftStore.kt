package com.fynx.app.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File
import org.json.JSONObject

internal object FynxVoiceDraftStore {
    data class Draft(val file: File, val durationMs: Long)

    private const val PREFS = "fynx_voice_drafts"

    private fun key(context: Context, conversationKey: String): String? {
        val account = FynxAuthStore.accountStorageKey(context)?.takeIf { it.isNotBlank() } ?: return null
        val conversation = conversationKey.trim().removePrefix("@").lowercase().takeIf { it.isNotBlank() } ?: return null
        return "private_${fynxAccountCacheSegment(account)}_${fynxAccountCacheSegment(conversation)}"
    }

    fun save(context: Context, conversationKey: String, file: File, durationMs: Long): Boolean {
        val storageKey = key(context, conversationKey) ?: return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(storageKey, JSONObject()
                .put("path", file.absolutePath)
                .put("durationMs", durationMs.coerceIn(0L, 120_000L))
                .put("updatedAt", System.currentTimeMillis())
                .toString())
            .commit()
    }

    fun updateDuration(context: Context, conversationKey: String, file: File?, durationMs: Long) {
        val storageKey = key(context, conversationKey) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(storageKey, null) ?: return
        runCatching {
            val value = JSONObject(raw)
            if (file != null && value.optString("path") != file.absolutePath) return
            value.put("durationMs", durationMs.coerceIn(0L, 120_000L))
            value.put("updatedAt", System.currentTimeMillis())
            prefs.edit().putString(storageKey, value.toString()).apply()
        }
    }

    fun load(context: Context, conversationKey: String): Draft? {
        val storageKey = key(context, conversationKey) ?: return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(storageKey, null) ?: return null
        val draft = runCatching {
            val value = JSONObject(raw)
            val file = File(value.optString("path"))
            val storedDuration = value.optLong("durationMs").coerceIn(0L, 120_000L)
            if (!file.isFile || file.length() < 1024L) return@runCatching null
            val measuredDuration = runCatching {
                MediaMetadataRetriever().let { retriever ->
                    try {
                        retriever.setDataSource(file.absolutePath)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    } finally {
                        retriever.release()
                    }
                }
            }.getOrNull()
            val duration = (measuredDuration ?: storedDuration).coerceIn(0L, 120_000L)
            if (duration < 300L) null else Draft(file, duration)
        }.getOrNull()
        if (draft == null) {
            prefs.edit().remove(storageKey).apply()
        }
        return draft
    }

    fun clear(context: Context, conversationKey: String) {
        val storageKey = key(context, conversationKey) ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(storageKey).apply()
    }
}
