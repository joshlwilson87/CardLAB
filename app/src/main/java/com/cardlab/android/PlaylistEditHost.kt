package com.cardlab.android

import androidx.activity.compose.BackHandler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Picker supplies an app-readable temporary file and its display title. */
internal data class PlaylistEditLocalAudio(val file: File, val title: String?)

internal data class PlaylistEditProgress(val message: String, val percent: Int? = null)
internal typealias PlaylistEditAudioPicker = suspend (
    (PlaylistEditProgress) -> Unit, suspend (PlaylistEditLocalAudio) -> Unit
) -> Unit

@Composable
internal fun PlaylistEditHost(
    session: PlaylistEditSession,
    pickAudio: PlaylistEditAudioPicker,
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
    var progress by remember(session) { mutableStateOf<PlaylistEditProgress?>(null) }
    var operation by remember(session) { mutableStateOf<Job?>(null) }
    var cancellable by remember(session) { mutableStateOf(false) }
    var seconds by remember(session) { mutableIntStateOf(0) }
    LaunchedEffect(busy) {
        seconds = 0
        while (busy) { delay(1000); seconds++ }
    }
    val report: (PlaylistEditProgress) -> Unit = { progress = it }

    fun runOperation(initial: String, canCancel: Boolean = true, action: suspend () -> Boolean) {
        if (busy || session.requiresReload) return
        busy = true
        cancellable = canCancel
        report(PlaylistEditProgress(initial))
        error = null
        operation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (action()) revision++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when (failure) {
                    is MyoLimitFailure -> failure.limit.message
                    is PlaylistEditFailure -> failure.message
                    is YotoHttpFailure -> if (session.requiresReload)
                        "Yoto returned HTTP ${failure.status}. Reload the playlist before saving again."
                    else "Yoto returned HTTP ${failure.status}. Your draft is still available."
                    else -> if (session.requiresReload) "Reload the playlist to check whether your save succeeded."
                        else "Could not finish preparing the audio. Your draft is still available."
                }
            } finally {
                busy = false
                progress = null
            }
        }
    }
    BackHandler { if (!busy) confirmExit = true }
    PlaylistEditScreen(
        draft = session.draft,
        busy = busy,
        saveEnabled = allowLiveSave && !session.requiresReload,
        editable = !session.requiresReload,
        error = error,
        progress = progress,
        elapsedSeconds = seconds,
        onCancelOperation = if (busy && cancellable) ({ operation?.cancel(); Unit }) else null,
        onSave = { if (allowLiveSave) runOperation("Checking the original Yoto playlist…", canCancel = false) {
            session.save(report)
            onSaved()
            true
        } },
        onCancel = onExit,
        onAdd = { runOperation("Choose an audio file…") {
            var added = false
            pickAudio(report) { session.appendLocal(it.file, it.title ?: "Imported audio", report); added = true }
            added
        } },
        onReplace = { index -> runOperation("Choose replacement audio…") {
            var replaced = false
            pickAudio(report) { session.replaceLocal(index, it.file, it.title, report); replaced = true }
            replaced
        } },
        onSpotify = if (engine != null && reviewSpotify != null) ({
            runOperation("Choose tracks from Spotify…") {
                val review = reviewSpotify()
                if (review == null) false else {
                    report(PlaylistEditProgress("Waiting for the audio processor…"))
                    session.importReview(engine, review) { update ->
                        val stage = when (update.stage) {
                            AudioStage.ACQUIRING -> "Reading audio"
                            AudioStage.PREPARING -> "Preparing audio"
                            AudioStage.UPLOADING -> "Uploading to Yoto"
                            AudioStage.TRANSCODING -> "Waiting for Yoto to process audio"
                            else -> "Preparing tracks"
                        }
                        val track = (update.completedTracks + 1).coerceAtMost(update.totalTracks)
                        report(PlaylistEditProgress("$stage · track $track of ${update.totalTracks}",
                            update.fraction?.times(100)?.toInt()))
                    }
                    true
                }
            }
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
