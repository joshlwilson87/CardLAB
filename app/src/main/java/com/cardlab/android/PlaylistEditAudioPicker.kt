package com.cardlab.android

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Temporary import files are owned by this adapter and removed after consumption. */
@Composable
internal fun rememberPlaylistEditAudioPicker(
    preparation: AudioPreparation
): PlaylistEditAudioPicker {
    val context = LocalContext.current.applicationContext
    var pending by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        pending?.complete(it)
    }
    DisposableEffect(Unit) {
        onDispose { pending?.cancel() }
    }
    return { report, consume ->
        check(pending == null)
        val result = CompletableDeferred<Uri?>()
        pending = result
        try {
            launcher.launch(arrayOf("audio/*"))
            val uri = result.await()
            if (uri != null) {
                val directory = withContext(Dispatchers.IO) {
                    java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "playlist-edit-").toFile()
                }
                try {
                    val input = File(directory, "source")
                    report(PlaylistEditProgress("Copying selected audio…"))
                    val displayName = withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openInputStream(uri)
                            ?: throw PlaylistEditFailure("Could not open the selected audio file.")
                        stream.use { copyBounded(it, input, 512L * 1024 * 1024, null) { _, _ -> } }
                        runCatching {
                            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                                null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                        }.getOrNull()
                    }
                    report(PlaylistEditProgress("Preparing audio for Yoto…"))
                    val metadata = preparation.inspect(input)
                    if ((metadata.durationMs ?: 0) > MYO_TRACK_SECONDS * 1000) throw MyoLimitFailure(MyoLimit.TRACK_DURATION)
                    val ready = preparation.prepare(input, File(directory, "prepared.m4a"))
                    if (ready.length() > MYO_TRACK_BYTES) throw MyoLimitFailure(MyoLimit.TRACK_SIZE)
                    val title = metadata.title?.trim()?.takeIf { it.isNotEmpty() }
                        ?: displayName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
                    consume(PlaylistEditLocalAudio(ready, title))
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        directory.deleteRecursively()
                    }
                }
            }
        } finally {
            pending = null
            result.cancel()
        }
    }
}
