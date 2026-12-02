package com.cardlab.android

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Metadata-only recovery. Recording references, artwork URLs and source IDs are deliberately omitted.
 * Restored recordings must be rediscovered and explicitly approved again.
 */
class PlaylistDraftStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "playlist-review-draft.json"))

    @Synchronized fun save(review: PlaylistReview) {
        val data = JSONObject().apply {
            put("version", 1)
            put("title", review.title)
            put("tracks", JSONArray().apply {
                review.rows.forEach { row ->
                    put(JSONObject().apply {
                        put("title", row.track.title)
                        put("artists", JSONArray(row.track.artists))
                        put("duration", row.track.durationMs)
                        put("skipped", row.decision == ReviewDecision.SKIPPED)
                    })
                }
            })
        }.toString().toByteArray(Charsets.UTF_8)
        require(data.size <= 5_000_000)
        val stream = file.startWrite()
        try { stream.write(data); file.finishWrite(stream) }
        catch (error: Throwable) { file.failWrite(stream); throw error }
    }

    @Synchronized fun restore(): PlaylistReview? {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        require(bytes.size <= 5_000_000)
        val data = JSONObject(bytes.toString(Charsets.UTF_8))
        check(data.getInt("version") == 1)
        val tracks = data.getJSONArray("tracks")
        return PlaylistReview(data.getString("title"), (0 until tracks.length()).map { index ->
            val row = tracks.getJSONObject(index)
            val artists = row.getJSONArray("artists")
            val track = ImportedTrack(row.getString("title"), (0 until artists.length()).map { artists.getString(it) },
                (row.opt("duration") as? Number)?.toLong())
            TrackReview(track, decision = if (row.getBoolean("skipped")) ReviewDecision.SKIPPED else ReviewDecision.UNREVIEWED)
        })
    }

    @Synchronized fun clear() { file.delete() }
}
