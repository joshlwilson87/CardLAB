package com.cardlab.android

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal data class SpotifyPodcastLink(val kind: String, val id: String)
internal data class SpotifyPodcast(val title: String, val publisher: String, val artwork: String?, val episode: String?)
internal data class PodcastFeedMatch(val url: String, val publisher: String, val feed: PodcastFeed, val confident: Boolean, val episodeMatches: Boolean)

internal fun spotifyPodcastLink(text: String): SpotifyPodcastLink? {
    for (match in Regex("""https://[^\s<>"]+""").findAll(text.take(4096))) {
        val url = match.value.trimEnd(')', ',', '.').toHttpUrlOrNull() ?: continue
        if (url.host != "open.spotify.com" || !publicDownloadUrl(url)) continue
        val parts = url.pathSegments.dropWhile { it.matches(Regex("intl-[a-zA-Z-]+")) }
        if (parts.size == 2 && parts[0] in setOf("show", "episode") && parts[1].matches(Regex("[A-Za-z0-9]{22}")))
            return SpotifyPodcastLink(parts[0], parts[1])
    }
    return null
}

internal fun podcastMatchKey(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}"), "").replace(Regex("[^\\p{L}\\p{N}]"), "")

internal fun podcastEpisodeMatches(podcast: SpotifyPodcast, feed: PodcastFeed): Boolean {
    val title = podcast.episode?.let(::podcastMatchKey)?.takeIf(String::isNotEmpty) ?: return false
    return feed.episodes.any { podcastMatchKey(it.title) == title }
}

internal fun automaticPodcastFeed(matches: List<PodcastFeedMatch>): PodcastFeedMatch? {
    val confident = matches.filter { it.confident }
    return confident.singleOrNull() ?: confident.filter { it.episodeMatches }.singleOrNull()
}

internal fun confidentPodcastMatch(podcast: SpotifyPodcast, publisher: String, feed: PodcastFeed): Boolean {
    if (podcastMatchKey(podcast.title) != podcastMatchKey(feed.title)) return false
    val publisherMatches = podcastMatchKey(publisher).isNotEmpty() &&
        podcastMatchKey(podcast.publisher) == podcastMatchKey(publisher)
    return publisherMatches || (podcastEpisodeMatches(podcast, feed) && (publisher.isBlank() || podcast.publisher.isBlank()))
}

internal class SpotifyPodcastDiscovery(private val feeds: PodcastFeeds) {
    private val directory = OkHttpClient.Builder().followRedirects(false)
        .callTimeout(12, TimeUnit.SECONDS).build()

    suspend fun find(podcast: SpotifyPodcast): List<PodcastFeedMatch> = withContext(Dispatchers.IO) {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", podcast.title.take(180)).addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast").addQueryParameter("limit", "15").build()
        val results = directory.newCall(Request.Builder().url(url).build()).execute().use {
            check(it.isSuccessful) { "Podcast directory unavailable." }
            val source = requireNotNull(it.body).source()
            check(!source.request(512_001)) { "Podcast directory response too large." }
            JSONObject(source.readUtf8()).getJSONArray("results")
        }
        val title = podcastMatchKey(podcast.title)
        val candidates = (0 until results.length()).mapNotNull { index ->
            val result = results.optJSONObject(index) ?: return@mapNotNull null
            val feed = podcastHandoffFeed(result.optString("feedUrl")) ?: return@mapNotNull null
            val name = podcastMatchKey(result.optString("collectionName"))
            if (name != title && (minOf(name.length, title.length) < 6 ||
                    (!name.contains(title) && !title.contains(name)))) return@mapNotNull null
            feed to result.optString("artistName")
        }.distinctBy { it.first }.sortedByDescending {
            podcastMatchKey(it.second) == podcastMatchKey(podcast.publisher)
        }.take(3)
        candidates.mapNotNull { (link, publisher) ->
            val feed = try { feeds.fetch(link) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { return@mapNotNull null }
            if (feed.episodes.isEmpty()) return@mapNotNull null
            PodcastFeedMatch(link, publisher, feed, confidentPodcastMatch(podcast, publisher, feed),
                podcastEpisodeMatches(podcast, feed))
        }
    }
}
