package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

object AudioPicker {
    fun intent() = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "audio/*"
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    /** Persist access before queueing work. Shared transient URIs must instead be copied immediately. */
    fun retain(context: Context, uri: Uri) {
        require(uri.scheme == "content")
        if (!hasReadGrant(context, uri)) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        check(hasReadGrant(context, uri)) { "The audio provider did not keep read access." }
    }

    fun hasReadGrant(context: Context, uri: Uri): Boolean =
        uri.scheme == "content" && context.contentResolver.persistedUriPermissions.any {
            it.isReadPermission && (it.uri == uri || (
                it.uri.authority == uri.authority &&
                    android.provider.DocumentsContract.isTreeUri(it.uri) &&
                    android.provider.DocumentsContract.isTreeUri(uri) &&
                    runCatching {
                        android.provider.DocumentsContract.getTreeDocumentId(it.uri) ==
                            android.provider.DocumentsContract.getTreeDocumentId(uri) &&
                            context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    }.getOrDefault(false)
                ))
        }

    fun selectedUris(result: Intent): List<Uri> {
        val clips = result.clipData
        return if (clips != null) (0 until clips.itemCount).mapNotNull { clips.getItemAt(it).uri }
        else listOfNotNull(result.data)
    }
}

internal suspend fun copyBounded(input: InputStream, destination: File, maxBytes: Long,
                                 total: Long?, progress: (Long, Long?) -> Unit) = withContext(Dispatchers.IO) {
    val scope = coroutineContext
    copyBoundedTransfer(input, destination, maxBytes, total, progress) { scope.ensureActive() }
}

internal fun copyBoundedTransfer(input: InputStream, destination: File, maxBytes: Long,
                                 total: Long?, progress: (Long, Long?) -> Unit,
                                 checkActive: () -> Unit = {}) {
    require(maxBytes > 0)
    require(total == null || total in 0..maxBytes)
    // Exclusive creation prevents overwriting an existing file.
    check(destination.createNewFile()) { "Working destination already exists." }
    try {
        destination.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var count = 0L
            while (true) {
                checkActive()
                val n = input.read(buffer)
                if (n < 0) break
                check(n.toLong() <= maxBytes - count) { "Audio exceeds configured size limit." }
                output.write(buffer, 0, n)
                count += n
                progress(count, total)
            }
            check(count > 0) { "Audio file is empty." }
            check(total == null || count == total) { "Audio transfer was incomplete." }
        }
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

class LocalAudioAcquisition(context: Context, private val maxBytes: Long = 512L * 1024 * 1024) : AudioAcquisitionProvider {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    override fun supports(source: AudioCandidate) =
        source.origin == AudioOrigin.LOCAL_FILE && Uri.parse(source.reference).scheme == "content"

    override suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit) =
        withContext(Dispatchers.IO) {
            require(supports(source))
            val uri = Uri.parse(source.reference)
            if (!AudioPicker.hasReadGrant(app, uri)) throw MissingAudioGrant()
            val stream = resolver.openInputStream(uri) ?: error("Cannot open selected audio.")
            stream.use { copyBounded(it, destination, maxBytes, null, progress) }
        }
}

class AndroidAudioInspector {
    suspend fun inspect(input: File): AudioMetadata = withContext(Dispatchers.IO) {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(input.absolutePath)
            check(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") {
                "Selected file does not contain readable audio."
            }
            AudioMetadata(
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            )
        } finally {
            reader.release()
        }
    }
}
