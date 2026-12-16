package com.cardlab.android

import androidx.activity.compose.BackHandler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** Picker supplies an app-readable temporary file and its display title. */
internal data class PlaylistEditLocalAudio(val file: File, val title: String)

@Composable
internal fun PlaylistEditHost(
    session: PlaylistEditSession,
    pickAudio: suspend (suspend (PlaylistEditLocalAudio) -> Unit) -> Unit,
    allowLiveSave: Boolean,
    onExit: () -> Unit,
    onSaved: () -> Unit,
    engine: AudioProcessingEngine? = null,
    reviewSpotify: (suspend () -> PlaylistReview?)? = null
) {
    val scope = rememberCoroutineScope()
    var busy by remember(session) { mutableStateOf(false) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var revision by remember(session) { mutableStateOf(0) }
    var confirmExit by remember(session) { mutableStateOf(false) }

    fun runOperation(action: suspend () -> Unit) {
        if (busy || session.requiresReload) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
                revision++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = if (session.requiresReload)
                    "Reload the playlist to check whether your save succeeded."
                else "Audio or playlist operation failed. Your draft is still available."
            } finally {
                busy = false
            }
        }
    }
    BackHandler { if (!busy) confirmExit = true }
    PlaylistEditScreen(
        draft = session.draft,
        busy = busy,
        saveEnabled = allowLiveSave && !session.requiresReload,
        error = error,
        onSave = { if (allowLiveSave) runOperation { session.save(); onSaved() } },
        onCancel = onExit,
        onAdd = { runOperation {
            pickAudio { session.appendLocal(it.file, it.title) { _, _ -> } }
        } },
        onReplace = { index -> runOperation {
            pickAudio { session.replaceLocal(index, it.file) { _, _ -> } }
        } },
        onSpotify = if (engine != null && reviewSpotify != null) ({
            runOperation { reviewSpotify()?.let { session.importReview(engine, it) } }
        }) else null,
        revision = revision
    )
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Leave playlist editor?") },
        text = { Text("Unsaved changes will be discarded. If a save was attempted, refresh your library.") },
        confirmButton = { TextButton(onClick = onExit) { Text("Leave") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Keep editing") } }
    )
}
