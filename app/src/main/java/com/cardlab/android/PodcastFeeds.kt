package com.cardlab.android

import android.content.Context
import android.util.Xml
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

internal data class PodcastEpisode(val id: String, val title: String, val url: String, val published: Long?)
internal data class PodcastFeed(val title: String, val episodes: List<PodcastEpisode>)
internal enum class PodcastMode { FAVOURITES, DISCOVERY }

internal data class PodcastRecipe(
    val url: String,
    val title: String,
    val episodes: List<PodcastEpisode>,
    val mode: PodcastMode = PodcastMode.FAVOURITES,
    val pinned: Set<String> = emptySet(),
    val listened: Set<String> = emptySet(),
    val maximum: Int = 12,
    val newestFirst: Boolean = true,
    val shuffle: Boolean = false,
    val target: String? = null,
    val pendingJob: String? = null,
    val refreshedAt: Long = 0
) {
    val id get() = opaqueAudioId(url)

    fun refreshed(feed: PodcastFeed): PodcastRecipe {
        val retained = episodes.filter { it.id in pinned }
        return copy(title = feed.title, episodes = (feed.episodes + retained).distinctBy(PodcastEpisode::id),
            refreshedAt = System.currentTimeMillis())
    }

    fun selected(): List<PodcastEpisode> {
        val sorted = episodes.sortedByDescending { it.published ?: Long.MIN_VALUE }
        val byPriority = sorted.filter { it.id in pinned } + if (mode == PodcastMode.DISCOVERY)
            sorted.filterNot { it.id in pinned || it.id in listened } else emptyList()
        val selected = byPriority.take(maximum.coerceIn(1, 40))
        return when {
            shuffle -> selected.shuffled(kotlin.random.Random(id.hashCode() xor selected.map { it.id }.hashCode()))
            newestFirst -> selected.sortedByDescending { it.published ?: Long.MIN_VALUE }
            else -> selected.sortedBy { it.published ?: Long.MAX_VALUE }
        }
    }
}

/** Encrypted account-scoped feed configuration, retained episodes, and checkpoint IDs. */
internal class PodcastStore(context: Context, account: String) {
    private val store = SessionStore(context, "podcast_feeds_$account")

    fun load(): List<PodcastRecipe> = JSONArray(store.load() ?: "[]").objects().map { row ->
        PodcastRecipe(
            row.getString("url"), row.getString("title"), row.getJSONArray("episodes").objects().map { episode ->
                PodcastEpisode(episode.getString("id"), episode.getString("title"), episode.getString("url"),
                    (episode.opt("published") as? Number)?.toLong())
            }, PodcastMode.valueOf(row.getString("mode")),
            row.getJSONArray("pinned").strings(), row.getJSONArray("listened").strings(),
            row.getInt("maximum").coerceIn(1, 40), row.getBoolean("newest"), row.getBoolean("shuffle"),
            row.opt("target") as? String, row.opt("job") as? String, row.optLong("refreshedAt")
        )
    }

    fun save(recipes: List<PodcastRecipe>) {
        require(recipes.size <= 12)
        val rows = JSONArray()
        recipes.forEach { r ->
            rows.put(JSONObject().put("url", r.url).put("title", r.title)
                .put("mode", r.mode.name).put("pinned", JSONArray(r.pinned))
                .put("listened", JSONArray(r.listened)).put("maximum", r.maximum)
                .put("newest", r.newestFirst).put("shuffle", r.shuffle)
                .put("target", r.target).put("job", r.pendingJob).put("refreshedAt", r.refreshedAt)
                .put("episodes", JSONArray().apply {
                    r.episodes.forEach { episode ->
                        put(JSONObject().put("id", episode.id).put("title", episode.title)
                            .put("url", episode.url).put("published", episode.published))
                    }
                }))
        }
        store.save(rows.toString())
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }.toSet()
}

