package com.cardlab.android

import android.net.Uri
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
): suspend (suspend (PlaylistEditLocalAudio) -> Unit) -> Unit {
    val context = LocalContext.current.applicationContext
    var pending by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        pending?.complete(it)
    }
    DisposableEffect(Unit) {
        onDispose { pending?.cancel() }
    }
    return { consume ->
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
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openInputStream(uri)
                            ?: error("Cannot open selected audio.")
                        stream.use { copyBounded(it, input, 512L * 1024 * 1024, null) { _, _ -> } }
                    }
                    val metadata = preparation.inspect(input)
                    val ready = preparation.prepare(input, File(directory, "prepared.m4a"))
                    val title = metadata.title?.takeIf { it.isNotBlank() } ?: "Imported audio"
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
