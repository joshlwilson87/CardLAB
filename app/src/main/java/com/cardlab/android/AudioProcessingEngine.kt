package com.cardlab.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Gateway must be bound to the specified account for its entire lifetime,
 * including across token refresh. Never reuse a gateway after account change.
 */
class AudioProcessingEngine(
    private val store: AudioJobStore,
    private val workingRoot: File,
    private val providers: List<AudioAcquisitionProvider>,
    private val preparation: AudioPreparation,
    private val gatewayForAccount: suspend (String) -> AudioCloudGateway
) {
    private val mutex = Mutex()

    /** Prepare an approved edit selection without creating or updating cloud content.
     * Uses an isolated temporary directory; no persistent publication job is created.
     */
    internal suspend fun prepareSelection(
        collection: AudioCollection,
        accountKey: String,
        progress: (AudioProgress) -> Unit = {}
    ): List<CloudTrack> = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(accountKey.isNotBlank())
            requireMyoShape(collection.title, collection.items.size)
            val gateway = gatewayForAccount(accountKey)
            val root = workingRoot.canonicalFile
            check(root.isDirectory || root.mkdirs())
            val directory = java.nio.file.Files.createTempDirectory(root.toPath(), "edit-").toFile()
            val receipts = mutableMapOf<Pair<AudioOrigin, String>, CloudAudioReceipt>()
            val tracks = mutableListOf<CloudTrack>()
            try {
                for ((index, item) in collection.items.withIndex()) {
                    coroutineContext.ensureActive()
                    val sourceKey = item.source.origin to item.source.reference
                    fun report(stage: AudioStage, fraction: Double? = null) =
                        progress(AudioProgress(stage, tracks.size, collection.items.size, fraction))
                    val ready = receipts[sourceKey] ?: run {
                        val input = File(directory, "source-$index")
                        val output = File(directory, "prepared-$index")
                        val provider = providers.firstOrNull { it.supports(item.source) }
                            ?: error("No authorised audio provider for this track.")
                        report(AudioStage.ACQUIRING)
                        provider.acquireForAccount(accountKey, item.source, input) { bytes, total ->
                            report(AudioStage.ACQUIRING, total?.takeIf { it > 0 }?.let {
                                (bytes.toDouble() / it).coerceIn(0.0, 1.0)
                            })
                        }
                        coroutineContext.ensureActive()
                        report(AudioStage.PREPARING)
                        val inspected = preparation.inspect(input)
                        if (inspected.durationMs != null && inspected.durationMs > MYO_TRACK_SECONDS * 1000)
                            throw MyoLimitFailure(MyoLimit.TRACK_DURATION)
                        val prepared = preparation.prepare(input, output).canonicalFile
                        check(prepared == input.canonicalFile || prepared == output.canonicalFile)
                        check(prepared.isFile && prepared.length() > 0)
                        if (prepared.length() > MYO_TRACK_BYTES) throw MyoLimitFailure(MyoLimit.TRACK_SIZE)
                        report(AudioStage.UPLOADING)
                        val uploaded = gateway.upload(prepared) { bytes, total ->
                            report(AudioStage.UPLOADING, total?.takeIf { it > 0 }?.let {
                                (bytes.toDouble() / it).coerceIn(0.0, 1.0)
                            })
                        }
                        report(AudioStage.TRANSCODING)
                        gateway.awaitReady(uploaded).also { receipts[sourceKey] = it }
                    }
                    tracks.add(CloudTrack(item.occurrence, item.title, ready))
                }
                gateway.validatePublication(collection.title, tracks)
                coroutineContext.ensureActive()
                tracks.toList()
            } finally {
                withContext(NonCancellable) {
                    check(directory.deleteRecursively()) { "Working audio cleanup failed." }
                }
            }
        }
    }

    suspend fun reconcile(id: String, accountKey: String,
                          progress: (AudioProgress) -> Unit): AudioJob {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val job = requireNotNull(store.load(id))
                check(job.accountKey == accountKey && job.publicationPending && job.playlist == null)
                val tracks = job.collection.items.map {
                    check(it.occurrence in job.ready)
                    CloudTrack(it.occurrence, it.title, job.uploaded.getValue(it.occurrence))
                }
                val gateway = gatewayForAccount(accountKey)
                progress(AudioProgress(AudioStage.VERIFYING, tracks.size, tracks.size))
                val receipt = gateway.findPublished(job.collection.title, tracks, job.target)
                    ?: error("No unique cloud match was found.")
                coroutineContext.ensureActive()
                store.save(job.copy(playlist = receipt, publicationPending = false, verified = true))
            }
        }
        return run(id, accountKey, progress)
    }

    suspend fun run(id: String, accountKey: String,
                    progress: (AudioProgress) -> Unit = {}): AudioJob = mutex.withLock {
        withContext(Dispatchers.IO) {
            var job = requireNotNull(store.load(id))
            check(job.accountKey == accountKey) { "Reconnect the original Yoto account." }
            if (job.stage == AudioStage.COMPLETE) return@withContext job
            fun checkpoint(next: AudioJob) {
                store.save(next)
                job = next
            }
            fun stage(value: AudioStage) {
                checkpoint(job.copy(stage = value, failureStage = null, failureHttpStatus = null, failureLimit = null))
                progress(AudioProgress(value, job.ready.size, job.collection.items.size))
            }
            val root = workingRoot.canonicalFile
            val directory = File(root, job.id).canonicalFile
            check(directory.parentFile == root)
            fun cleanup() {
                // Only engine-owned job directory; never use a source reference as a path.
                check(directory.deleteRecursively()) { "Working audio cleanup failed." }
            }
            try {
                if (job.verified) {
                    stage(AudioStage.CLEANING)
                    cleanup()
                    stage(AudioStage.COMPLETE)
                    return@withContext job
                }
                if (job.publicationPending && job.playlist == null) {
                    stage(AudioStage.NEEDS_RECONCILIATION)
                    return@withContext job
                }
                if (job.playlist == null) requireMyoShape(job.collection.title, job.collection.items.size)
                val gateway = gatewayForAccount(accountKey)
                check(directory.isDirectory || directory.mkdirs())
                val preparedSources = mutableMapOf<Pair<AudioOrigin, String>, CloudAudioReceipt>()
                val preparedHashes = mutableMapOf<Pair<AudioOrigin, String>, String>()
                for (item in job.collection.items) {
                    val sourceKey = item.source.origin to item.source.reference
                    if (item.occurrence in job.ready) {
                        preparedSources[sourceKey] = job.uploaded.getValue(item.occurrence)
                        job.sourceSha256[item.occurrence]?.let { preparedHashes[sourceKey] = it }
                    }
                }
                for (item in job.collection.items) {
                    coroutineContext.ensureActive()
                    val key = item.occurrence
                    if (key in job.ready) continue
                    val sourceKey = item.source.origin to item.source.reference
                    val prepared = preparedSources[sourceKey]
                    if (prepared != null) {
                        val hashes = preparedHashes[sourceKey]?.let { job.sourceSha256 + (key to it) } ?: job.sourceSha256
                        checkpoint(job.copy(uploaded = job.uploaded + (key to prepared), ready = job.ready + key,
                            sourceSha256 = hashes))
                        continue
                    }
                    var receipt = job.uploaded[key]
                    if (receipt == null) {
                        val input = File(directory, "source-$key")
                        val output = File(directory, "prepared-$key")
                        stage(AudioStage.ACQUIRING)
                        // Incomplete copies from interrupted attempts are not trusted.
                        if (input.exists()) check(input.delete())
                        if (output.exists()) check(output.delete())
                        val provider = providers.firstOrNull { it.supports(item.source) }
                            ?: error("No authorised audio provider for this track.")
                        provider.acquireForAccount(accountKey, item.source, input) { bytes, total ->
                            progress(AudioProgress(AudioStage.ACQUIRING, job.ready.size,
                                job.collection.items.size, total?.takeIf { it > 0 }?.let {
                                    (bytes.toDouble() / it).coerceIn(0.0, 1.0)
                                }))
                        }
                        coroutineContext.ensureActive()
                        val sourceHash = if (item.source.origin == AudioOrigin.LOCAL_FILE && item.source.reference.startsWith("content://"))
                            input.inputStream().use { cleanupAudioHash(it) { coroutineContext.ensureActive() } } else null
                        stage(AudioStage.PREPARING)
                        val inspected = preparation.inspect(input)
                        if (inspected.durationMs != null && inspected.durationMs > MYO_TRACK_SECONDS * 1000)
                            throw MyoLimitFailure(MyoLimit.TRACK_DURATION)
                        val prepared = preparation.prepare(input, output).canonicalFile
                        check(prepared == input.canonicalFile || prepared == output.canonicalFile)
                        check(prepared.isFile && prepared.length() > 0)
                        if (prepared.length() > MYO_TRACK_BYTES) throw MyoLimitFailure(MyoLimit.TRACK_SIZE)
                        stage(AudioStage.UPLOADING)
                        receipt = gateway.upload(prepared) { bytes, total ->
                            progress(AudioProgress(AudioStage.UPLOADING, job.ready.size,
                                job.collection.items.size, total?.takeIf { it > 0 }?.let {
                                    (bytes.toDouble() / it).coerceIn(0.0, 1.0)
                                }))
                        }
                        checkpoint(job.copy(uploaded = job.uploaded + (key to receipt),
                            sourceSha256 = sourceHash?.let { job.sourceSha256 + (key to it) } ?: job.sourceSha256))
                    }
                    stage(AudioStage.TRANSCODING)
                    val ready = gateway.awaitReady(requireNotNull(receipt))
                    checkpoint(job.copy(uploaded = job.uploaded + (key to ready), ready = job.ready + key))
                    preparedSources[sourceKey] = ready
                    job.sourceSha256[key]?.let { preparedHashes[sourceKey] = it }
                }
                val tracks = job.collection.items.map {
                    CloudTrack(it.occurrence, it.title, job.uploaded.getValue(it.occurrence))
                }
                if (job.playlist == null) {
                    stage(AudioStage.PUBLISHING)
                    gateway.validatePublication(job.collection.title, tracks)
                    val cover = job.collection.artwork?.let { gateway.prepareArtwork(it) }
                    checkpoint(job.copy(publicationPending = true))
                    val published = gateway.publish(job.collection.title, tracks, cover, job.target)
                    checkpoint(job.copy(playlist = published, publicationPending = false))
                }
                stage(AudioStage.VERIFYING)
                check(gateway.verify(requireNotNull(job.playlist), job.collection.title, tracks)) {
                    "Cloud playlist could not be verified."
                }
                checkpoint(job.copy(verified = true))
                stage(AudioStage.CLEANING)
                cleanup()
                stage(AudioStage.COMPLETE)
                job
            } catch (error: CancellationException) {
                withContext(NonCancellable) {
                    checkpoint(job.copy(stage = if (job.publicationPending) AudioStage.NEEDS_RECONCILIATION else AudioStage.CANCELLED))
                }
                throw error
            } catch (error: Exception) {
                checkpoint(job.copy(stage = if (job.publicationPending) AudioStage.NEEDS_RECONCILIATION else AudioStage.FAILED,
                    failureStage = job.stage, failureHttpStatus = (error as? YotoHttpFailure)?.status,
                    failureLimit = (error as? MyoLimitFailure)?.limit))
                throw error
            }
        }
    }
}