internal class PodcastFeeds {
    private val http = publicDownloadClient().newBuilder()
        .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS).build()

    suspend fun fetch(reference: String): PodcastFeed = withContext(Dispatchers.IO) {
        var url = requireNotNull(reference.toHttpUrlOrNull()?.takeIf(::publicDownloadUrl)) {
            "Enter a public HTTPS RSS feed URL."
        }
        require(reference.length <= 4_096)
        repeat(6) {
            check(publicDownloadUrl(url)) { "Feed redirect is outside the supported HTTPS destinations." }
            val request = Request.Builder().url(url).header("Accept", "application/rss+xml, application/xml, text/xml").build()
            http.newCall(request).execute().use { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    url = response.header("Location")?.let(url::resolve) ?: error("Invalid feed redirect.")
                } else {
                    check(response.isSuccessful) { "Podcast feed request was rejected." }
                    val source = requireNotNull(response.body).source()
                    check(!source.request(2_000_001)) { "Podcast feed is too large." }
                    return@withContext parse(source.inputStream(), url)
                }
            }
        }
        throw IOException("Too many podcast feed redirects.")
    }

    private fun parse(stream: InputStream, base: HttpUrl): PodcastFeed {
        val parser = Xml.newPullParser().apply { setInput(stream, null) }
        var feedTitle = ""
        var channel = false
        var itemDepth = -1
        var title = ""
        var guid = ""
        var published: Long? = null
        var enclosure: String? = null
        val episodes = mutableListOf<PodcastEpisode>()
        var textTag: String? = null
        var text = StringBuilder()
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.DOCDECL -> error("Podcast feed document types are unsupported.")
                XmlPullParser.START_TAG -> {
                    check(parser.depth <= 32) { "Podcast feed nesting is too deep." }
                    val name = parser.name
                    if (parser.depth == 1) require(name == "rss") { "Expected an RSS feed." }
                    if (parser.depth == 2) channel = name == "channel"
                    if (channel && parser.depth == 3 && name == "item") {
                        itemDepth = parser.depth
                        title = ""
                        guid = ""
                        published = null
                        enclosure = null
                    } else if (itemDepth > 0 && parser.depth == itemDepth + 1 && name == "enclosure") {
                        val type = parser.getAttributeValue(null, "type").orEmpty()
                        val raw = parser.getAttributeValue(null, "url")?.takeIf { it.length <= 4_096 }
                        if (type.startsWith("audio/") || type in setOf("", "application/octet-stream", "application/ogg", "application/mp4")) {
                            enclosure = raw?.let(base::resolve)?.takeIf(::publicDownloadUrl)?.toString()
                        }
                    } else if ((itemDepth > 0 && parser.depth == itemDepth + 1 && name in setOf("title", "guid", "pubDate"))
                        || (channel && itemDepth < 0 && parser.depth == 3 && name == "title" && feedTitle.isEmpty())) {
                        textTag = name
                        text = StringBuilder()
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                    if (textTag != null && text.length < 4_096) text.append(parser.text.orEmpty().take(4_096 - text.length))
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == textTag) {
                        val value = text.toString().trim()
                        when (textTag) {
                            "title" -> if (itemDepth > 0) title = value.take(250) else feedTitle = value.take(250)
                            "guid" -> guid = value
                            "pubDate" -> published = parsePodcastDate(value)
                        }
                        textTag = null
                    }
                    if (parser.name == "item" && parser.depth == itemDepth) {
                        enclosure?.let {
                            if (title.isNotBlank() && episodes.size < 160) {
                                episodes.add(PodcastEpisode(opaqueAudioId(guid.ifBlank { it }), title, it, published))
                            }
                        }
                        itemDepth = -1
                    }
                }
            }
        }
        require(feedTitle.isNotBlank()) { "Could not read this RSS feed." }
        return PodcastFeed(feedTitle, episodes.distinctBy(PodcastEpisode::id))
    }
}

internal fun parsePodcastDate(value: String): Long? =
    runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        .recoverCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
