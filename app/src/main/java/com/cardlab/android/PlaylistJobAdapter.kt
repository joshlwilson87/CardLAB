package com.cardlab.android

/** Pure mapping; never expose source references or cloud IDs before verification. */
internal fun playlistJobRows(snapshots: Collection<AudioJobSnapshot>, accountKey: String?): List<PlaylistJobUi> {
    if (accountKey.isNullOrBlank()) return emptyList()
    return snapshots.filter { it.job.accountKey == accountKey }.sortedWith(compareByDescending<AudioJobSnapshot> { it.job.createdAt }.thenBy { it.job.id }).map { snapshot ->
        val job = snapshot.job
        val stage = job.stage
        val reconcile = stage == AudioStage.NEEDS_RECONCILIATION || job.publicationPending
        val complete = stage == AudioStage.COMPLETE && job.verified && job.playlist != null && !reconcile
        val phase = when {
            reconcile && snapshot.running -> PlaylistJobPhase.VERIFYING
            reconcile -> PlaylistJobPhase.FAILED
            !snapshot.running && !snapshot.failed && stage in setOf(AudioStage.ACQUIRING, AudioStage.PREPARING,
                AudioStage.UPLOADING, AudioStage.TRANSCODING, AudioStage.PUBLISHING, AudioStage.VERIFYING,
                AudioStage.CLEANING) -> PlaylistJobPhase.QUEUED
            snapshot.failed && !complete -> PlaylistJobPhase.FAILED
            else -> when (stage) {
                AudioStage.QUEUED -> PlaylistJobPhase.QUEUED
                AudioStage.ACQUIRING, AudioStage.PREPARING -> PlaylistJobPhase.PREPARING
                AudioStage.UPLOADING -> PlaylistJobPhase.UPLOADING
                AudioStage.TRANSCODING -> PlaylistJobPhase.TRANSCODING
                AudioStage.PUBLISHING -> PlaylistJobPhase.CREATING
                AudioStage.VERIFYING, AudioStage.CLEANING -> PlaylistJobPhase.VERIFYING
                AudioStage.COMPLETE -> PlaylistJobPhase.COMPLETE
                AudioStage.FAILED, AudioStage.NEEDS_RECONCILIATION -> PlaylistJobPhase.FAILED
                AudioStage.CANCELLED -> PlaylistJobPhase.CANCELLED
            }
        }
        PlaylistJobUi(
            id = job.id, title = job.collection.title, phase = phase,
            completedTracks = if (complete) job.collection.items.size else job.ready.size,
            totalTracks = job.collection.items.size,
            detail = if (reconcile && !snapshot.running) {
                (if (snapshot.failed) "Could not confirm a unique playlist in Yoto. Check your library before continuing."
                else "Publication outcome uncertain. Check whether Yoto saved the playlist.") +
                    (job.safeFailureDetail()?.let { " $it" } ?: "")
            } else if (snapshot.needsAudioGrant) {
                "Select the original files again in Create a playlist before resuming."
            } else snapshot.recordingError ?: job.safeFailureDetail(),
            verifiedPlaylistId = if (complete) job.playlist?.reference else null,
            canRetry = !snapshot.running && !reconcile && stage != AudioStage.COMPLETE && job.failureLimit == null,
            canCancel = snapshot.running,
            canReconcile = !snapshot.running && reconcile && job.publicationPending && job.playlist == null
        )
    }
}
