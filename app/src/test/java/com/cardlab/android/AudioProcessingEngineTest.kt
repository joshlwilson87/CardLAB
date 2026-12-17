package com.cardlab.android

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioProcessingEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private class Store : AudioJobStore {
        val jobs = mutableMapOf<String, AudioJob>()
        override fun save(job: AudioJob) { jobs[job.id] = job }
        override fun load(id: String) = jobs[id]
        override fun list() = jobs.values.toList()
    }
    private class Gateway : AudioCloudGateway {
        var uploads = 0
        var publications = 0
        var failReady = false
        var failPublish = false
        var failPreflight = false
        override fun validatePublication(title: String, tracks: List<CloudTrack>) {
            if (failPreflight) throw MyoLimitFailure(MyoLimit.TOTAL_DURATION)
        }
        var verified = true
        var recovered: CloudPlaylistReceipt? = null
        var lookups = 0
        var tracks = emptyList<CloudTrack>()
        override suspend fun upload(file: File, progress: (Long, Long?) -> Unit): CloudAudioReceipt {
            uploads++
            return CloudAudioReceipt("audio-$uploads")
        }
        override suspend fun awaitReady(receipt: CloudAudioReceipt): CloudAudioReceipt {
            check(!failReady)
            return receipt
        }
        override suspend fun publish(title: String, tracks: List<CloudTrack>, artwork: String?, existing: CloudPlaylistReceipt?): CloudPlaylistReceipt {
            publications++
            this.tracks = tracks
            check(!failPublish)
            return CloudPlaylistReceipt("playlist")
        }
        override suspend fun findPublished(title: String, tracks: List<CloudTrack>, target: CloudPlaylistReceipt?): CloudPlaylistReceipt? {
            lookups++
            return recovered
        }
        override suspend fun verify(playlist: CloudPlaylistReceipt, title: String, tracks: List<CloudTrack>) = verified
    }
    private class Fixture(root: File) {
        val store = Store()
        val gateway = Gateway()
        var acquisitionAccount: String? = null
        val original = File(root, "original.mp3").apply { writeText("original") }
        val working = File(root, "working")
        val source = AudioCandidate("Song", listOf("Artist"), 1000, AudioOrigin.LOCAL_FILE,
            "content://provider/document/audio%3Aoriginal")
        val job = AudioJob(collection = AudioCollection("Mix", listOf(
            AudioWorkItem(2, "First", source), AudioWorkItem(0, "Second", source)
        )), accountKey = "account")
        val engine = AudioProcessingEngine(store, working, listOf(object : AudioAcquisitionProvider {
            override fun supports(source: AudioCandidate) = true
            override suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit) {
                error("Engine must pass the saved job account")
            }
            override suspend fun acquireForAccount(accountKey: String, source: AudioCandidate, destination: File,
                                                   progress: (Long, Long?) -> Unit) {
                acquisitionAccount = accountKey
                original.copyTo(destination)
            }
        }), object : AudioPreparation {
            override suspend fun inspect(input: File) = AudioMetadata(1000, "audio/mpeg", null, null)
            override suspend fun prepare(input: File, destination: File) = input
        }, { gateway })
        init { store.save(job) }
        fun current() = requireNotNull(store.load(job.id))
        fun directory() = File(working, job.id)
        suspend fun run() = engine.run(job.id, "account")
    }

    @Test fun orderedDuplicatesAndCleanup() { runBlocking {
        val f = Fixture(temp.newFolder())
        val complete = f.run()
        assertEquals(AudioStage.COMPLETE, complete.stage)
        val hash = f.original.inputStream().use { requireNotNull(cleanupAudioHash(it)) }
        assertEquals(mapOf(2 to hash, 0 to hash), complete.sourceSha256)
        assertEquals(complete, AudioJobCodec.decode(AudioJobCodec.encode(complete)))
        assertEquals(listOf(2, 0), f.gateway.tracks.map { it.occurrence })
        assertEquals("account", f.acquisitionAccount)
        assertEquals(1, f.gateway.uploads)
        assertFalse(f.directory().exists())
        assertEquals("original", f.original.readText())
        f.run()
        assertEquals(1, f.gateway.publications)
    } }

    @Test fun resumesSavedUpload() { runBlocking {
        val f = Fixture(temp.newFolder())
        f.gateway.failReady = true
        assertTrue(runCatching { f.run() }.isFailure)
        assertEquals(AudioStage.FAILED, f.current().stage)
        assertEquals(AudioStage.TRANSCODING, f.current().failureStage)
        assertEquals("Yoto audio processing failed or timed out.", f.current().safeFailureDetail())
        assertEquals(1, f.current().uploaded.size)
        f.gateway.failReady = false
        assertEquals(AudioStage.COMPLETE, f.run().stage)
        assertEquals(1, f.gateway.uploads)
        assertNull(f.current().failureStage)
    } }

    @Test fun rejectedPreflightNeverEntersAmbiguousPublication() { runBlocking {
        val f = Fixture(temp.newFolder())
        f.gateway.failPreflight = true
        assertTrue(runCatching { f.run() }.isFailure)
        assertEquals(AudioStage.FAILED, f.current().stage)
        assertEquals(MyoLimit.TOTAL_DURATION, f.current().failureLimit)
        assertFalse(f.current().publicationPending)
        assertEquals(0, f.gateway.publications)
        assertEquals(MyoLimit.TOTAL_DURATION, AudioJobCodec.decode(AudioJobCodec.encode(f.current())).failureLimit)
    } }

    @Test fun ambiguousPublicationDoesNotRepeat() { runBlocking {
        val f = Fixture(temp.newFolder())
        f.gateway.failPublish = true
        assertTrue(runCatching { f.run() }.isFailure)
        assertEquals(AudioStage.NEEDS_RECONCILIATION, f.run().stage)
        assertEquals(1, f.gateway.publications)
        assertTrue(f.directory().exists())
    } }

    @Test fun reconciliationUsesReadOnlyLookupAndNeverPublishesAgain() { runBlocking {
        val f = Fixture(temp.newFolder())
        f.gateway.failPublish = true
        assertTrue(runCatching { f.run() }.isFailure)
        assertTrue(runCatching { f.engine.reconcile(f.job.id, "other") {} }.isFailure)
        assertEquals(0, f.gateway.lookups)
        assertTrue(runCatching { f.engine.reconcile(f.job.id, "account") {} }.isFailure)
        assertTrue(f.current().publicationPending)
        f.gateway.recovered = CloudPlaylistReceipt("saved")
        val recovered = f.engine.reconcile(f.job.id, "account") {}
        assertEquals(AudioStage.COMPLETE, recovered.stage)
        assertTrue(recovered.verified)
        assertEquals("saved", recovered.playlist?.reference)
        assertEquals(1, f.gateway.publications)
        assertFalse(f.directory().exists())
    } }

    @Test fun restorationCanOnlyStartJobsForThePermittedAccount() { runBlocking {
        val f = Fixture(temp.newFolder())
        val manager = AudioJobManager(f.store, f.engine, this) { it == "different" }
        try {
            manager.restore()
            assertTrue(manager.snapshots.value.containsKey(f.job.id))
            assertTrue(runCatching { manager.enqueue(f.job.collection, "account") }.isFailure)
            assertFalse(manager.start(f.job.id, "account"))
            assertEquals(0, f.gateway.uploads)
            assertEquals(AudioStage.QUEUED, f.current().stage)
        } finally {
            manager.close()
        }
    } }

    @Test fun failedVerificationRetainsFilesAndReceipt() { runBlocking {
        val f = Fixture(temp.newFolder())
        f.gateway.verified = false
        assertTrue(runCatching { f.run() }.isFailure)
        assertTrue(f.directory().exists())
        assertNotNull(f.current().playlist)
        f.gateway.verified = true
        assertEquals(AudioStage.COMPLETE, f.run().stage)
        assertEquals(1, f.gateway.publications)
    } }

    @Test fun rejectsWrongAccount() { runBlocking {
        val f = Fixture(temp.newFolder())
        assertTrue(runCatching { f.engine.run(f.job.id, "other") }.isFailure)
        assertEquals(0, f.gateway.uploads)
        assertEquals(AudioStage.QUEUED, f.current().stage)
    } }

    @Test fun checkpointRoundTrip() {
        val f = Fixture(temp.newFolder())
        val job = f.job.copy(uploaded = mapOf(2 to CloudAudioReceipt("receipt")), ready = setOf(2),
            publicationPending = true, stage = AudioStage.NEEDS_RECONCILIATION,
            failureStage = AudioStage.PUBLISHING, failureHttpStatus = 403)
        assertEquals(job, AudioJobCodec.decode(AudioJobCodec.encode(job)))
        assertEquals("Playlist or artwork submission failed. HTTP 403.", job.safeFailureDetail())
        val legacy = org.json.JSONObject(AudioJobCodec.encode(job)).apply {
            remove("failureStage")
            remove("failureHttpStatus")
        }
        assertNull(AudioJobCodec.decode(legacy.toString()).safeFailureDetail())
    }

    @Test fun sourceCleanupProtectsDraftsAndUnfinishedJobs() { runBlocking {
        val f = Fixture(temp.newFolder())
        val first = "content://provider/document/audio%3A1"
        val alias = "content://provider/tree/audio%3Aroot/document/audio%3A1"
        val second = "content://provider/document/audio%3A2"
        val items = listOf(AudioWorkItem(0, "First", f.source.copy(reference = first)),
            AudioWorkItem(1, "Second", f.source.copy(reference = second)))
        val hash = "a".repeat(64)
        val complete = f.job.copy(collection = AudioCollection("Mix", items),
            stage = AudioStage.COMPLETE, verified = true, playlist = CloudPlaylistReceipt("playlist"),
            uploaded = mapOf(0 to CloudAudioReceipt("a"), 1 to CloudAudioReceipt("b")), ready = setOf(0, 1),
            sourceSha256 = mapOf(0 to hash, 1 to hash))
        f.store.save(complete)
        val manager = AudioJobManager(f.store, f.engine, this)
        try {
            assertEquals(listOf(second), manager.cleanupCandidates(complete.id, "account") { setOf(alias) })
            val cover = "content://provider/tree/audio%3Aroot/document/audio%3Athumbnail"
            val pending = AudioJob(collection = AudioCollection("Other", listOf(items[1]), cover), accountKey = "other")
            f.store.save(pending)
            assertEquals(emptyList<String>(), manager.cleanupCandidates(complete.id, "account") { setOf(alias) })
            val deleted = mutableListOf<String>()
            val result = manager.deleteConfirmedSources(complete.id, "account", setOf(first, second), { setOf(alias) },
                verify = { _, _ -> error("Protected sources should not be read") }) { reference, _ ->
                deleted.add(reference); true
            }
            assertEquals(SourceCleanupResult(0, 2), result)
            assertTrue(deleted.isEmpty())
            assertTrue(manager.cleanupCandidates(complete.id, "other") { emptySet() }.isEmpty())
            val changed = manager.deleteConfirmedSources(complete.id, "account", setOf(first), { emptySet() },
                verify = { reference, original -> reference == first && original == "b".repeat(64) }) { _, _ ->
                error("A changed document must not be deleted")
            }
            assertEquals(SourceCleanupResult(0, 1), changed)
            val result2 = manager.deleteConfirmedSources(complete.id, "account", setOf(first), { emptySet() },
                verify = { reference, original -> reference == first && original == hash }) { reference, protectedKeys ->
                assertTrue(audioDocumentKey(cover) in protectedKeys)
                deleted.add(reference); true
            }
            assertEquals(SourceCleanupResult(1, 0), result2)
            assertEquals(listOf(first), deleted)
            f.store.save(complete.copy(sourceSha256 = emptyMap()))
            assertTrue(manager.cleanupCandidates(complete.id, "account") { emptySet() }.isEmpty())
        } finally { manager.close() }
    } }

    @Test fun cleanupRequiresVerifiedCompletion() { runBlocking {
        val f = Fixture(temp.newFolder())
        val manager = AudioJobManager(f.store, f.engine, this)
        try {
            assertTrue(manager.cleanupCandidates(f.job.id, "account") { emptySet() }.isEmpty())
        } finally { manager.close() }
    } }
}
