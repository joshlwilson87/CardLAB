package com.cardlab.android

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

internal suspend fun <T> OkHttpClient.readAudioResponse(request: Request, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("Could not reach the audio source"))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use(read) }
                if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
            }
        })
    }

internal class RecordingMetadataHttp(
    private val http: OkHttpClient = publicDownloadClient().newBuilder()
        .retryOnConnectionFailure(false).callTimeout(9, TimeUnit.SECONDS).build(),
    private val minimumGapMs: Long = 650,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private val gate = Mutex()
    private var nextRequest: Long? = null
    private var blockedUntil: Long? = null

    suspend fun get(url: HttpUrl): JSONObject = gate.withLock {
        if (blockedUntil?.let { clock() < it } == true) throw IOException("Audio metadata provider is temporarily unavailable")
        nextRequest?.let { delay((it - clock()).coerceAtLeast(0)) }
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "CardLAB/0.1 (https://github.com/joshlwilson87/CardLAB)").build()
        try {
            http.readAudioResponse(request) { response ->
                if (!response.isSuccessful) {
                    if (response.code == 429 || response.code >= 500) {
                        val seconds = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 600) ?: 60
                        blockedUntil = clock() + seconds * 1_000
                    }
                    throw IOException("Audio metadata request failed")
                }
                val body = requireNotNull(response.body).source()
                check(!body.request(1_048_577))
                JSONObject(body.readUtf8())
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: IOException) {
            if (blockedUntil?.let { clock() < it } != true) blockedUntil = clock() + 10_000
            throw failure
        } finally { nextRequest = clock() + minimumGapMs }
    }
}

internal class CachedRecordingDiscovery(
    private val source: AudioDiscovery,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) : AudioDiscovery {
    private data class Entry(val time: Long, val candidates: List<AudioCandidate>)
    private val gate = Mutex()
    private val entries = object : LinkedHashMap<String, Entry>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 128
    }
    override suspend fun discover(track: ImportedTrack) = search(track, false)
    override suspend fun retry(track: ImportedTrack) = search(track, true)
    private suspend fun search(track: ImportedTrack, retry: Boolean): List<AudioCandidate> = gate.withLock {
        val key = AudioMatcher.songTitle(track.title).lowercase(Locale.ROOT)
        if (key.isBlank()) return@withLock emptyList()
        entries[key]?.let {
            val age = clock() - it.time
            if (age in 0 until (if (it.candidates.isEmpty()) 60_000 else 900_000)
                && (!retry || it.candidates.isNotEmpty())) return@withLock it.candidates
        }
        source.discover(track).also { entries[key] = Entry(clock(), it) }
    }
}

