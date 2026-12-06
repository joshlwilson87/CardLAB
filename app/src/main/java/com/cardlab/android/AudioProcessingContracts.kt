package com.cardlab.android

import java.io.File

/** A stable occurrence ID preserves duplicate recordings and playlist order. */
data class AudioWorkItem(val occurrence: Int, val title: String, val source: AudioCandidate)
data class AudioCollection(val title: String, val items: List<AudioWorkItem>, val artwork: String? = null) {
    init {
        require(title.isNotBlank())
        require(items.isNotEmpty())
        require(items.map { it.occurrence }.distinct().size == items.size)
    }
    companion object {
        fun from(review: PlaylistReview, artwork: String? = null): AudioCollection {
            check(review.ready)
            return AudioCollection(review.title, review.rows.mapIndexedNotNull { index, row ->
                if (row.decision == ReviewDecision.APPROVED)
                    AudioWorkItem(index, row.track.title, requireNotNull(row.candidate))
                else null
            }, artwork)
        }
    }
}

enum class AudioStage { QUEUED, ACQUIRING, PREPARING, UPLOADING, TRANSCODING, PUBLISHING, VERIFYING, CLEANING, COMPLETE, FAILED, CANCELLED, NEEDS_RECONCILIATION }

data class AudioMetadata(val durationMs: Long?, val mimeType: String?, val title: String?, val artist: String?)
data class AudioProgress(val stage: AudioStage, val completedTracks: Int, val totalTracks: Int, val fraction: Double? = null) {
    init {
        require(totalTracks > 0 && completedTracks in 0..totalTracks)
        require(fraction == null || fraction in 0.0..1.0)
    }
}

/** Providers must write only to the supplied engine-owned destination.
 * Never modify or delete the source. References may contain private data.
 */
interface AudioAcquisitionProvider {
    fun supports(source: AudioCandidate): Boolean
    suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit)
    /** Account-scoped providers must resolve references using this job identity, not a mutable login. */
    suspend fun acquireForAccount(accountKey: String, source: AudioCandidate, destination: File,
                                  progress: (Long, Long?) -> Unit) = acquire(source, destination, progress)
}

interface AudioPreparation {
    suspend fun inspect(input: File): AudioMetadata
    /** Return an engine-owned file, possibly the original working copy. */
    suspend fun prepare(input: File, destination: File): File
}

/** Opaque identifiers, not assumed Yoto response fields. */
data class CloudAudioReceipt(val reference: String) {
    init { require(reference.isNotBlank()) }
}
data class CloudTrack(val occurrence: Int, val title: String, val audio: CloudAudioReceipt)
data class CloudPlaylistReceipt(val reference: String) {
    init { require(reference.isNotBlank()) }
}

/** Implement only against verified API documentation. A failed or ambiguous
 * publication must be reconciled before retrying a create operation.
 */
interface AudioCloudGateway {
    suspend fun upload(file: File, progress: (Long, Long?) -> Unit): CloudAudioReceipt
    suspend fun awaitReady(receipt: CloudAudioReceipt): CloudAudioReceipt
    suspend fun prepareArtwork(reference: String): String = reference
    /** Validate ready audio before entering the ambiguous-publication checkpoint. */
    fun validatePublication(title: String, tracks: List<CloudTrack>) {}
    suspend fun publish(title: String, tracks: List<CloudTrack>, artwork: String?, existing: CloudPlaylistReceipt?): CloudPlaylistReceipt
    /** A read-only search for a unique persisted result after an ambiguous publication. */
    suspend fun findPublished(title: String, tracks: List<CloudTrack>, target: CloudPlaylistReceipt?): CloudPlaylistReceipt? = null
    /** Must verify fresh cloud state, including ordered track identity. */
    suspend fun verify(playlist: CloudPlaylistReceipt, title: String, tracks: List<CloudTrack>): Boolean
}
