package com.cardlab.android

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Private per-account drafts. Only persisted local document references can be restored. */
class PlaylistDraftStore(private val context: Context, private val accountKey: String? = null) {
    private val suffix = accountKey?.also { require(it.matches(Regex("[a-f0-9]{64}"))) }?.let { "-$it" }.orEmpty()
    private val file = AtomicFile(File(context.noBackupFilesDir, "playlist-review-draft$suffix.json"))
    private val reservation = AtomicFile(File(context.noBackupFilesDir, "playlist-submission$suffix.json"))

    @Synchronized fun save(review: PlaylistReview) {
        val data = JSONObject().apply {
            put("version", 2)
            put("title", review.title)
            put("tracks", JSONArray().apply {
                review.rows.forEach { row ->
                    put(JSONObject().apply {
                        put("title", row.track.title)
                        put("artists", JSONArray(row.track.artists))
                        put("duration", row.track.durationMs)
                        put("skipped", row.decision == ReviewDecision.SKIPPED)
                        row.candidate?.takeIf { candidate ->
                            candidate.origin == AudioOrigin.LOCAL_FILE &&
                                AudioPicker.hasReadGrant(context, Uri.parse(candidate.reference))
                        }?.let { candidate ->
                            put("candidate", JSONObject().apply {
                                put("title", candidate.title)
                                put("artists", JSONArray(candidate.artists))
                                put("duration", candidate.durationMs)
                                put("reference", candidate.reference)
                            })
                            put("approved", row.decision == ReviewDecision.APPROVED)
                        }
                    })
                }
            })
        }
        write(file, data)
    }

    @Synchronized fun restore(): PlaylistReview? {
        val data = read(file) ?: return null
        check(data.getInt("version") in 1..2)
        val tracks = data.getJSONArray("tracks")
        return PlaylistReview(data.getString("title"), (0 until tracks.length()).map { index ->
            val row = tracks.getJSONObject(index)
            val track = ImportedTrack(row.getString("title"), row.artists(), row.duration())
            val candidate = row.optJSONObject("candidate")?.let {
                val reference = it.getString("reference")
                if (AudioPicker.hasReadGrant(context, Uri.parse(reference))) {
                    AudioCandidate(it.getString("title"), it.artists(), it.duration(), AudioOrigin.LOCAL_FILE, reference)
                } else null
            }
            val decision = when {
                row.getBoolean("skipped") -> ReviewDecision.SKIPPED
                candidate != null && row.optBoolean("approved") -> ReviewDecision.APPROVED
                else -> ReviewDecision.UNREVIEWED
            }
            TrackReview(track, candidate, decision)
        })
    }

    /** Store the ID before enqueue so a restart after the durable write can reuse it. */
    @Synchronized fun reserveSubmission(review: PlaylistReview, proposedId: String): String {
        requireNotNull(accountKey)
        val key = playlistSubmissionFingerprint(review, accountKey)
        val existing = read(reservation)
        if (existing?.optString("key") == key) return existing.getString("id")
        save(review)
        write(reservation, JSONObject().put("key", key).put("id", proposedId))
        return proposedId
    }

    @Synchronized fun clear() {
        file.delete()
        reservation.delete()
    }

    private fun JSONObject.artists(): List<String> = getJSONArray("artists").let { items ->
        List(items.length()) { items.getString(it) }
    }

    private fun JSONObject.duration(): Long? = (opt("duration") as? Number)?.toLong()

    private fun read(file: AtomicFile): JSONObject? {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        require(bytes.size <= 5_000_000)
        return JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun write(file: AtomicFile, data: JSONObject) {
        val bytes = data.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 5_000_000)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }
}


internal fun playlistSubmissionFingerprint(review: PlaylistReview, accountKey: String): String {
    val snapshot = AudioJob(id = "00000000-0000-0000-0000-000000000000",
        collection = AudioCollection.from(review), accountKey = accountKey)
    return MessageDigest.getInstance("SHA-256")
        .digest(AudioJobCodec.encode(snapshot).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
