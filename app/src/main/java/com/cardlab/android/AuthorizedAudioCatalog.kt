package com.cardlab.android

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** A user-supplied catalog, not a search engine or a license verification service. */
data class AuthorizedAudioEntry(
    val title: String,
    val artists: List<String>,
    val durationMs: Long?,
    val url: String,
    val permissionNote: String,
    val album: String? = null,
    val isrc: String? = null,
    val composer: String? = null
) {
    init {
        require(title.isNotBlank())
        require(durationMs == null || durationMs >= 0)
        require(permissionNote.isNotBlank()) { "Audio permission must be recorded" }
        val parsed = requireNotNull(url.toHttpUrlOrNull()) { "Invalid audio URL" }
        require(publicDownloadUrl(parsed)) {
            "Audio URL must use HTTPS without embedded credentials"
        }
    }
    fun candidate() = AudioCandidate(title, artists, durationMs, AudioOrigin.AUTHORIZED_DOWNLOAD, url,
        album, isrc, composer, provenance = RecordingProvenance("Permitted catalog", permissionNote.take(500)))
}

class AuthorizedAudioCatalog(private val entries: List<AuthorizedAudioEntry>) : AudioDiscovery {
    override suspend fun discover(track: ImportedTrack): List<AudioCandidate> =
        AudioMatcher.rank(track, entries.map { it.candidate() }).map { it.candidate }

    fun permissionFor(candidate: AudioCandidate): String? =
        if (candidate.origin != AudioOrigin.AUTHORIZED_DOWNLOAD) null
        else entries.firstOrNull { it.candidate() == candidate }?.permissionNote

    companion object {
        /** Only parse catalogs the user explicitly confirms they have permission to use.
         * No remote fetches, crawling, or automatic downloads occur here.
         */
        fun parse(json: String, permissionConfirmed: Boolean): AuthorizedAudioCatalog {
            require(permissionConfirmed) { "Confirm audio usage rights first" }
            require(json.length <= 5_000_000) { "Catalog exceeds size limit" }
            val rows = JSONObject(json).getJSONArray("tracks")
            require(rows.length() <= 20_000) { "Catalog contains too many tracks" }
            val entries = (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                val artists = row.optJSONArray("artists")
                AuthorizedAudioEntry(
                    row.getString("title"),
                    if (artists == null) emptyList() else (0 until artists.length()).map { artists.getString(it) },
                    if (row.isNull("duration_ms")) null else row.getLong("duration_ms"),
                    row.getString("url"),
                    row.getString("permission"),
                    row.recordingText("album")?.take(250), row.recordingText("isrc")?.take(20),
                    row.recordingText("composer")?.take(250)
                )
            }
            return AuthorizedAudioCatalog(entries)
        }
    }
}
