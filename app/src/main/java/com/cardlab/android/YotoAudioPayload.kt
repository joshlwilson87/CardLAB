package com.cardlab.android

import org.json.JSONArray
import org.json.JSONObject

/** Persist the complete transcoded metadata in the existing opaque receipt field. */
internal data class YotoTranscodedAudio(
    val hash: String, val duration: Double, val bytes: Long,
    val format: String, val channels: String?
) {
    init {
        require(hash.matches(Regex("[A-Za-z0-9_-]+")))
        require(duration.isFinite() && duration > 0 && bytes > 0)
        require(format.isNotBlank())
        require(channels == null || channels in setOf("mono", "stereo"))
    }
    fun receipt() = CloudAudioReceipt(JSONObject().apply {
        put("hash", hash); put("duration", duration); put("bytes", bytes)
        put("format", format); put("channels", channels)
    }.toString())

    companion object {
        fun fromReceipt(receipt: CloudAudioReceipt): YotoTranscodedAudio {
            val obj = JSONObject(receipt.reference)
            return YotoTranscodedAudio(obj.getString("hash"), obj.getDouble("duration"),
                obj.getLong("bytes"), obj.getString("format"), obj.opt("channels") as? String)
        }
        fun fromResponse(transcode: JSONObject): YotoTranscodedAudio {
            val info = transcode.getJSONObject("transcodedInfo")
            val channels = when (val value = info.opt("channels")) {
                1, "1", "mono" -> "mono"
                2, "2", "stereo" -> "stereo"
                null, JSONObject.NULL -> null
                else -> error("Unsupported transcoded channel layout")
            }
            return YotoTranscodedAudio(transcode.getString("transcodedSha256"),
                info.getDouble("duration"), info.getLong("fileSize"), info.getString("format"), channels)
        }
    }
}

/** Based on yoto.dev/myo/uploading-to-cards/ and the card content schema.
 * Cover URL must already be uploaded to Yoto, not an arbitrary source URL.
 */
internal object YotoAudioPayload {
    fun create(title: String, tracks: List<CloudTrack>, coverUrl: String? = null,
               existing: CloudPlaylistReceipt? = null): JSONObject {
        require(title.isNotBlank() && title.length <= 140 && tracks.isNotEmpty())
        require(tracks.map { it.occurrence }.distinct().size == tracks.size)
        val audio = tracks.map { YotoTranscodedAudio.fromReceipt(it.audio) }
        val chapters = JSONArray()
        tracks.forEachIndexed { index, track ->
            val item = audio[index]
            val key = (index + 1).toString().padStart(2, '0')
            val label = (index + 1).toString()
            fun display() = JSONObject().put("icon16x16", JSONObject.NULL)
            val entry = JSONObject().apply {
                put("key", key); put("title", track.title); put("overlayLabel", label)
                put("trackUrl", "yoto:#${item.hash}"); put("type", "audio")
                put("duration", item.duration); put("fileSize", item.bytes)
                put("format", item.format); put("channels", item.channels)
                put("uid", ""); put("display", display())
            }
            chapters.put(JSONObject().apply {
                put("key", key); put("title", track.title); put("overlayLabel", label)
                put("duration", item.duration); put("fileSize", item.bytes)
                put("display", display()); put("defaultTrackDisplay", JSONObject.NULL)
                put("defaultTrackAmbient", JSONObject.NULL)
                put("tracks", JSONArray().put(entry))
            })
        }
        return JSONObject().apply {
            put("title", title)
            existing?.let {
                require(it.reference.matches(Regex("[A-Za-z0-9]{5}")))
                put("cardId", it.reference)
            }
            put("content", JSONObject().put("chapters", chapters).put("playbackType", "linear"))
            put("metadata", JSONObject().apply {
                put("media", JSONObject().put("duration", audio.sumOf { it.duration })
                    .put("fileSize", audio.sumOf { it.bytes }))
                coverUrl?.let { put("cover", JSONObject().put("imageL", it)) }
            })
        }
    }
}
