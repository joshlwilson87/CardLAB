package com.cardlab.android

import kotlinx.coroutines.flow.StateFlow

/** Queue only; starting cloud work requires an explicit account-bound processing action. */
class PlaylistSubmissionCoordinator(
    private val manager: AudioJobManager,
    private val account: StateFlow<String?>
) {
    suspend fun submit(collection: AudioCollection, submissionId: String): String {
        val key = requireNotNull(account.value) { "Connect Yoto first." }
        // Until encrypted reference storage and permission provenance are wired,
        // accept only local document references.
        require(collection.items.all {
            it.source.origin == AudioOrigin.LOCAL_FILE &&
                android.net.Uri.parse(it.source.reference).scheme == "content"
        })
        require(collection.artwork == null)
        val job = manager.enqueue(collection, key, submissionId = submissionId)
        check(account.value == key) { "Yoto account changed." }
        return job.id
    }
}
