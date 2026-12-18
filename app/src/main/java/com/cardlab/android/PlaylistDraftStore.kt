package com.cardlab.android

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Private per-account drafts. Restore only persisted document grants and opaque, account-bound download references. */
class PlaylistDraftStore(private val context: Context, private val accountKey: String? = null,
                         guideAttemptId: String? = null) {
    private val suffix = playlistDraftSuffix(accountKey, guideAttemptId)
    private val file = AtomicFile(File(context.noBackupFilesDir, "playlist-review-draft$suffix.json"))
    private val reservation = AtomicFile(File(context.noBackupFilesDir, "playlist-submission$suffix.json"))

    private fun hasAccess(origin: AudioOrigin, reference: String): Boolean = when (origin) {
        AudioOrigin.LOCAL_FILE -> AudioPicker.hasReadGrant(context, Uri.parse(reference))
        AudioOrigin.AUTHORIZED_DOWNLOAD -> accountKey?.let { PermittedAudioStore(context).resolve(it, reference) != null } ?: false
    }

    @Synchronized fun save(review: PlaylistReview, cover: String? = null) {
        val data = JSONObject().apply {
            put("version", 2)
            put("title", review.title)
            put("cover", cover?.takeIf { hasAccess(AudioOrigin.LOCAL_FILE, it) })
            put("tracks", JSONArray().apply {
                review.rows.forEach { row ->
                    put(JSONObject().apply {
                        put("title", row.track.title)
                        put("artists", JSONArray(row.track.artists))
                        put("duration", row.track.durationMs)
                        put("sourceId", row.track.sourceId)
                        put("album", row.track.album)
                        put("isrc", row.track.isrc)
                        put("composer", row.track.composer)
                        put("explicit", row.track.explicit)
                        put("reviewArtworkUrl", row.track.reviewArtworkUrl)
                        put("skipped", row.decision == ReviewDecision.SKIPPED)
                        put("videoLink", row.videoLink?.let(::canonicalYoutubeVideo))
                        put("videoLookup", row.videoLookup?.draftJson())
                        put("videoEdited", row.videoEdited)
                        row.candidate?.takeIf { candidate ->
                            hasAccess(candidate.origin, candidate.reference)
                        }?.let { candidate ->
                            put("candidate", JSONObject().apply {
                                put("title", candidate.title)
                                put("artists", JSONArray(candidate.artists))
                                put("duration", candidate.durationMs)
                                put("reference", candidate.reference)
                                put("origin", candidate.origin.name)
                                put("fileTitle", candidate.fileTitle)
                                putRecordingDetails(candidate)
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
            val track = ImportedTrack(row.getString("title"), row.artists(), row.duration(), row.recordingText("sourceId"),
                row.recordingText("album"), row.recordingText("isrc"), row.recordingText("composer"), row.opt("explicit") as? Boolean, row.recordingText("reviewArtworkUrl"))
            val candidate = row.optJSONObject("candidate")?.let {
                val reference = it.getString("reference")
                val origin = AudioOrigin.valueOf(it.optString("origin", AudioOrigin.LOCAL_FILE.name))
                if (hasAccess(origin, reference)) {
                    AudioCandidate(it.getString("title"), it.artists(), it.duration(), origin, reference,
                        it.recordingText("album"), it.recordingText("isrc"), it.recordingText("composer"), it.recordingProvenance(), it.recordingText("fileTitle"))
                } else null
            }
            val decision = when {
                row.getBoolean("skipped") -> ReviewDecision.SKIPPED
                candidate != null && row.optBoolean("approved") -> ReviewDecision.APPROVED
                else -> ReviewDecision.UNREVIEWED
            }
            TrackReview(track, candidate, decision, (row.opt("videoLink") as? String)?.let(::canonicalYoutubeVideo),
                readPublicVideoLookup(row.optJSONObject("videoLookup")), row.optBoolean("videoEdited"))
        })
    }

    @Synchronized fun restoreCover(): String? = (read(file)?.opt("cover") as? String)
        ?.takeIf { hasAccess(AudioOrigin.LOCAL_FILE, it) }

    /** Store the ID before enqueue so a restart after the durable write can reuse it. */
    @Synchronized fun reserveSubmission(review: PlaylistReview, proposedId: String, cover: String? = null): String {
        requireNotNull(accountKey)
        val key = playlistSubmissionFingerprint(review, accountKey, cover)
        val existing = read(reservation)
        if (existing?.optString("key") == key) return existing.getString("id")
        save(review, cover)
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


/** A tutorial attempt can never read, overwrite, reserve or clear an ordinary draft. */
internal fun playlistDraftSuffix(accountKey: String?, guideAttemptId: String?): String {
    require(accountKey == null || accountKey.matches(Regex("[a-f0-9]{64}")))
    require(guideAttemptId == null || (accountKey != null && guideAttemptId.matches(Regex("[a-f0-9]{32}"))))
    return (accountKey?.let { "-$it" }.orEmpty()) + (guideAttemptId?.let { "-guide-$it" }.orEmpty())
}

internal fun isSavedPlaylistDraft(name: String): Boolean =
    name.matches(Regex("playlist-review-draft(?:-[a-f0-9]{64}(?:-guide-[a-f0-9]{32})?)?\\.json"))

internal fun playlistSubmissionFingerprint(review: PlaylistReview, accountKey: String, cover: String? = null): String {
    val snapshot = AudioJob(id = "00000000-0000-0000-0000-000000000000",
        collection = AudioCollection.from(review, cover), accountKey = accountKey)
    return MessageDigest.getInstance("SHA-256")
        .digest(org.json.JSONObject(AudioJobCodec.encode(snapshot)).apply { remove("createdAt") }.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Inspect all saved drafts, including other accounts. Fail closed on unreadable drafts. */
internal fun savedDraftAudioReferences(context: Context): Set<String> {
    val names = requireNotNull(context.noBackupFilesDir.list()).map {
        it.removeSuffix(".bak").removeSuffix(".new")
    }.filter(::isSavedPlaylistDraft).distinct()
    return names.flatMap { name ->
        val bytes = AtomicFile(File(context.noBackupFilesDir, name)).readFully()
        require(bytes.size <= 5_000_000)
        val draft = JSONObject(bytes.toString(Charsets.UTF_8))
        require(draft.getInt("version") in 1..2)
        val tracks = draft.getJSONArray("tracks")
        (0 until tracks.length()).mapNotNull { index ->
            tracks.getJSONObject(index).optJSONObject("candidate")?.getString("reference")
        } + listOfNotNull(draft.opt("cover") as? String)
    }.toSet()
}
