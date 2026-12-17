package com.cardlab.android

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class YotoAudioGateway(
    private val token: suspend () -> String,
    mimeFor: suspend (File) -> String,
    private val coverFor: suspend (String) -> String = { error("Cover upload is not configured") },
    private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false)
        .followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(60, TimeUnit.SECONDS).build()
) : AudioCloudGateway {
    private val transport = YotoAudioTransport(token, mimeFor)
    private val base = "https://api.yotoplay.com/".toHttpUrl()

    private suspend fun request(path: HttpUrl, payload: JSONObject? = null, delete: Boolean = false): JSONObject {
        require(path.host == base.host && path.scheme == "https")
        val builder = Request.Builder().url(path).header("Authorization", "Bearer ${token()}")
            .header("Accept", "application/json")
        if (delete) builder.delete()
        if (payload != null) builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(builder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Yoto content request failed"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            requireYotoSuccess(it.code)
                            val source = requireNotNull(it.body).source()
                            check(!source.request(8L * 1024 * 1024 + 1))
                            JSONObject(source.readUtf8())
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(if (e is YotoHttpFailure) e else IOException("Yoto content response unsuccessful or invalid"))
                    }
                }
            })
        }
    }
    private fun contentUrl(id: String? = null): HttpUrl = base.newBuilder().addPathSegment("content").apply {
        id?.let { require(it.matches(Regex("[A-Za-z0-9_-]{1,128}"))); addPathSegment(it) }
    }.build()

    override suspend fun upload(file: File, progress: (Long, Long?) -> Unit) = transport.upload(file, progress)
    override suspend fun awaitReady(receipt: CloudAudioReceipt) = transport.awaitReady(receipt)

    override suspend fun prepareArtwork(reference: String) = coverFor(reference)

    override fun validatePublication(title: String, tracks: List<CloudTrack>) {
        requireMyoShape(title, tracks.size)
        requireMyoReadyAudio(tracks.map { YotoTranscodedAudio.fromReceipt(it.audio) })
    }

    override suspend fun publish(title: String, tracks: List<CloudTrack>, artwork: String?,
                                 existing: CloudPlaylistReceipt?): CloudPlaylistReceipt {
        val cover = artwork
        val payload = YotoAudioPayload.create(title, tracks, cover, existing)
        if (existing != null) {
            val owned = request(base.newBuilder().addPathSegments("content/mine").build()).getJSONArray("cards")
            check((0 until owned.length()).any {
                owned.getJSONObject(it).optString("cardId") == existing.reference &&
                    !owned.getJSONObject(it).optBoolean("deleted")
            }) { "Target is not an owned MYO playlist" }
            val previous = request(contentUrl(existing.reference)).getJSONObject("card")
            val oldContent = previous.getJSONObject("content")
            val newContent = payload.getJSONObject("content")
            oldContent.put("chapters", newContent.getJSONArray("chapters"))
            oldContent.put("playbackType", "linear")
            payload.put("content", oldContent)
            val metadata = previous.optJSONObject("metadata") ?: JSONObject()
            val newMetadata = payload.getJSONObject("metadata")
            val media = metadata.optJSONObject("media") ?: JSONObject()
            val newMedia = newMetadata.getJSONObject("media")
            media.put("duration", newMedia.getDouble("duration"))
            media.put("fileSize", newMedia.getLong("fileSize"))
            media.put("hasStreams", false)
            metadata.put("media", media)
            if (cover != null) metadata.put("cover", newMetadata.getJSONObject("cover"))
            payload.put("metadata", metadata)
        }
        val result = request(contentUrl(), payload).getJSONObject("card").getString("cardId")
        require(result.matches(Regex("[A-Za-z0-9]{5}")))
        check(existing == null || existing.reference == result)
        return CloudPlaylistReceipt(result)
    }

    private suspend fun requireOwned(id: String) {
        contentUrl(id)
        val owned = request(base.newBuilder().addPathSegments("content/mine").build()).getJSONArray("cards")
        check((0 until owned.length()).any {
            owned.getJSONObject(it).let { card -> card.optString("cardId") == id && !card.optBoolean("deleted") }
        }) { "This item is unavailable in your Yoto library." }
    }

    /** Read-only entry point; ownership is checked before exposing editable content. */
    suspend fun loadEditDraft(id: String): YotoPlaylistEditDraft {
        requireOwned(id)
        val card = request(contentUrl(id)).getJSONObject("card")
        check(card.optString("cardId") == id && !card.optBoolean("deleted"))
        return YotoPlaylistEditDraft(card)
    }

    /** Save against the original ID, rejecting stale drafts before publication. */
    suspend fun saveEditDraft(draft: YotoPlaylistEditDraft, progress: (PlaylistEditProgress) -> Unit = {}) {
        val payload = draft.savePayload()
        val id = draft.id
        requireOwned(id)
        val current = request(contentUrl(id)).getJSONObject("card")
        val original = draft.originalCard()
        check(current.optString("cardId") == id && !current.optBoolean("deleted"))
        // An earlier save may have succeeded despite a lost response.
        if (matchesSavedEdit(current, payload)) return
        if (!sameEditableContent(current, original)) {
            throw PlaylistEditFailure("The playlist changed on Yoto. Reopen it before saving.")
        }
        progress(PlaylistEditProgress("Saving changes to the existing playlist…"))
        var writeFailure: Exception? = null
        val savedId = try {
            request(contentUrl(), payload).getJSONObject("card").optString("cardId").takeIf { it.isNotEmpty() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Never automatically repeat a potentially successful POST.
            writeFailure = failure
            null
        }
        if (savedId != null && savedId != id) {
            throw PlaylistEditFailure("Yoto returned a different playlist. Reload before making further changes.")
        }
        progress(PlaylistEditProgress("Verifying the saved tracks on Yoto…"))
        repeat(4) { attempt ->
            try {
                val verified = request(contentUrl(id)).getJSONObject("card")
                if (verified.optString("cardId") == id && !verified.optBoolean("deleted") &&
                    matchesSavedEdit(verified, payload)) return
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (writeFailure == null) writeFailure = failure
            }
            if (attempt < 3) delay(1500)
        }
        throw IllegalStateException(
            "Save could not be confirmed. Reload the playlist before making further changes.",
            writeFailure
        )
    }

    private fun sameEditableContent(a: JSONObject, b: JSONObject): Boolean =
        a.optString("title") == b.optString("title") &&
            playlistJsonEqual(a.opt("content"), b.opt("content")) &&
            playlistJsonEqual(a.opt("metadata"), b.opt("metadata"))

    private fun matchesSavedEdit(actual: JSONObject, expected: JSONObject): Boolean {
        val normalised = JSONObject(actual.toString())
        val chapters = expected.getJSONObject("content").getJSONArray("chapters")
        val saved = normalised.optJSONObject("content")?.optJSONArray("chapters") ?: return false
        for (i in 0 until chapters.length()) {
            val track = chapters.getJSONObject(i).getJSONArray("tracks").getJSONObject(0)
            if (track.opt("uid") != "") continue
            // Yoto can assign a new UID on save. Other track fields and existing UIDs must still match.
            saved.optJSONObject(i)?.optJSONArray("tracks")?.optJSONObject(0)?.put("uid", "")
        }
        return sameEditableContent(normalised, expected)
    }

    suspend fun rename(id: String, title: String) {
        require(title.isNotBlank() && title == title.trim() && title.length <= MYO_TITLE_MAX)
        requireOwned(id)
        val previous = request(contentUrl(id)).getJSONObject("card")
        check(previous.optString("cardId") == id && !previous.optBoolean("deleted"))
        // Keep the original content, including podcast feed metadata and streaming tracks.
        val payload = JSONObject().put("cardId", id).put("title", title)
            .put("content", previous.getJSONObject("content"))
            .put("metadata", previous.optJSONObject("metadata") ?: JSONObject())
        val saved = request(contentUrl(), payload).getJSONObject("card")
        check(saved.optString("cardId") == id && saved.optString("title") == title) {
            "Yoto could not confirm the new title. Refresh your library before retrying."
        }
    }

    suspend fun delete(id: String) {
        requireOwned(id)
        check(request(contentUrl(id), delete = true).optString("status") == "ok") {
            "Yoto could not confirm deletion. Refresh your library before retrying."
        }
    }

    /** Artwork-only update: retain the existing content and metadata, never rebuild tracks. */
    suspend fun updateArtwork(id: String, localReference: String) {
        artworkStage("Checking playlist ownership") { requireOwned(id) }
        val cover = artworkStage("Uploading cover image") { coverFor(localReference) }
        val previous = artworkStage("Reading existing playlist") { request(contentUrl(id)).getJSONObject("card") }
        check(previous.optString("cardId") == id && !previous.optBoolean("deleted"))
        val content = previous.getJSONObject("content")
        val metadata = previous.optJSONObject("metadata") ?: JSONObject()
        val oldCover = metadata.optJSONObject("cover") ?: JSONObject()
        oldCover.put("imageL", cover)
        metadata.put("cover", oldCover)
        val payload = JSONObject().put("cardId", id).put("title", previous.getString("title"))
            .put("content", content).put("metadata", metadata)
        val result = artworkStage("Saving playlist artwork") { request(contentUrl(), payload).getJSONObject("card") }
        check(result.optString("cardId") == id) { "Artwork update returned an unexpected playlist." }
        repeat(4) { attempt ->
            val saved = artworkStage("Verifying saved artwork") { request(contentUrl(id)).getJSONObject("card") }
            if (saved.optString("cardId") == id &&
                saved.optJSONObject("metadata")?.optJSONObject("cover")?.optString("imageL") == cover &&
                saved.optJSONObject("content")?.optJSONArray("chapters")?.toString() ==
                    content.optJSONArray("chapters")?.toString()) return
            if (attempt < 3) delay(1500)
        }
        error("Artwork update could not be verified. Refresh the library before retrying.")
    }

    private suspend fun <T> artworkStage(stage: String, block: suspend () -> T): T {
        try { return block() }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (failure: YotoHttpFailure) {
            throw IllegalStateException("$stage failed (HTTP ${failure.status}).", failure)
        }
        catch (failure: Exception) {
            throw IllegalStateException("$stage failed. Check the selected image and Yoto access.", failure)
        }
    }

    override suspend fun findPublished(title: String, tracks: List<CloudTrack>,
                                       target: CloudPlaylistReceipt?): CloudPlaylistReceipt? {
        if (target != null) return target.takeIf { verify(it, title, tracks) }
        val owned = request(base.newBuilder().addPathSegments("content/mine").build()).getJSONArray("cards")
        val candidates = (0 until owned.length()).mapNotNull { index ->
            val card = owned.getJSONObject(index)
            card.optString("cardId").takeIf {
                !card.optBoolean("deleted") && card.optString("title") == title &&
                    it.matches(Regex("[A-Za-z0-9]{5}"))
            }
        }.distinct()
        if (candidates.size > 10) return null
        var found: CloudPlaylistReceipt? = null
        for (id in candidates) {
            val card = request(contentUrl(id)).getJSONObject("card")
            if (matches(card, id, title, tracks)) {
                if (found != null) return null
                found = CloudPlaylistReceipt(id)
            }
        }
        return found
    }

    override suspend fun verify(playlist: CloudPlaylistReceipt, title: String, tracks: List<CloudTrack>): Boolean {
        repeat(4) { attempt ->
            val card = request(contentUrl(playlist.reference)).getJSONObject("card")
            if (matches(card, playlist.reference, title, tracks)) return true
            if (attempt < 3) delay(1500)
        }
        return false
    }

    companion object {
        internal fun matches(card: JSONObject, id: String, title: String, tracks: List<CloudTrack>): Boolean {
            if (card.optString("cardId") != id || card.optString("title") != title || card.optBoolean("deleted")) return false
            val chapters = card.optJSONObject("content")?.optJSONArray("chapters") ?: return false
            if (chapters.length() != tracks.size) return false
            return tracks.withIndex().all { (index, expected) ->
                val chapter = chapters.optJSONObject(index) ?: return@all false
                val entries = chapter.optJSONArray("tracks") ?: return@all false
                val entry = entries.optJSONObject(0) ?: return@all false
                entries.length() == 1 && chapter.optString("title") == expected.title &&
                    entry.optString("title") == expected.title &&
                    entry.optString("trackUrl") == "yoto:#${YotoTranscodedAudio.fromReceipt(expected.audio).hash}"
            }
        }
    }
}

/** Object key order is immaterial; array order remains significant. */
internal fun playlistJsonEqual(a: Any?, b: Any?): Boolean = when {
    a is JSONObject && b is JSONObject -> {
        val keys = a.keys().asSequence().toSet()
        keys == b.keys().asSequence().toSet() &&
            keys.all { playlistJsonEqual(a.opt(it), b.opt(it)) }
    }
    a is org.json.JSONArray && b is org.json.JSONArray ->
        a.length() == b.length() &&
            (0 until a.length()).all { playlistJsonEqual(a.opt(it), b.opt(it)) }
    a is Number && b is Number ->
        java.math.BigDecimal(a.toString()).compareTo(java.math.BigDecimal(b.toString())) == 0
    a == null || b == null -> a === b
    else -> a == b
}
