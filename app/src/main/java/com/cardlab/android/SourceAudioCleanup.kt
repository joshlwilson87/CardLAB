package com.cardlab.android

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

internal data class SourceCleanupResult(val deleted: Int, val retained: Int)

/** Tree and individually selected document URIs may refer to the same provider document. */
internal fun cleanupDocumentKey(reference: String): String {
    val uri = Uri.parse(reference)
    return try {
        if (uri.scheme == "content" && uri.authority != null)
            "${uri.authority}:${DocumentsContract.getDocumentId(uri)}"
        else reference
    } catch (_: Exception) { reference }
}

/** Delete one explicitly confirmed document only; providers may refuse write access. */
internal fun deleteSourceDocument(context: Context, reference: String): Boolean {
    val uri = Uri.parse(reference)
    if (!DocumentsContract.isDocumentUri(context, uri)) return false
    return try {
        val columns = arrayOf(DocumentsContract.Document.COLUMN_FLAGS, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val supported = context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            cursor.moveToFirst() && cursor.getString(1)?.startsWith("audio/") == true &&
                cursor.getLong(0) and DocumentsContract.Document.FLAG_SUPPORTS_DELETE.toLong() != 0L
        } == true
        supported && DocumentsContract.deleteDocument(context.contentResolver, uri)
    } catch (_: Exception) { false }
}
