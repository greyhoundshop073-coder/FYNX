package com.fynx.app.ui

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Durable, account-scoped local drafts for private and group conversations.
 *
 * The caller must use the same canonical conversation key that it passes to
 * FynxChatStore (for example a normalized peer username or "group_<id>").
 * Draft values are kept in app-private SharedPreferences and are never logged.
 *
 * Writes use commit() so a successful return means the value has been handed
 * to persistent storage before the caller reports the draft as saved. Callers
 * that save on every keystroke should debounce and perform writes off the main
 * thread; also save when the composer loses focus or the conversation closes.
 */
internal object FynxChatDraftStore {
    private const val PREFS_PREFIX = "fynx_chat_drafts_"
    private const val DRAFT_PREFIX = "draft_"

    /** Notifies the Chat directory after a composer draft changes. */
    val updates = MutableSharedFlow<String>(extraBufferCapacity = 64)

    @Synchronized
    fun load(context: Context, conversationKey: String): String? {
        val key = draftKey(conversationKey) ?: return null
        return preferences(context)?.getString(key, null)
    }

    @Synchronized
    fun hasDraft(context: Context, conversationKey: String): Boolean =
        !load(context, conversationKey).isNullOrBlank()

    @Synchronized
    fun save(context: Context, conversationKey: String, draft: String): Boolean {
        val key = draftKey(conversationKey) ?: return false
        val prefs = preferences(context) ?: return false
        val editor = prefs.edit()
        if (draft.isBlank()) {
            editor.remove(key)
        } else {
            editor.putString(key, draft)
        }
        val saved = editor.commit()
        if (saved) updates.tryEmit(conversationKey.trim().removePrefix("@").lowercase())
        return saved
    }

    @Synchronized
    fun clear(context: Context, conversationKey: String): Boolean {
        val key = draftKey(conversationKey) ?: return false
        val prefs = preferences(context) ?: return false
        val cleared = prefs.edit().remove(key).commit()
        if (cleared) updates.tryEmit(conversationKey.trim().removePrefix("@").lowercase())
        return cleared
    }

    private fun preferences(context: Context): SharedPreferences? {
        val account = FynxAuthStore.accountStorageKey(context)
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return context.getSharedPreferences(PREFS_PREFIX + digest(account), Context.MODE_PRIVATE)
    }

    private fun draftKey(conversationKey: String): String? {
        val normalized = conversationKey.trim().removePrefix("@").lowercase()
        if (normalized.isEmpty()) return null
        return DRAFT_PREFIX + digest(normalized)
    }

    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}
