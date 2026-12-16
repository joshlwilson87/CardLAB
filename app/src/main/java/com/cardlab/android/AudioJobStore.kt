package com.cardlab.android

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AudioJob(
    val id: String = UUID.randomUUID().toString(),
    val collection: AudioCollection,
    val accountKey: String,
    val stage: AudioStage = AudioStage.QUEUED,
    val uploaded: Map<Int, CloudAudioReceipt> = emptyMap(),
    val ready: Set<Int> = emptySet(),
    val playlist: CloudPlaylistReceipt? = null,
    val target: CloudPlaylistReceipt? = null,
    val publicationPending: Boolean = false,
    val verified: Boolean = false,
    val failureStage: AudioStage? = null,
    val failureHttpStatus: Int? = null,
    val failureLimit: MyoLimit? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val sourceSha256: Map<Int, String> = emptyMap()
) {
    init {
        require(UUID.fromString(id).toString() == id)
        require(accountKey.isNotBlank())
        require(uploaded.keys.all { key -> collection.items.any { it.occurrence == key } })
        require(ready.all { it in uploaded })
        require(!verified || playlist != null)
        require(failureHttpStatus == null || failureHttpStatus in 100..599)
    }
}

interface AudioJobStore {
    fun save(job: AudioJob)
    fun load(id: String): AudioJob?
    fun list(): List<AudioJob>
    fun remove(id: String): Boolean = false
}

/** Private, non-backed-up storage. Source references must never be logged.
 * One application-scoped store and coordinator should own all writes.
 */
class PrivateAudioJobStore(context: Context) : AudioJobStore {
    private val root = File(context.noBackupFilesDir, "audio-jobs").apply {
        check(isDirectory || mkdirs())
    }
    private fun file(id: String): AtomicFile {
        require(UUID.fromString(id).toString() == id)
        return AtomicFile(File(root, "$id.json"))
    }
    @Synchronized override fun save(job: AudioJob) {
        val target = file(job.id)
        val bytes = AudioJobCodec.encode(job).toByteArray(Charsets.UTF_8)
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (error: Throwable) {
            target.failWrite(stream)
            throw error
        }
    }
    @Synchronized override fun load(id: String): AudioJob? {
        val target = file(id)
        return try {
            AudioJobCodec.decode(target.readFully().toString(Charsets.UTF_8)).also {
                check(it.id == id)
            }
        } catch (error: java.io.FileNotFoundException) {
            null
        }
    }
    @Synchronized override fun remove(id: String): Boolean {
        val target = file(id)
        target.delete()
        return !target.baseFile.exists() && !File(target.baseFile.path + ".bak").exists() &&
            !File(target.baseFile.path + ".new").exists()
    }
    @Synchronized override fun list(): List<AudioJob> {
        val ids = root.listFiles().orEmpty().mapNotNull {
            val name = it.name.removeSuffix(".bak").removeSuffix(".new")
            if (name.endsWith(".json")) name.removeSuffix(".json") else null
        }.distinct()
        return ids.mapNotNull { load(it) }
    }
}

internal object AudioJobCodec {
    fun encode(job: AudioJob): String = JSONObject().apply {
        put("version", 1)
        put("createdAt", job.createdAt)
        put("id", job.id)
        put("account", job.accountKey)
        put("title", job.collection.title)
        put("artwork", job.collection.artwork)
        put("stage", job.stage.name)
        put("playlist", job.playlist?.reference)
        put("target", job.target?.reference)
        put("pending", job.publicationPending)
        put("verified", job.verified)
        put("failureStage", job.failureStage?.name)
        put("failureHttpStatus", job.failureHttpStatus)
        put("failureLimit", job.failureLimit?.name)
        put("items", JSONArray().apply {
            job.collection.items.forEach { item ->
                put(JSONObject().apply {
                    put("occurrence", item.occurrence)
                    put("title", item.title)
                    put("sourceTitle", item.source.title)
                    put("artists", JSONArray(item.source.artists))
                    put("duration", item.source.durationMs)
                    put("origin", item.source.origin.name)
                    put("reference", item.source.reference)
                    putRecordingDetails(item.source)
                    put("uploaded", job.uploaded[item.occurrence]?.reference)
                    put("ready", item.occurrence in job.ready)
                    put("sourceSha256", job.sourceSha256[item.occurrence])
                })
            }
        })
    }.toString()

    fun decode(value: String): AudioJob {
        val json = JSONObject(value)
        check(json.getInt("version") == 1)
        val rows = json.getJSONArray("items")
        val uploaded = mutableMapOf<Int, CloudAudioReceipt>()
        val ready = mutableSetOf<Int>()
        val sourceSha256 = mutableMapOf<Int, String>()
        val items = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val id = row.getInt("occurrence")
            val artists = row.getJSONArray("artists")
            (row.opt("uploaded") as? String)?.let { uploaded[id] = CloudAudioReceipt(it) }
            if (row.getBoolean("ready")) ready.add(id)
            (row.opt("sourceSha256") as? String)
                ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                ?.let { sourceSha256[id] = it }
            AudioWorkItem(id, row.getString("title"), AudioCandidate(
                row.getString("sourceTitle"),
                (0 until artists.length()).map { artists.getString(it) },
                (row.opt("duration") as? Number)?.toLong(),
                AudioOrigin.valueOf(row.getString("origin")),
                row.getString("reference"), row.recordingText("album"), row.recordingText("isrc"),
                row.recordingText("composer"), row.recordingProvenance()
            ))
        }
        return AudioJob(
            id = json.getString("id"),
            collection = AudioCollection(json.getString("title"), items, json.opt("artwork") as? String),
            accountKey = json.getString("account"),
            stage = AudioStage.valueOf(json.getString("stage")),
            uploaded = uploaded, ready = ready,
            playlist = (json.opt("playlist") as? String)?.let(::CloudPlaylistReceipt),
            target = (json.opt("target") as? String)?.let(::CloudPlaylistReceipt),
            publicationPending = json.getBoolean("pending"),
            verified = json.getBoolean("verified"),
            failureStage = (json.opt("failureStage") as? String)?.let { AudioStage.valueOf(it) },
            failureHttpStatus = (json.opt("failureHttpStatus") as? Number)?.toInt(),
            failureLimit = (json.opt("failureLimit") as? String)?.let { MyoLimit.valueOf(it) },
            createdAt = json.optLong("createdAt", 0L),
            sourceSha256 = sourceSha256
        )
    }
}
