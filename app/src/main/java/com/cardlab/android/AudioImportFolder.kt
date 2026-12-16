package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class FolderRecordingControls(
    val configured: Boolean,
    val refreshing: Boolean,
    val notice: String?,
    val chooseFolder: () -> Unit,
    val refresh: (Boolean) -> Unit
)

internal data class FolderAudioFile(val reference: String, val size: Long?, val modified: Long?, val name: String) {
    val key get() = audioDocumentKey(reference)
}

internal fun changedFolderAudio(files: List<FolderAudioFile>, inspected: Map<String, FolderAudioFile>,
    now: Long, explicit: Boolean): List<FolderAudioFile> = files.distinctBy(FolderAudioFile::key).filter { file ->
    val stable = file.size != 0L && (file.modified == null || now - file.modified >= 2_000L)
    stable && (inspected[file.key] != file || (explicit && (file.size == null || file.modified == null)))
}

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
    fun automaticCleanup(): Boolean = cleanupEnabled() && prefs.getBoolean("$key:auto", false)
    fun setAutomaticCleanup(enabled: Boolean) {
        require(!enabled || cleanupEnabled())
        check(prefs.edit().putBoolean("$key:auto", enabled).commit())
    }
    fun disableCleanup() {
        setAutomaticCleanup(false)
        val uri = selected() ?: return
        if (cleanupEnabled()) context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
    fun forget() {
        disableCleanup()
        prefs.edit().remove(key).apply()
    }
    suspend fun scan(): List<FolderAudioFile> = withContext(Dispatchers.IO) {
        val tree = requireNotNull(selected())
        check(AudioPicker.hasReadGrant(context, tree)) { "audio folder grant expired" }
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val results = mutableListOf<FolderAudioFile>()
        requireNotNull(context.contentResolver.query(children, columns, null, null, null)).use { cursor ->
            val sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            var inspected = 0
            while (cursor.moveToNext()) {
                ensureActive()
                check(++inspected <= 2000) { "Choose a smaller audio folder." }
                val mime = cursor.getString(1).orEmpty()
                val name = cursor.getString(2).orEmpty().lowercase(java.util.Locale.ROOT)
                if (isCleanupAudio(mime, name)) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    val size = if (sizeColumn < 0 || cursor.isNull(sizeColumn)) null else cursor.getLong(sizeColumn).takeIf { it >= 0 }
                    val modified = if (modifiedColumn < 0 || cursor.isNull(modifiedColumn)) null else cursor.getLong(modifiedColumn).takeIf { it > 0 }
                    results.add(FolderAudioFile(uri.toString(), size, modified, cursor.getString(2).orEmpty()))
                    check(results.size <= 250) { "Choose a smaller audio folder." }
                }
            }
        }
        results
    }
}
