package com.cardlab.android

/** Pure mapping; never expose source references or cloud IDs before verification. */
internal fun playlistJobRows(snapshots: Collection<AudioJobSnapshot>, accountKey: String?): List<PlaylistJobUi> {
    if (accountKey.isNullOrBlank()) return emptyList()
    return snapshots.filter { it.job.accountKey == accountKey }.map { snapshot ->
        val job = snapshot.job
        val stage = job.stage
        val reconcile = stage == AudioStage.NEEDS_RECONCILIATION || job.publicationPending
        val complete = stage == AudioStage.COMPLETE && job.verified && job.playlist != null && !reconcile
        val phase = when {
            reconcile && !snapshot.running -> PlaylistJobPhase.FAILED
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
            detail = if (reconcile && !snapshot.running) "Publication outcome uncertain. Reconcile with Yoto before retrying." else null,
            verifiedPlaylistId = if (complete) job.playlist?.reference else null,
            canRetry = !snapshot.running && !reconcile && stage != AudioStage.COMPLETE,
            canCancel = snapshot.running
        )
    }
}
