package com.cardlab.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

/** Read only the selected local recording; never fetch a remote recording for its artwork. */
@Composable
internal fun rememberLocalTrackArtwork(context: Context, candidate: AudioCandidate?): Bitmap? {
    val reference = candidate?.takeIf { it.origin == AudioOrigin.LOCAL_FILE }?.reference
    var bitmap by remember(reference) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(reference) {
        if (reference == null) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            val uri = Uri.parse(reference)
            if (uri.scheme != "content") return@withContext null
            try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val bytes = retriever.embeddedPicture ?: return@withContext null
                    if (bytes.size !in 1..(5 * 1024 * 1024)) return@withContext null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth !in 1..8000 || bounds.outHeight !in 1..8000 ||
                        bounds.outWidth.toLong() * bounds.outHeight > 25_000_000) return@withContext null
                    val options = BitmapFactory.Options()
                    while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize.coerceAtLeast(1) > 256) {
                        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                } finally { retriever.release() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }
    return bitmap
}
