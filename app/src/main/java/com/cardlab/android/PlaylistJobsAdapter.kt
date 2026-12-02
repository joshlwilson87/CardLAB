package com.cardlab.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*

/** The account flow must represent the currently authenticated Yoto identity. */
class PlaylistJobsAdapter(
    private val manager: AudioJobManager,
    private val account: StateFlow<String?>,
    private val scope: CoroutineScope
) : PlaylistJobsUiSource {
    override val jobs: StateFlow<List<PlaylistJobUi>> = combine(manager.snapshots, account) { snapshots, key ->
        playlistJobRows(snapshots.values, key)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    override fun retry(id: String) {
        val key = account.value ?: return
        if (jobs.value.none { it.id == id && it.canRetry }) return
        scope.launch {
            try {
                if (account.value != key) return@launch
                mutableError.value = null
                if (!manager.start(id, key)) mutableError.value = "Job cannot be started."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableError.value = "Could not start job." }
        }
    }

    override fun cancel(id: String) {
        val key = account.value ?: return
        val snapshot = manager.snapshots.value[id] ?: return
        if (snapshot.job.accountKey == key && snapshot.running) manager.cancel(id)
    }
}
