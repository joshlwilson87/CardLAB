package com.cardlab.android

import android.content.Context
import android.net.Uri
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

data class LocalCatalogResult(val candidates: List<AudioCandidate>, val unreadable: List<Uri>)

/** Accepts user-selected content URIs. The picker owner must retain read grants for later processing. */
class LocalAudioCatalog(private val context: Context) {
    suspend fun inspect(uris: List<Uri>, progress: (Int, Int) -> Unit = { _, _ -> }): LocalCatalogResult =
        withContext(Dispatchers.IO) {
            val candidates = mutableListOf<AudioCandidate>()
            val unreadable = mutableListOf<Uri>()
            uris.forEachIndexed { index, uri ->
                ensureActive()
                if (uri.scheme != "content") {
                    unreadable.add(uri)
                } else {
                    val candidate = try {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context, uri)
                            fun metadata(key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
                            val fileTitle = runCatching {
                                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                    if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
                                }
                            }.getOrNull()
                            val title = metadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: fileTitle
                            val artist = metadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                            val duration = metadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it >= 0 }
                            if (title.isNullOrBlank() || metadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") null
                            else AudioCandidate(title, listOfNotNull(artist), duration, AudioOrigin.LOCAL_FILE, uri.toString(),
                                fileTitle = fileTitle)
                        } finally { retriever.release() }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (candidate == null) unreadable.add(uri) else candidates.add(candidate)
                }
                progress(index + 1, uris.size)
            }
            LocalCatalogResult(candidates, unreadable)
        }
}
