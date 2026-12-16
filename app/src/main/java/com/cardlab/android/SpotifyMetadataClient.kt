package com.cardlab.android

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SpotifyPlaylistSummary(val id: String, val title: String, val artwork: String?, val snapshotId: String?)
data class SpotifyTrackMetadata(val position: Int, val track: ImportedTrack?, val album: String?, val artwork: String?, val isrc: String?, val spotifyUrl: String?, val unavailableReason: String?)
data class SpotifyImport(val playlist: SpotifyPlaylistSummary, val rows: List<SpotifyTrackMetadata>) {
    /** Excludes unavailable rows and Spotify artwork from downstream transfer; UI must show unavailable rows first. */
    fun availablePlaylist() = ImportedPlaylist(playlist.title, rows.mapNotNull { it.track }, null)
}
class SpotifyApiException(val status: Int, val retryAfterSeconds: Long?) : Exception(
    when(status) {
        401 -> "Spotify session expired"
        403 -> "Spotify access denied; check playlist ownership and account allowlist"
        429 -> "Spotify rate limit reached"
        else -> "Spotify request failed (HTTP $status)"
    }
)
class SpotifyMetadataClient(
    private val token: suspend (forceRefresh: Boolean) -> String,
    private val http: OkHttpClient = OkHttpClient()
) {
    private val transport = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private suspend fun request(request: Request): Pair<JSONObject?, SpotifyApiException?> =
        suspendCancellableCoroutine { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Spotify network request failed"))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (it.isSuccessful) JSONObject(requireNotNull(it.body).string()) to null
                            else null to SpotifyApiException(it.code, it.header("Retry-After")?.toLongOrNull())
                        }
                    }
                    if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
                }
            })
        }
    private suspend fun get(url: String): JSONObject {
        val parsed = url.toHttpUrl()
        require(parsed.scheme == "https" && parsed.host == "api.spotify.com" && parsed.port == 443 && parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.encodedPath.startsWith("/v1/"))
        for (attempt in 0..1) {
            val access = token(attempt == 1)
            val result = request(Request.Builder().url(parsed).header("Authorization", "Bearer $access").build())
            result.first?.let { return it }
            val error = requireNotNull(result.second)
            if (error.status != 401 || attempt == 1) throw error
        }
        error("Unreachable")
    }
    internal suspend fun accountName(): String? {
        val profile = get("https://api.spotify.com/v1/me")
        return (profile.opt("display_name") as? String)?.takeIf(String::isNotBlank)
    }

    internal suspend fun podcast(link: SpotifyPodcastLink): SpotifyPodcast {
        val item = get("https://api.spotify.com/v1/${link.kind}s/${link.id}")
        val show = if (link.kind == "episode") item.getJSONObject("show") else item
        val title = show.getString("name").trim()
        require(title.isNotEmpty())
        val artwork = show.optJSONArray("images")?.optJSONObject(0)?.optString("url")
            ?.takeIf { it.startsWith("https://i.scdn.co/") }
        return SpotifyPodcast(title, show.optString("publisher"), artwork,
            if (link.kind == "episode") item.optString("name") else null)
    }

    private suspend fun pages(start: String, consume: (JSONObject?) -> Unit) {
        var next: String? = start
        val visited = mutableSetOf<String>()
        while (next != null) {
            check(visited.size < 1000 && visited.add(next)) { "Spotify pagination limit or loop" }
            val page = get(next)
            val items = page.getJSONArray("items")
            for (i in 0 until items.length()) consume(items.optJSONObject(i))
            next = page.stringOrNull("next")
        }
    }
    suspend fun playlists(): List<SpotifyPlaylistSummary> {
        val result = mutableListOf<SpotifyPlaylistSummary>()
        pages("https://api.spotify.com/v1/me/playlists?limit=50") { item ->
            if (item != null) result.add(SpotifyMetadataParser.playlist(item))
        }
        return result
    }
    suspend fun importPlaylist(playlist: SpotifyPlaylistSummary, progress: (Int) -> Unit = {}): SpotifyImport {
        require(playlist.id.matches(Regex("[A-Za-z0-9]+")))
        val rows = mutableListOf<SpotifyTrackMetadata>()
        pages("https://api.spotify.com/v1/playlists/${playlist.id}/items?limit=50") { item ->
            rows.add(SpotifyMetadataParser.track(item, rows.size))
            progress(rows.size)
        }
        return SpotifyImport(playlist, rows)
    }
}
private fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
private fun JSONObject.artwork(): String? = optJSONArray("images")?.optJSONObject(0)?.stringOrNull("url")

object SpotifyMetadataParser {
    fun playlist(json: JSONObject) = SpotifyPlaylistSummary(json.getString("id"), json.getString("name"), json.artwork(), json.stringOrNull("snapshot_id"))
    fun track(wrapper: JSONObject?, position: Int): SpotifyTrackMetadata {
        val item = wrapper?.optJSONObject("item") ?: wrapper?.optJSONObject("track")
        val title = item?.stringOrNull("name")
        if (item == null || title == null || item.optString("type", "track") != "track") {
            return SpotifyTrackMetadata(position, null, null, null, null, null, "Unavailable or unsupported playlist item")
        }
        val artists = item.optJSONArray("artists") ?: JSONArray()
        val album = item.optJSONObject("album")
        val duration = item.optLong("duration_ms", -1).takeIf { it >= 0 }
        val isrc = item.optJSONObject("external_ids")?.stringOrNull("isrc")
        val track = ImportedTrack(title, (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.stringOrNull("name") },
            duration, item.stringOrNull("id"), album?.stringOrNull("name"), isrc, explicit = item.opt("explicit") as? Boolean, reviewArtworkUrl = album?.artwork())
        return SpotifyTrackMetadata(position, track, album?.stringOrNull("name"), album?.artwork(),
            isrc, item.optJSONObject("external_urls")?.stringOrNull("spotify"), null)
    }
}
