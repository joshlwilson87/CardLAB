package com.cardlab.android

import kotlinx.coroutines.flow.StateFlow

/** Queue only; starting cloud work requires an explicit account-bound processing action. */
class PlaylistSubmissionCoordinator(
    private val context: android.content.Context,
    private val manager: AudioJobManager,
    private val account: StateFlow<String?>
) {
    suspend fun submit(key: String, collection: AudioCollection, submissionId: String): String {
        check(account.value == key) { "Yoto account changed." }
        // Until encrypted reference storage and permission provenance are wired,
        // accept only local document references.
        requireLocalPlaylistAccess(collection) {
            AudioPicker.hasReadGrant(context, android.net.Uri.parse(it))
        }
        require(collection.artwork == null)
        val job = manager.enqueue(collection, key, submissionId = submissionId)
        check(account.value == key) { "Yoto account changed." }
        return job.id
    }
}

internal class MissingAudioGrant : IllegalStateException("Saved audio read access is unavailable.")


internal fun requireLocalPlaylistAccess(collection: AudioCollection, hasGrant: (String) -> Boolean) {
    if (!collection.items.map(AudioWorkItem::source).distinctBy { it.reference to it.origin }.all {
        it.origin == AudioOrigin.LOCAL_FILE && it.reference.startsWith("content://") && hasGrant(it.reference)
    }) throw MissingAudioGrant()
}
