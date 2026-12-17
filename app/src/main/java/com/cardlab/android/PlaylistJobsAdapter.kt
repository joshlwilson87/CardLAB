package com.cardlab.android

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*

/** The account flow must represent the currently authenticated Yoto identity. */
class PlaylistJobsAdapter(
    private val context: Context,
    private val manager: AudioJobManager,
    private val account: StateFlow<String?>,
    private val scope: CoroutineScope
) : PlaylistJobsUiSource {
    override val jobs: StateFlow<List<PlaylistJobUi>> = combine(manager.snapshots, account) { snapshots, key ->
        playlistJobRows(snapshots.values, key)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    override fun retry(id: String) = start(id, reconcile = false)
    override fun reconcile(id: String) = start(id, reconcile = true)

    private fun start(id: String, reconcile: Boolean) {
        val key = account.value ?: return
        val row = jobs.value.firstOrNull { it.id == id } ?: return
        if (reconcile && !row.canReconcile || !reconcile && !row.canRetry) return
        try {
            mutableError.value = null
            PlaylistProcessingService.start(context, id, key, reconcile)
        } catch (_: Exception) {
            report("Could not start processing. Open CardLAB and try again.")
        }
    }

    internal fun report(message: String) {
        mutableError.value = message
    }

    private data class CleanupSelection(val id: String, val accountKey: String, val references: Set<String>)
    private var cleanupSelection: CleanupSelection? = null

    override suspend fun cleanupCount(id: String, activeReferences: Set<String>): Int {
        cleanupSelection = null
        val key = account.value ?: return 0
        val candidates = manager.cleanupCandidates(id, key) {
            savedDraftAudioReferences(context) + activeReferences
        }
        check(account.value == key) { "Yoto account changed." }
        cleanupSelection = CleanupSelection(id, key, candidates.toSet())
        return candidates.size
    }

    override fun automaticCleanupEnabled(): Boolean = account.value?.let { AudioImportFolder(context, it).automaticCleanup() } == true

    override suspend fun confirmCleanup(id: String, activeReferences: Set<String>): String = performCleanup(id, activeReferences, false)

    override suspend fun automaticCleanup(id: String, activeReferences: Set<String>): String = performCleanup(id, activeReferences, true)

    private suspend fun performCleanup(id: String, activeReferences: Set<String>, automatic: Boolean): String {
        val selected = cleanupSelection
        cleanupSelection = null
        check(selected != null && selected.id == id && selected.accountKey == account.value) {
            "Cleanup selection expired."
        }
        val failures = mutableMapOf<String, Int>()
        var thumbnailsDeleted = 0
        val cleanupContext = currentCoroutineContext()
        val result = manager.deleteConfirmedSources(id, selected.accountKey, selected.references, {
            savedDraftAudioReferences(context) + activeReferences
        }, verify = { reference, hash ->
            val failure = verifyCleanupSource(context, reference, hash) {
                cleanupContext.ensureActive()
            }
            if (failure != null) failures[failure] = (failures[failure] ?: 0) + 1
            failure == null
        }) { reference, protectedKeys ->
            cleanupContext.ensureActive()
            val failure = if (automatic && !AudioImportFolder(context, selected.accountKey).automaticCleanup()) "automatic cleanup disabled"
                else deleteCleanupThumbnails(context, reference, selected.accountKey, protectedKeys, canContinue = {
                    cleanupContext.isActive && account.value == selected.accountKey &&
                        (!automatic || AudioImportFolder(context, selected.accountKey).automaticCleanup())
                }) {
                    deleteSourceDocument(context, reference, selected.accountKey, folderOnly = automatic)
                }.let { (error, count) -> thumbnailsDeleted += count; error }
            if (failure != null) failures[failure] = (failures[failure] ?: 0) + 1
            failure == null
        }
        val protected = result.retained - failures.values.sum()
        if (protected > 0) failures["still in use"] = protected
        val details = failures.entries.joinToString(", ") { "${it.value} ${it.key}" }
        return "${result.deleted} audio files deleted. $thumbnailsDeleted thumbnails deleted. ${result.retained} audio files retained." +
            (if (details.isNotEmpty()) " ($details)." else "") + " Your Yoto playlist is unchanged."
    }

    override fun removeHistory(id: String) {
        val key = account.value ?: return
        scope.launch {
            val removed = runCatching { manager.removeHistory(id, key) }.getOrDefault(false)
            if (!removed) report("Could not remove this job. Finish or reconcile any pending publication first.")
        }
    }

    override fun cancel(id: String) {
        val key = account.value ?: return
        val snapshot = manager.snapshots.value[id] ?: return
        if (snapshot.job.accountKey == key && snapshot.running) manager.cancel(id)
    }
}
