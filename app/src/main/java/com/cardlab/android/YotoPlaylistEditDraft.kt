package com.cardlab.android

import org.json.JSONArray
import org.json.JSONObject

/** Local-only editing of linear, single-recording chapters. No network writes. */
internal class YotoPlaylistEditDraft(card: JSONObject) {
    private val original = JSONObject(card.toString())
    val id: String = original.getString("cardId")
    val title: String = original.getString("title")
    private val chapters = mutableListOf<JSONObject>()

    init {
        require(id.matches(Regex("[A-Za-z0-9]{5}")))
        require(!original.optBoolean("deleted"))
        val content = original.getJSONObject("content")
        require(content.optString("playbackType") == "linear")
        val source = content.getJSONArray("chapters")
        for (i in 0 until source.length()) {
            val chapter = source.getJSONObject(i)
            val tracks = chapter.getJSONArray("tracks")
            require(tracks.length() == 1)
            val track = tracks.getJSONObject(0)
            require(track.optString("type") == "audio")
            require(track.optString("trackUrl").matches(Regex("yoto:#[A-Za-z0-9_-]+")))
            chapters.add(JSONObject(chapter.toString()))
        }
    }

    val size: Int get() = chapters.size
    fun trackTitle(index: Int): String = chapters[index].getString("title")
    fun remove(index: Int) { chapters.removeAt(index) }
    fun move(from: Int, to: Int) {
        require(from in chapters.indices && to in chapters.indices)
        chapters.add(to, chapters.removeAt(from))
    }
    fun rename(index: Int, title: String) {
        require(title.isNotBlank() && title == title.trim())
        val chapter = chapters[index]
        chapter.put("title", title)
        chapter.getJSONArray("tracks").getJSONObject(0).put("title", title)
    }

    fun append(track: CloudTrack) {
        val chapter = YotoAudioPayload.create(title, listOf(track))
            .getJSONObject("content").getJSONArray("chapters").getJSONObject(0)
        val used = chapters.map { it.getString("key") }.toSet()
        var n = 1
        while (n.toString().padStart(2, '0') in used) n++
        val key = n.toString().padStart(2, '0')
        chapter.put("key", key).put("overlayLabel", (size + 1).toString())
        chapter.getJSONArray("tracks").getJSONObject(0)
            .put("key", key).put("overlayLabel", (size + 1).toString())
        chapters.add(chapter)
    }

    fun replaceAudio(index: Int, audio: CloudAudioReceipt, title: String? = null) {
        require(index in chapters.indices)
        val item = YotoTranscodedAudio.fromReceipt(audio)
        requireMyoReadyAudio(chapters.mapIndexed { position, chapter ->
            if (position == index) item else readyAudio(chapter.getJSONArray("tracks").getJSONObject(0))
        })
        val chapter = chapters[index]
        val track = chapter.getJSONArray("tracks").getJSONObject(0)
        track.put("trackUrl", "yoto:#${item.hash}")
            .put("duration", item.duration).put("fileSize", item.bytes)
            .put("format", item.format).put("channels", item.channels ?: JSONObject.NULL)
        track.put("uid", "")
        chapter.put("duration", item.duration).put("fileSize", item.bytes)
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { rename(index, it) }
    }

    private fun readyAudio(track: JSONObject) = YotoTranscodedAudio(
        track.getString("trackUrl").removePrefix("yoto:#"), track.getDouble("duration"),
        track.getLong("fileSize"), track.getString("format"), track.opt("channels") as? String
    )

    /** Build an update for the original card, without mutating the draft. */
    fun savePayload(): JSONObject {
        requireMyoShape(title, size)
        val content = originalCard().getJSONObject("content")
        val metadata = originalCard().optJSONObject("metadata") ?: JSONObject()
        val edited = snapshotChapters()
        val audio = mutableListOf<YotoTranscodedAudio>()
        var duration = 0.0
        var bytes = 0L
        for (i in 0 until edited.length()) {
            val chapter = edited.getJSONObject(i)
            val track = chapter.getJSONArray("tracks").getJSONObject(0)
            val item = readyAudio(track)
            audio.add(item)
            duration += item.duration
            bytes = Math.addExact(bytes, item.bytes)
            chapter.put("duration", item.duration).put("fileSize", item.bytes)
            // Update numeric overlays only; preserve custom labels and stable keys.
            for (entry in listOf(chapter, track)) {
                if (entry.optString("overlayLabel").matches(Regex("[0-9]+"))) {
                    entry.put("overlayLabel", (i + 1).toString())
                }
            }
        }
        requireMyoReadyAudio(audio)
        require(duration.isFinite())
        content.put("chapters", edited)
        val media = metadata.optJSONObject("media") ?: JSONObject()
        media.put("duration", duration).put("fileSize", bytes)
        metadata.put("media", media)
        return JSONObject().put("cardId", id).put("title", title)
            .put("content", content).put("metadata", metadata)
    }

    /** Defensive copies prevent callers mutating the draft or original snapshot. */
    fun snapshotChapters(): JSONArray = JSONArray().apply {
        chapters.forEach { put(JSONObject(it.toString())) }
    }
    fun originalCard(): JSONObject = JSONObject(original.toString())
}
