package com.cardlab.android

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Submission is injected by the account-bound durable job coordinator. */
class PlaylistWorkflowAdapter(
    private val discovery: () -> PlaylistDiscovery,
    private val player: AudioPreview,
    private val submitCollection: suspend (AudioCollection, String) -> String
) : PlaylistWorkflowService {
    // Until account-scoped draft persistence is wired, do not share drafts between accounts.
    override val persistDrafts = false
    private var previewGeneration = 0L

    override suspend fun importText(text: String): ImportedPlaylist =
        importText(text, PlaylistTextFormat.TEXT)

    override suspend fun importText(text: String, format: PlaylistTextFormat): ImportedPlaylist =
        withContext(Dispatchers.Default) {
            val result = AlternativePlaylistImporter.parse("Imported playlist", text,
                PlaylistImportFormat.valueOf(format.name))
            // Do not silently drop malformed rows; a later UI can present warnings explicitly.
            require(result.warnings.isEmpty()) { "Playlist contains invalid rows." }
            result.playlist
        }

    override suspend fun matches(track: ImportedTrack): List<AudioCandidate> {
        val result = discovery().match(ImportedPlaylist("Search", listOf(track))).single()
        check(result.failures.isEmpty()) { "Recording search incomplete." }
        return result.alternatives.map { it.candidate }
    }

    override fun confidence(track: ImportedTrack, candidate: AudioCandidate): Int =
        AudioMatcher.score(track, candidate).confidence

    override fun canPreview(candidate: AudioCandidate): Boolean =
        candidate.origin == AudioOrigin.LOCAL_FILE && Uri.parse(candidate.reference).scheme == "content"

    override suspend fun preview(candidate: AudioCandidate) = withContext(Dispatchers.Main.immediate) {
        require(canPreview(candidate))
        val generation = ++previewGeneration
        try {
            player.load(Uri.parse(candidate.reference))
            val ready = withTimeout(20_000) {
                player.state.first { it.status == PreviewStatus.READY || it.status == PreviewStatus.FAILED }
            }
            check(ready.status == PreviewStatus.READY)
            player.play()
            val ended = player.state.first { it.status == PreviewStatus.ENDED || it.status == PreviewStatus.FAILED }
            check(ended.status == PreviewStatus.ENDED)
        } finally {
            if (generation == previewGeneration) player.close()
        }
    }

    override fun stopPreview() {
        previewGeneration++
        player.close()
    }

    override suspend fun submit(title: String, audio: List<AudioCandidate>): String =
        error("Original track review is required for submission.")

    override suspend fun submit(review: PlaylistReview, artwork: String?): String =
        error("Stable submission ID required.")

    override suspend fun submit(review: PlaylistReview, artwork: String?, submissionId: String): String =
        submitCollection(AudioCollection.from(review, artwork), submissionId)
}
