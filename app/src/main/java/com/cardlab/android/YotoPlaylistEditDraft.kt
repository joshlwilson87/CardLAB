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

    /** Defensive copies prevent callers mutating the draft or original snapshot. */
    fun snapshotChapters(): JSONArray = JSONArray().apply {
        chapters.forEach { put(JSONObject(it.toString())) }
    }
    fun originalCard(): JSONObject = JSONObject(original.toString())
}
