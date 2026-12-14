package com.cardlab.android

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Submission is injected by the account-bound durable job coordinator. */
class PlaylistWorkflowAdapter(
    private val discovery: () -> PlaylistDiscovery,
    private val player: AudioPreview,
    private val register: suspend (AudioCandidate) -> AudioCandidate = { it },
    private val remoteSample: (suspend (AudioCandidate) -> ByteArray)? = null,
    private val previewDirectory: File? = null,
    private val replacements: () -> List<AudioCandidate> = { emptyList() },
    private val individualImport: (suspend (String) -> AudioCandidate)? = null,
    private val publicVideoLookup: suspend (ImportedTrack, Boolean) -> PublicVideoLookup = MusicBrainzVideoLinks::find,
    private val submitCollection: suspend (AudioCollection, String) -> String
) : PlaylistWorkflowService {
    // Until account-scoped draft persistence is wired, do not share drafts between accounts.
    override val persistDrafts = false
    override val automaticRemoteDiscovery = false
    override val supportsIndividualImport get() = individualImport != null
    override suspend fun importLocalRecording(uri: String): AudioCandidate = requireNotNull(individualImport)(uri)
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

    override suspend fun matches(track: ImportedTrack): List<AudioCandidate> = search(track, false).alternatives.map { it.candidate }

    override suspend fun search(track: ImportedTrack, retry: Boolean) =
        discovery().match(ImportedPlaylist("Search", listOf(track)), retry).single()

    override suspend fun select(candidate: AudioCandidate) = register(candidate)
    override fun replacementCandidates() = replacements()
    override val supportsPublicVideo = true
    override suspend fun findPublicVideo(track: ImportedTrack, retry: Boolean) = publicVideoLookup(track, retry)
    private fun matchScore(track: ImportedTrack, candidate: AudioCandidate): RankedAudio =
        if (candidate.origin == AudioOrigin.LOCAL_FILE) localReviewScore(track, candidate)
        else AudioMatcher.score(track, candidate)

    override fun confidence(track: ImportedTrack, candidate: AudioCandidate): Int =
        matchScore(track, candidate).confidence

    override fun matchLabel(track: ImportedTrack, candidate: AudioCandidate): String {
        val score = matchScore(track, candidate)
        return if (candidate.origin == AudioOrigin.LOCAL_FILE &&
            score.match == RecordingMatch.UNCERTAIN && score.confidence > AudioMatcher.score(track, candidate).confidence
        ) "Suggested local match" else score.match.label
    }

    override fun canPreview(candidate: AudioCandidate): Boolean = when (candidate.origin) {
        AudioOrigin.LOCAL_FILE -> Uri.parse(candidate.reference).scheme == "content"
        AudioOrigin.AUTHORIZED_DOWNLOAD -> remoteSample != null && previewDirectory != null
    }

    override suspend fun preview(candidate: AudioCandidate) = withContext(Dispatchers.Main.immediate) {
        require(canPreview(candidate))
        val generation = ++previewGeneration
        var temporary: File? = null
        try {
            if (candidate.origin == AudioOrigin.LOCAL_FILE) player.load(Uri.parse(candidate.reference))
            else {
                val bytes = requireNotNull(remoteSample)(candidate)
                check(generation == previewGeneration)
                val file = File.createTempFile("cardlab-preview-", ".audio", previewDirectory)
                temporary = file
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                check(generation == previewGeneration)
                player.load(file)
            }
            val ready = withTimeout(20_000) {
                player.state.first { it.status == PreviewStatus.READY || it.status == PreviewStatus.FAILED }
            }
            check(ready.status == PreviewStatus.READY)
            player.play()
            val completed = if (temporary == null) player.state.first { it.status in previewEnd }
                else withTimeoutOrNull(25_000) { player.state.first { it.status in previewEnd } }
            check(completed == null || completed.status == PreviewStatus.ENDED)
        } finally {
            if (generation == previewGeneration) player.close()
            temporary?.delete()
        }
    }

    private val previewEnd = setOf(PreviewStatus.ENDED, PreviewStatus.FAILED)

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
