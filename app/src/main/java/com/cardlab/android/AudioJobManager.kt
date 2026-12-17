package com.cardlab.android

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AudioJobSnapshot(
    val job: AudioJob,
    val running: Boolean = false,
    val progress: AudioProgress? = null,
    val failed: Boolean = false,
    val needsAudioGrant: Boolean = false,
    val recordingError: String? = null
)

/** Own one instance at application scope. Survives screen changes, not process death.
 * Persisted jobs can be restored explicitly after reconnecting the original account.
 */
class AudioJobManager(
    private val store: AudioJobStore,
    private val engine: AudioProcessingEngine,
    parentScope: CoroutineScope,
    private val permittedAccount: (String) -> Boolean = { true }
) : AutoCloseable {
    private val lifetime = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + lifetime + Dispatchers.IO)
    private val lock = Any()
    private val running = mutableMapOf<String, Job>()
    private val mutable = MutableStateFlow<Map<String, AudioJobSnapshot>>(emptyMap())
    val snapshots = mutable.asStateFlow()

    private fun update(id: String, snapshot: AudioJobSnapshot) {
        synchronized(lock) { mutable.value = mutable.value + (id to snapshot) }
    }

    suspend fun restore() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val restored = store.list().associate { it.id to AudioJobSnapshot(it) }
            mutable.value = restored + mutable.value.filterKeys { it in running }
        }
    }

    suspend fun enqueue(collection: AudioCollection, accountKey: String,
                        target: CloudPlaylistReceipt? = null,
                        submissionId: String = java.util.UUID.randomUUID().toString()): AudioJob = withContext(Dispatchers.IO) {
        synchronized(lock) {
            check(permittedAccount(accountKey)) { "Yoto account changed." }
            val existing = store.load(submissionId)
            if (existing != null) {
                check(existing.accountKey == accountKey && existing.collection == collection && existing.target == target) { "Submission identity mismatch." }
                if (!running.containsKey(existing.id)) update(existing.id, AudioJobSnapshot(existing))
                return@synchronized existing
            }
            val job = AudioJob(id = submissionId, collection = collection, accountKey = accountKey, target = target)
            store.save(job)
            update(job.id, AudioJobSnapshot(job))
            job
        }
    }

    suspend fun start(id: String, accountKey: String, reconcile: Boolean = false,
                      canStart: () -> Boolean = { true }): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            check(lifetime.isActive)
            if (!permittedAccount(accountKey) || !canStart()) return@synchronized false
            if (running.containsKey(id)) return@synchronized false
            val job = store.load(id) ?: return@synchronized false
            check(job.accountKey == accountKey)
            val needsReconciliation = job.stage == AudioStage.NEEDS_RECONCILIATION || job.publicationPending
            if (job.stage == AudioStage.COMPLETE || reconcile != needsReconciliation)
                return@synchronized false
            val task = scope.launch(start = CoroutineStart.LAZY) {
                var failed = false
                var needsAudioGrant = false
                var recordingError: String? = null
                try {
                    val onProgress: (AudioProgress) -> Unit = { progress ->
                        val current = store.load(id) ?: job
                        update(id, AudioJobSnapshot(current, true, progress))
                    }
                    if (reconcile) engine.reconcile(id, accountKey, onProgress)
                    else engine.run(id, accountKey, onProgress)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    failed = true
                    needsAudioGrant = error is MissingAudioGrant
                    recordingError = when (error) {
                        is RecordingUnavailable -> "An approved recording is gone or access expired. Choose a replacement in a new review. This job stopped before publication."
                        is CompanionSourceFailure -> error.safeDetail()
                        is RecordingDownloadFailed -> "An approved download could not finish. Check connectivity and retry. Choose a replacement if it remains unavailable."
                        else -> null
                    }
                } finally {
                    synchronized(lock) {
                        running.remove(id)
                        val current = runCatching { store.load(id) }.getOrNull() ?: job
                        update(id, AudioJobSnapshot(current, failed = failed, needsAudioGrant = needsAudioGrant, recordingError = recordingError))
                    }
                }
            }
            running[id] = task
            update(id, AudioJobSnapshot(job, true))
            task.invokeOnCompletion {
                synchronized(lock) {
                    if (running[id] === task) {
                        running.remove(id)
                        val current = runCatching { store.load(id) }.getOrNull() ?: job
                        update(id, AudioJobSnapshot(current))
                    }
                }
            }
            task.start()
            true
        }
    }

    /** Conservative cleanup candidates only. No folder-wide enumeration. */
    suspend fun cleanupCandidates(id: String, accountKey: String,
                                  protectedDraftReferences: () -> Set<String>): List<String> = withContext(Dispatchers.IO) {
        synchronized(lock) { eligibleCleanup(id, accountKey, protectedDraftReferences)?.sources?.keys.orEmpty().toList() }
    }

    private data class CleanupEligibility(val sources: Map<String, String>, val protectedKeys: Set<String>)

    private fun eligibleCleanup(id: String, accountKey: String,
                                protectedDraftReferences: () -> Set<String>): CleanupEligibility? {
        if (!permittedAccount(accountKey) || id in running) return null
        val job = store.load(id) ?: return null
        if (job.accountKey != accountKey || !job.verified || job.stage != AudioStage.COMPLETE ||
            job.publicationPending) return null
        val jobs = store.list()
        val protected = jobs.filter { it.id != id &&
            (!it.verified || it.stage != AudioStage.COMPLETE || it.publicationPending || it.id in running) }
            .flatMap { other -> other.collection.items.map { it.source.reference } } +
            jobs.mapNotNull { it.collection.artwork } + protectedDraftReferences()
        val protectedKeys = protected.map(::audioDocumentKey).toSet()
        val sources = job.collection.items.filter {
            it.source.origin == AudioOrigin.LOCAL_FILE && it.source.reference.startsWith("content://")
        }.groupBy { audioDocumentKey(it.source.reference) }.filterKeys { it !in protectedKeys }.values.mapNotNull { items ->
            val hashes = items.map { item -> job.sourceSha256[item.occurrence]?.takeIf { item.occurrence in job.ready } }
            hashes.distinct().singleOrNull()?.let { items.first().source.reference to it }
        }.toMap()
        return CleanupEligibility(sources, protectedKeys)
    }

    /** Recheck eligibility while excluding job enqueue/start. Never delete newly eligible files
     * that were not included in the user's confirmed selection. */
    internal suspend fun deleteConfirmedSources(id: String, accountKey: String, confirmed: Set<String>,
        protectedDraftReferences: () -> Set<String>, verify: (String, String) -> Boolean,
        delete: (String, Set<String>) -> Boolean): SourceCleanupResult =
        withContext(Dispatchers.IO) {
            val eligible = synchronized(lock) { eligibleCleanup(id, accountKey, protectedDraftReferences) }
            var deleted = 0
            for (reference in confirmed) {
                coroutineContext.ensureActive()
                val hash = eligible?.sources?.get(reference) ?: continue
                if (!permittedAccount(accountKey) || !verify(reference, hash)) continue
                coroutineContext.ensureActive()
                synchronized(lock) {
                    val current = eligibleCleanup(id, accountKey, protectedDraftReferences)
                    if (current != null && current.sources[reference] == hash &&
                        permittedAccount(accountKey) && delete(reference, current.protectedKeys)) deleted++
                }
            }
            SourceCleanupResult(deleted, confirmed.size - deleted)
        }

    suspend fun removeHistory(id: String, accountKey: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!permittedAccount(accountKey) || id in running) return@synchronized false
            val job = store.load(id) ?: return@synchronized false
            if (job.accountKey != accountKey || job.publicationPending ||
                job.stage == AudioStage.NEEDS_RECONCILIATION) return@synchronized false
            if (!store.remove(id)) return@synchronized false
            mutable.value = mutable.value - id
            true
        }
    }

    fun cancelOtherAccounts(account: String?) {
        val tasks = synchronized(lock) {
            running.filterKeys { id -> account == null || mutable.value[id]?.job?.accountKey != account }.values.toList()
        }
        tasks.forEach { it.cancel() }
    }

    fun cancel(id: String): Boolean = synchronized(lock) {
        val task = running[id] ?: return@synchronized false
        task.cancel()
        true
    }

    override fun close() { lifetime.cancel() }
}
