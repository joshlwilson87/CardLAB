package com.cardlab.android

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One editing session per opened playlist. Host disables editing during operations. */
internal class PlaylistEditSession private constructor(
    private val gateway: YotoAudioGateway,
    val draft: YotoPlaylistEditDraft
) {
    private val operations = Mutex()
    var requiresReload = false
        private set

    suspend fun appendLocal(file: File, title: String, progress: (Long, Long?) -> Unit) =
        operations.withLock {
            check(!requiresReload)
            require(title.isNotBlank())
            val ready = gateway.awaitReady(gateway.upload(file, progress))
            draft.append(CloudTrack(draft.size + 1, title.trim(), ready))
        }

    suspend fun replaceLocal(index: Int, file: File, progress: (Long, Long?) -> Unit) =
        operations.withLock {
            check(!requiresReload)
            require(index in 0 until draft.size)
            val ready = gateway.awaitReady(gateway.upload(file, progress))
            draft.replaceAudio(index, ready)
        }

    /** Import jobs can pass ready receipts without publishing a separate playlist. */
    suspend fun appendPrepared(track: CloudTrack) = operations.withLock {
        check(!requiresReload)
        draft.append(track)
    }

    /** Accept a completed, account-validated import selection in its original order.
     * Validate every receipt before changing the draft.
     */
    suspend fun appendPreparedSelection(tracks: List<CloudTrack>) = operations.withLock {
        check(!requiresReload)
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
        draft.replaceAudio(index, receipt)
    }

    suspend fun save() = operations.withLock {
        check(!requiresReload)
        draft.savePayload() // Validate before locking the session against further writes.
        requiresReload = true
        gateway.saveEditDraft(draft)
    }

    companion object {
        suspend fun open(gateway: YotoAudioGateway, id: String): PlaylistEditSession =
            PlaylistEditSession(gateway, gateway.loadEditDraft(id))
    }
}
