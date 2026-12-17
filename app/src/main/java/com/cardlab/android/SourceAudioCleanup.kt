package com.cardlab.android

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

internal data class SourceCleanupResult(val deleted: Int, val retained: Int)

/** Hash the acquired original, before conversion, and recheck it before deleting its document. */
internal fun cleanupAudioHash(input: InputStream, checkActive: () -> Unit = {}): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkActive()
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > 512L * 1024 * 1024) return null
        digest.update(buffer, 0, count)
    }
    return if (total == 0L) null else digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

internal fun verifyCleanupSource(context: Context, reference: String, expected: String,
                                 checkActive: () -> Unit): String? = try {
    val original = context.contentResolver.openInputStream(Uri.parse(reference))
    val actual = original?.use { cleanupAudioHash(it, checkActive) }
    if (actual == expected) null else "source changed or unavailable"
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    "source could not be verified"
}

/** Tree and individually selected document URIs may refer to the same provider document. */
internal fun audioDocumentKey(reference: String): String {
    // Parse only the two SAF document URI shapes; this pure identity check also
    // works in JVM tests and avoids conflating documents from different authorities.
    return runCatching {
        val uri = java.net.URI(reference)
        if (uri.scheme != "content" || uri.rawAuthority.isNullOrBlank()) return reference
        val parts = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        val id = when {
            parts.size == 2 && parts[0] == "document" -> parts[1]
            parts.size == 4 && parts[0] == "tree" && parts[2] == "document" -> parts[3]
            else -> return reference
        }
        val decoded = java.net.URLDecoder.decode(id.replace("+", "%2B"), "UTF-8")
        "${uri.rawAuthority}:$decoded"
    }.getOrDefault(reference)
}

/** Resolve only an exact direct child of the selected writable folder. */
private fun writableSourceUri(context: Context, uri: Uri, account: String): Uri? {
    val folder = AudioImportFolder(context, account)
    val tree = folder.selected() ?: return null
    if (!folder.cleanupEnabled() || tree.authority != uri.authority) return null
    val id = DocumentsContract.getDocumentId(uri)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val found = context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
        null, null, null)?.use { cursor ->
        var match = false
        while (cursor.moveToNext()) {
            if (cursor.getString(0) == id) { match = true; break }
        }
        match
    } == true
    return if (found) DocumentsContract.buildDocumentUriUsingTree(tree, id) else null
}

internal fun isCleanupAudio(mime: String, name: String): Boolean =
    mime != DocumentsContract.Document.MIME_TYPE_DIR &&
        (mime.startsWith("audio/") || name.lowercase(java.util.Locale.ROOT).substringAfterLast('.') in
            setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "webm"))

/** Delete one explicitly confirmed document only; return a safe diagnostic on failure. */
internal fun deleteSourceDocument(context: Context, reference: String, account: String, folderOnly: Boolean = false): String? {
    val original = Uri.parse(reference)
    if (!DocumentsContract.isDocumentUri(context, original)) return "not a storage document"
    return try {
        val uri = writableSourceUri(context, original, account)
            ?: if (folderOnly) return "outside selected folder" else original
        val columns = arrayOf(DocumentsContract.Document.COLUMN_FLAGS, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val failure = context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            when {
                !cursor.moveToFirst() -> "file unavailable"
                !isCleanupAudio(cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty()) -> "not recognised as audio"
                cursor.getLong(0) and DocumentsContract.Document.FLAG_SUPPORTS_DELETE.toLong() == 0L -> "provider does not support deletion"
                else -> ""
            }
        } ?: "file unavailable"
        if (failure.isNotEmpty()) failure
        else if (DocumentsContract.deleteDocument(context.contentResolver, uri)) null
        else "provider refused deletion"
    } catch (_: SecurityException) { "write permission denied" }
      catch (_: java.io.FileNotFoundException) { "file unavailable" }
      catch (_: Exception) { "storage provider error" }
}

/** Only exact-stem image sidecars, never generic cover art or directories. */
internal fun matchesCleanupThumbnail(audioName: String, imageName: String, mime: String): Boolean {
    val stem = audioName.substringBeforeLast('.', "")
    return stem.isNotBlank() && imageName.substringBeforeLast('.', "") == stem &&
        imageName.substringAfterLast('.').lowercase(java.util.Locale.ROOT) in setOf("jpg", "jpeg", "png", "webp") &&
        (mime.startsWith("image/") || mime == "application/octet-stream" || mime.isBlank())
}

/** Best effort, restricted to the explicitly writable download folder. */
internal fun deleteCleanupThumbnails(context: Context, reference: String, account: String,
                                     deleteAudio: () -> String?): Pair<String?, Int> {
    data class Child(val id: String, val name: String, val mime: String, val flags: Long)
    val plan = runCatching {
        val original = Uri.parse(reference)
        val source = writableSourceUri(context, original, account) ?: return@runCatching null
        val tree = AudioImportFolder(context, account).selected() ?: return@runCatching null
        val id = DocumentsContract.getDocumentId(source)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS)
        val rows = context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(Child(cursor.getString(0), cursor.getString(1).orEmpty(),
                cursor.getString(2).orEmpty(), cursor.getLong(3))) }
        } ?: return@runCatching null
        val audio = rows.singleOrNull { it.id == id } ?: return@runCatching null
        val stem = audio.name.substringBeforeLast('.', "")
        if (rows.any { it.id != id && isCleanupAudio(it.mime, it.name) && it.name.substringBeforeLast('.', "") == stem })
            return@runCatching null
        rows.filter { it.id != id && matchesCleanupThumbnail(audio.name, it.name, it.mime) &&
            it.flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE.toLong() != 0L }
            .map { DocumentsContract.buildDocumentUriUsingTree(tree, it.id) }
    }.getOrNull().orEmpty()
    val failure = deleteAudio()
    if (failure != null) return failure to 0
    val count = plan.count { uri ->
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
    }
    return null to count
}
