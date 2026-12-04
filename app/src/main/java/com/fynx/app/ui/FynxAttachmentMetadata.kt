package com.fynx.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

data class FynxAttachmentMetadata(
    val displayName: String,
    val mimeType: String,
    val byteSize: Long?
) {
    fun toMessagePayload(): Map<String, String> = buildMap {
        put("attachmentFileName", displayName)
        put("attachmentMimeType", mimeType)
        byteSize?.takeIf { it > 0L }?.let { put("attachmentByteSize", it.toString()) }
    }
}

fun fynxReadAttachmentMetadata(context: Context, uri: Uri, fallbackMimeType: String? = null): FynxAttachmentMetadata {
    var name: String? = null
    var size: Long? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex).takeIf { it > 0L }
            }
        }
    }
    val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?')
    val safeName = (name ?: fallbackName ?: "Attachment")
        .replace(Regex("[\\\\/\\u0000-\\u001f\\u007f]"), "_")
        .trim()
        .take(180)
        .ifBlank { "Attachment" }
    val mime = (context.contentResolver.getType(uri) ?: fallbackMimeType)
        ?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(safeName.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
    return FynxAttachmentMetadata(safeName, mime, size)
}
