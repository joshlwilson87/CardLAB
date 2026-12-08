package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Explicitly selected folder, read-only by default; optional cleanup write access. No broad storage permission or recursive scan. */
internal class AudioImportFolder(private val context: Context, account: String) {
    private val prefs = context.getSharedPreferences("audio_import_folders", Context.MODE_PRIVATE)
    private val key = "folder:$account"
    fun selected(): Uri? = prefs.getString(key, null)?.let(Uri::parse)
    fun select(uri: Uri) {
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri))
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uri != selected()) disableCleanup()
        check(prefs.edit().putString(key, uri.toString()).commit())
    }
    fun enableCleanup(uri: Uri) {
        require(uri == selected()) { "Choose the same saved audio folder." }
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        check(cleanupEnabled()) { "The provider did not retain write access." }
    }
    fun cleanupEnabled(): Boolean = context.contentResolver.persistedUriPermissions.any {
        it.uri == selected() && it.isWritePermission
    }
    fun disableCleanup() {
        val uri = selected() ?: return
        if (cleanupEnabled()) context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
    fun forget() {
        disableCleanup()
        prefs.edit().remove(key).apply()
    }
    suspend fun scan(): List<Uri> = withContext(Dispatchers.IO) {
        val tree = requireNotNull(selected())
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val results = mutableListOf<Uri>()
        requireNotNull(context.contentResolver.query(children, columns, null, null, null)).use { cursor ->
            var inspected = 0
            while (cursor.moveToNext()) {
                check(++inspected <= 2000) { "Choose a smaller audio folder." }
                val mime = cursor.getString(1).orEmpty()
                val name = cursor.getString(2).orEmpty().lowercase(java.util.Locale.ROOT)
                if (mime.startsWith("audio/") || (mime != DocumentsContract.Document.MIME_TYPE_DIR &&
                    name.substringAfterLast('.') in setOf("mp3","m4a","aac","wav","flac","ogg","opus","webm"))) {
                    results.add(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)))
                    check(results.size <= 250) { "Choose a smaller audio folder." }
                }
            }
        }
        results
    }
}
