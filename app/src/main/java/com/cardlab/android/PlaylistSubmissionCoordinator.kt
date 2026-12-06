package com.cardlab.android

import kotlinx.coroutines.flow.StateFlow

/** Queue only; starting cloud work requires an explicit account-bound processing action. */
internal class PlaylistSubmissionCoordinator(
    private val context: android.content.Context,
    private val manager: AudioJobManager,
    private val account: StateFlow<String?>,
    private val permittedAudio: PermittedAudioStore
) {
    suspend fun submit(key: String, collection: AudioCollection, submissionId: String,
                       target: CloudPlaylistReceipt? = null): String {
        check(account.value == key) { "Yoto account changed." }
        requireMyoShape(collection.title, collection.items.size)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            requirePlaylistAccess(collection,
                { AudioPicker.hasReadGrant(context, android.net.Uri.parse(it)) },
                { permittedAudio.resolve(key, it) != null })
            collection.artwork?.let {
                if (!AudioPicker.hasReadGrant(context, android.net.Uri.parse(it))) throw MissingAudioGrant()
            }
        }
        val job = manager.enqueue(collection, key, target = target, submissionId = submissionId)
        check(account.value == key) { "Yoto account changed." }
        return job.id
    }
}

internal class MissingAudioGrant : IllegalStateException("Saved audio read access is unavailable.")


internal fun requireLocalPlaylistAccess(collection: AudioCollection, hasGrant: (String) -> Boolean) =
    requirePlaylistAccess(collection, hasGrant) { false }

internal fun requirePlaylistAccess(collection: AudioCollection, hasGrant: (String) -> Boolean,
                                   approvedAudio: (String) -> Boolean) {
    if (!collection.items.map(AudioWorkItem::source).distinctBy { it.reference to it.origin }.all {
        when (it.origin) {
            AudioOrigin.LOCAL_FILE -> it.reference.startsWith("content://") && hasGrant(it.reference)
            AudioOrigin.AUTHORIZED_DOWNLOAD -> approvedAudio(it.reference)
        }
    }) throw MissingAudioGrant()
}
