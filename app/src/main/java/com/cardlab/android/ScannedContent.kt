package com.cardlab.android

import com.cardlab.android.nfc.CardEngine
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal data class ScannedContent(
    val card: CardEngine.Inspection,
    val playlist: Playlist? = null,
    val chapters: List<String> = emptyList(),
    val libraryMatch: Boolean = false,
    val cached: Boolean = false,
    val source: String = "NFC record",
    val knownGeneric: Boolean = false,
    val protectedDonor: Boolean = false,
    val destinationEligible: Boolean = false,
    val destinationPolicy: String = "",
    val destinationEvidence: String = "",
    val writeRecovery: String? = null
) {
    val diagnostics: String get() = listOfNotNull(
        card.diagnostics,
        "CardLAB donor flag: " + if (protectedDonor) "Present" else "Absent",
        "Destination evidence: $destinationEvidence",
        "Application policy: $destinationPolicy",
        writeRecovery?.let { "Write recovery: $it" }
    ).joinToString("\n")

    val type: String
        get() = when {
            card.blank -> "Blank or cleared NFC card"
            libraryMatch -> "Personal MYO playlist"
            card.parameterized -> "Parameterized Yoto link"
            card.yotoLink -> "Yoto content"
            else -> "Unknown NFC content"
        }

    fun withLocalData(library: Library, history: List<WriteEntry>): ScannedContent {
        val id = card.contentId
        library.playlists.firstOrNull { id != null && it.id == id }?.let {
            return copy(playlist = it, libraryMatch = true, cached = library.cached,
                source = if (library.cached) "Exact ID match in saved Yoto library" else "Exact ID match in your Yoto library")
        }
        history.firstOrNull { card.fingerprint != null && it.payloadFingerprint == card.fingerprint && it.id == id && id != null }?.let {
            return copy(playlist = Playlist(requireNotNull(id), it.title, null, null), cached = true,
                source = "Exact content match in local write history")
        }
        return this
    }
}

internal data class StudioTrackMetadata(val title: String, val artist: String?, val seconds: Long?, val placeholder: Boolean)
internal data class YotoCardMetadata(val playlist: Playlist, val chapters: List<String>,
    val tracklist: List<StudioTrackMetadata> = emptyList())

internal fun parseTracklist(content: JSONObject?): List<StudioTrackMetadata> {
    val chapters = content?.optJSONArray("chapters") ?: return emptyList()
    val result = mutableListOf<StudioTrackMetadata>()
    fun title(entry: JSONObject?, key: String) =
        (entry?.opt(key) as? String)?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.takeIf(String::isNotEmpty)
    for (index in 0 until chapters.length()) {
        val chapter = chapters.optJSONObject(index)
        val tracks = chapter?.optJSONArray("tracks")
        for (position in 0 until (tracks?.length() ?: 0).coerceAtLeast(1)) {
            val track = tracks?.optJSONObject(position)
            val single = (tracks?.length() ?: 0) <= 1
            val name = title(track, "title") ?: if (single) title(chapter, "title") else null
            val artist = title(track, "artist") ?: title(chapter, "artist")
            val duration = track?.opt("duration") as? Number ?: if (single) chapter?.opt("duration") as? Number else null
            result += StudioTrackMetadata(name ?: "Untitled track ${result.size + 1}", artist,
                duration?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.toLong(), name == null)
        }
    }
    return result
}

internal fun parseScannedMetadata(body: String, expectedId: String, includeTracklist: Boolean = false): YotoCardMetadata? {
    val card = JSONObject(body).optJSONObject("card") ?: return null
    if (card.opt("cardId") != expectedId || card.optBoolean("deleted")) return null
    val title = (card.opt("title") as? String)?.trim()?.takeIf(String::isNotEmpty)?.take(250) ?: return null
    val metadata = card.optJSONObject("metadata")
    val content = card.optJSONObject("content")
    val artwork = sequenceOf(metadata, content)
        .mapNotNull { it?.optJSONObject("cover")?.opt("imageL") as? String }
        .mapNotNull { it.toHttpUrlOrNull()?.takeIf { url -> url.isHttps && url.username.isEmpty() && url.password.isEmpty() } }
        .firstOrNull()?.toString()
    val duration = (metadata?.optJSONObject("media")?.opt("duration") as? Number)
        ?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.toLong()
    val chapters = content?.optJSONArray("chapters")
    val titles = (0 until (chapters?.length() ?: 0).coerceAtMost(100)).mapNotNull { chapterIndex ->
        val chapter = chapters?.optJSONObject(chapterIndex)
        (chapter?.opt("title") as? String)?.trim()?.takeIf(String::isNotEmpty)?.take(250)
    }
    return YotoCardMetadata(Playlist(expectedId, title, artwork, duration), titles, if (includeTracklist) parseTracklist(content) else emptyList())
}
