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


data class FynxStagedGroupAttachment(val file: java.io.File, val metadata: FynxAttachmentMetadata)

suspend fun stageFynxGroupAttachment(
    context: Context,
    groupId: String,
    sourceUri: Uri,
    fallbackMimeType: String,
    expectedAccountKey: String?
): Result<FynxStagedGroupAttachment> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    var staged: java.io.File? = null
    try {
        val accountKey = expectedAccountKey?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Sign in before sending an attachment.")
        check(FynxAuthStore.accountStorageKey(context) == accountKey) {
            "Your account changed. Select the attachment again."
        }
        val metadata = fynxReadAttachmentMetadata(context, sourceUri, fallbackMimeType)
        val accountSegment = fynxAccountCacheSegment("$accountKey:$groupId")
        val directory = java.io.File(context.filesDir, "fynx_group_outbox_$accountSegment")
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("Attachment storage is unavailable.")
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(metadata.mimeType)
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) } ?: "bin"
        val pendingFiles = directory.listFiles()?.filter { it.isFile }.orEmpty()
        val pendingBytes = pendingFiles.sumOf { it.length() }
        if (pendingFiles.size >= 20 || pendingBytes >= 100L * 1024L * 1024L) {
            throw IllegalStateException("This group already has many attachments waiting to send. Retry or remove an older failed attachment first.")
        }
        val targetFile = java.io.File(directory, java.util.UUID.randomUUID().toString() + "." + extension)
        staged = targetFile
        val input = if (sourceUri.scheme.equals("file", true)) {
            sourceUri.path?.let { java.io.File(it).inputStream() }
        } else context.contentResolver.openInputStream(sourceUri)
        if (input == null) throw IllegalStateException("The selected attachment could not be read.")
        input.use { source ->
            targetFile.outputStream().use { destination ->
                val buffer = ByteArray(16 * 1024)
                var total = pendingBytes
                var copied = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    copied += count
                    if (total > 100L * 1024L * 1024L) throw IllegalStateException("Pending group attachments have reached the 100 MB storage limit.")
                    if (copied > 12L * 1024L * 1024L) throw IllegalArgumentException("Attachment exceeds the 12 MB limit.")
                    destination.write(buffer, 0, count)
                }
            }
        }
        if (targetFile.length() !in 1L..(12L * 1024L * 1024L)) {
            throw IllegalArgumentException("The selected attachment is empty or too large.")
        }
        check(FynxAuthStore.accountStorageKey(context) == accountKey) {
            "Your account changed while the attachment was being saved. Please select it again."
        }
        Result.success(FynxStagedGroupAttachment(targetFile, metadata.copy(byteSize = targetFile.length())))
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        staged?.delete()
        throw cancelled
    } catch (failure: Throwable) {
        staged?.delete()
        Result.failure(failure)
    }
}
