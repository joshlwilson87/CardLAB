package com.cardlab.android

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaylistEditFailure(message: String) : IllegalStateException(message)

/** One editing session per opened playlist. Host disables editing during operations. */
internal class PlaylistEditSession private constructor(
    private val gateway: YotoAudioGateway,
    val draft: YotoPlaylistEditDraft,
    private val accountKey: String,
    private val currentAccount: () -> String?
) {
    private val operations = Mutex()
    var requiresReload = false
        private set

    suspend fun appendLocal(file: File, title: String, progress: (PlaylistEditProgress) -> Unit) =
        operations.withLock {
            check(!requiresReload)
            checkAccount()
            require(title.isNotBlank())
            requireMyoShape(draft.title, draft.size + 1)
            val ready = prepareLocal(file, progress)
            checkAccount()
            draft.append(CloudTrack(draft.size + 1, title.trim(), ready))
        }

    suspend fun replaceLocal(index: Int, file: File, title: String?, progress: (PlaylistEditProgress) -> Unit) =
        operations.withLock {
            check(!requiresReload)
            checkAccount()
            require(index in 0 until draft.size)
            val ready = prepareLocal(file, progress)
            checkAccount()
            draft.replaceAudio(index, ready, title)
        }

    private suspend fun prepareLocal(file: File, progress: (PlaylistEditProgress) -> Unit): CloudAudioReceipt {
        progress(PlaylistEditProgress("Requesting a Yoto upload…"))
        val receipt = gateway.upload(file) { bytes, total ->
            val percent = total?.takeIf { it > 0 }?.let { (bytes.toDouble() / it * 100).toInt().coerceIn(0, 100) }
            progress(PlaylistEditProgress("Uploading audio to Yoto…", percent))
        }
        progress(PlaylistEditProgress("Waiting for Yoto to process the upload…"))
        return withTimeoutOrNull(600_000L) { gateway.awaitReady(receipt) }
            ?: throw PlaylistEditFailure("Yoto is still processing the audio. Try the same file again later.")
    }

    /** Import jobs can pass ready receipts without publishing a separate playlist. */
    suspend fun appendPrepared(track: CloudTrack) = operations.withLock {
        check(!requiresReload)
        checkAccount()
        draft.append(track)
    }

    /** Accept a completed, account-validated import selection in its original order.
     * Validate every receipt before changing the draft.
     */
    suspend fun appendPreparedSelection(tracks: List<CloudTrack>) = operations.withLock {
        check(!requiresReload)
        checkAccount()
        require(tracks.isNotEmpty())
        requireMyoShape(draft.title, draft.size + tracks.size)
        requireMyoReadyAudio(tracks.map { YotoTranscodedAudio.fromReceipt(it.audio) })
        tracks.forEach { track ->
            YotoAudioPayload.create(draft.title, listOf(track))
        }
        tracks.forEach { draft.append(it) }
    }

    suspend fun replacePrepared(index: Int, receipt: CloudAudioReceipt) = operations.withLock {
        check(!requiresReload)
        checkAccount()
        draft.replaceAudio(index, receipt)
    }

    suspend fun save(progress: (PlaylistEditProgress) -> Unit = {}) = operations.withLock {
        check(!requiresReload)
        checkAccount()
        draft.savePayload() // Validate before locking the session against further writes.
        requiresReload = true
        gateway.saveEditDraft(draft, progress)
    }

    private fun checkAccount() {
        check(currentAccount() == accountKey) { "Reconnect the original Yoto account." }
    }

    suspend fun importReview(engine: AudioProcessingEngine, review: PlaylistReview,
                             progress: (AudioProgress) -> Unit = {}) = operations.withLock {
        check(!requiresReload)
        checkAccount()
        val collection = AudioCollection.from(review)
        requireMyoShape(draft.title, draft.size + collection.items.size)
        val tracks = engine.prepareSelection(collection, accountKey, progress)
        checkAccount()
        requireMyoReadyAudio(tracks.map { YotoTranscodedAudio.fromReceipt(it.audio) })
        tracks.forEach { YotoAudioPayload.create(draft.title, listOf(it)) }
        tracks.forEach { draft.append(it) }
    }

    companion object {
        suspend fun open(gateway: YotoAudioGateway, id: String, accountKey: String,
                         currentAccount: () -> String?): PlaylistEditSession {
            require(accountKey.isNotBlank())
            check(currentAccount() == accountKey)
            val draft = gateway.loadEditDraft(id)
            check(currentAccount() == accountKey)
            return PlaylistEditSession(gateway, draft, accountKey, currentAccount)
        }
    }
}