private val allowedAudioExtensions = setOf("mp3", "ogg", "oga", "opus", "flac", "wav", "m4a", "aac", "m4b")
private fun isAudioFile(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in allowedAudioExtensions
private fun JSONObject.text(name: String) = (opt(name) as? String)?.trim()?.takeIf { it.isNotEmpty() }
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
private fun plainText(value: String?): String? = value
    ?.replace(Regex("<[^>]{0,1024}>"), " ")?.replace("&amp;", "&")?.replace("&nbsp;", " ")
    ?.replace(Regex("\\s+"), " ")?.trim()?.take(250)?.takeIf(String::isNotBlank)
private fun recordingDuration(seconds: String?): Long? = seconds?.toDoubleOrNull()?.takeIf {
    it.isFinite() && it > 0 && it < 86_400
}?.let { (it * 1000).toLong() }

/** Conservatively admit only explicit recording-level public-domain status or CC0. */
internal fun recordingPermission(url: String?): String? {
    val parsed = url?.toHttpUrlOrNull() ?: return null
    if (parsed.host !in setOf("creativecommons.org", "www.creativecommons.org") ||
        parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.port != (if (parsed.isHttps) 443 else 80) || parsed.query != null || parsed.fragment != null) return null
    return when (parsed.encodedPath.trimEnd('/')) {
        "/publicdomain/zero/1.0" -> "CC0"
        "/publicdomain/mark/1.0", "/licenses/publicdomain" -> "Public domain"
        else -> null
    }
}

internal class CommonsRecordingDiscovery(private val get: suspend (HttpUrl) -> JSONObject) : AudioDiscovery {
    override suspend fun discover(track: ImportedTrack): List<AudioCandidate> {
        val title = AudioMatcher.songTitle(track.title)
        if (title.isBlank()) return emptyList()
        val url = "https://commons.wikimedia.org/w/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("action", "query").addQueryParameter("format", "json")
            .addQueryParameter("generator", "search").addQueryParameter("gsrsearch", "$title filetype:audio")
            .addQueryParameter("gsrnamespace", "6").addQueryParameter("gsrlimit", "10")
            .addQueryParameter("prop", "imageinfo").addQueryParameter("iiprop", "url|mime|extmetadata|metadata")
            .addQueryParameter("iiextmetadatafilter", "ObjectName|Artist|License|LicenseUrl|LicenseShortName|Restrictions|AttributionRequired")
            .build()
        return parse(get(url))
    }

    companion object {
        internal fun parse(body: JSONObject): List<AudioCandidate> {
            check(!body.has("error") && (body.has("query") || body.has("batchcomplete")))
            val pages = body.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
            return pages.keys().asSequence().mapNotNull { key ->
                val page = pages.optJSONObject(key) ?: return@mapNotNull null
                val file = page.text("title")?.takeIf { it.startsWith("File:") }?.removePrefix("File:") ?: return@mapNotNull null
                if (!isAudioFile(file)) return@mapNotNull null
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
                val mime = info.text("mime").orEmpty()
                if (!mime.startsWith("audio/") && mime != "application/ogg") return@mapNotNull null
                val source = info.text("url")?.toHttpUrlOrNull()
                    ?.takeIf { publicDownloadUrl(it) && it.host == "upload.wikimedia.org" && it.encodedPath.startsWith("/wikipedia/commons/") }
                    ?.newBuilder()?.query(null)?.build() ?: return@mapNotNull null
                val ext = info.optJSONObject("extmetadata") ?: return@mapNotNull null
                fun value(key: String) = ext.optJSONObject(key)?.text("value")
                if (!value("Restrictions").isNullOrBlank() || value("AttributionRequired").equals("true", true)) return@mapNotNull null
                val licenseUrl = value("LicenseUrl")
                val permission = if (licenseUrl != null) recordingPermission(licenseUrl)
                    else if (value("License") == "pd" && value("LicenseShortName").equals("Public domain", true)) "Public domain"
                    else null
                if (permission == null) return@mapNotNull null
                val name = plainText(value("ObjectName")) ?: file.substringBeforeLast('.').replace('_', ' ')
                val stem = if (isAudioFile(name)) name.substringBeforeLast('.') else name
                val title = stem.substringBefore(" - ").take(250).ifBlank { name.take(250) }
                val credit = plainText(value("Artist"))
                val performers = credit?.let { Regex("Performance(?:/Recording)?:\\s*([^;]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) ?: it }
                val composer = credit?.let { Regex("Composition:\\s*([^;]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
                val duration = info.optJSONArray("metadata")?.objects()?.firstOrNull { it.optString("name") == "playtime_seconds" }
                    ?.opt("value")?.toString()
                val landing = "https://commons.wikimedia.org/wiki/".toHttpUrl().newBuilder().addPathSegment("File:$file").build()
                AudioCandidate(title, listOfNotNull(performers), recordingDuration(duration), AudioOrigin.AUTHORIZED_DOWNLOAD,
                    source.toString(), composer = composer,
                    provenance = RecordingProvenance("Wikimedia Commons", permission, landing.toString(), licenseUrl?.replaceFirst("http://", "https://")))
            }.toList()
        }
    }
}

internal class ArchiveRecordingDiscovery(private val get: suspend (HttpUrl) -> JSONObject) : AudioDiscovery {
    override suspend fun discover(track: ImportedTrack): List<AudioCandidate> {
        val title = AudioMatcher.songTitle(track.title)
        if (title.isBlank()) return emptyList()
        val query = "mediatype:audio AND title:\"$title\" AND licenseurl:*"
        val url = "https://archive.org/advancedsearch.php".toHttpUrl().newBuilder()
            .addQueryParameter("q", query).addQueryParameter("fl[]", "identifier")
            .addQueryParameter("fl[]", "licenseurl").addQueryParameter("rows", "12")
            .addQueryParameter("output", "json").build()
        val search = get(url).getJSONObject("response").getJSONArray("docs")
        val ids = search.objects().filter { recordingPermission(it.text("licenseurl")) != null }
            .mapNotNull { it.text("identifier")?.takeIf(ID::matches) }.distinct().take(2)
        var failed = 0
        val found = ids.mapNotNull { id ->
            try {
                parseItem(id, get("https://archive.org/metadata/".toHttpUrl().newBuilder().addPathSegment(id).build()))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed++; null }
        }
        if (failed > 0 && found.isEmpty()) throw IOException("Archive recording metadata unavailable")
        return found
    }

    companion object {
        private val ID = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,149}")

        internal fun parseItem(id: String, body: JSONObject): AudioCandidate? {
            if (!ID.matches(id) || body.optBoolean("is_dark") || body.optString("is_dark") == "true") return null
            val item = body.optJSONObject("metadata") ?: return null
            if (item.text("identifier") != id || item.text("mediatype") != "audio" ||
                item.optString("access-restricted-item").equals("true", true) ||
                item.optString("access_restricted_item").equals("true", true) ||
                item.optString("no-download").equals("true", true)) return null
            val url = item.text("licenseurl") ?: return null
            val permission = recordingPermission(url) ?: return null
            // An item may contain heterogeneous files. Only use single-recording items and their original audio.
            val file = body.optJSONArray("files")?.objects()?.filter {
                it.text("source") == "original" && it.text("name")?.let(::isAudioFile) == true
            }?.singleOrNull() ?: return null
            if (item.text("rights") != null || file.optString("private").equals("true", true) || file.has("rights") ||
                (file.has("licenseurl") && recordingPermission(file.text("licenseurl")) != permission)) return null
            val name = file.text("name")?.takeIf { it.length <= 255 && !it.contains('/') && !it.contains('\\') } ?: return null
            val taggedTitle = file.text("title")
            val itemTitle = item.text("title")
            val embedded = taggedTitle?.let { Regex("^(.+?) - (.+?) - [0-9]{1,3} - (.+)$").matchEntire(it) }
                ?.takeIf { itemTitle.equals("${it.groupValues[1]} - ${it.groupValues[3]}", ignoreCase = true) }
            val artist = file.text("artist") ?: item.text("creator") ?: embedded?.groupValues?.get(1)
            val album = file.text("album") ?: embedded?.groupValues?.get(2)
            val title = plainText(embedded?.groupValues?.get(3) ?: taggedTitle ?: itemTitle) ?: return null
            val source = "https://archive.org/download/".toHttpUrl().newBuilder().addPathSegment(id).addPathSegment(name).build()
            val landing = "https://archive.org/details/".toHttpUrl().newBuilder().addPathSegment(id).build()
            return AudioCandidate(title, listOfNotNull(plainText(artist)),
                recordingDuration(file.text("length")), AudioOrigin.AUTHORIZED_DOWNLOAD, source.toString(),
                album = plainText(album), isrc = file.text("isrc"), composer = plainText(file.text("composer")),
                provenance = RecordingProvenance("Internet Archive", permission, landing.toString(), url.replaceFirst("http://", "https://")))
        }
    }
}
