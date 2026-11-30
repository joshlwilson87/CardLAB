package com.cardlab.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleaseAndLibraryTest {
    @Test fun readsDocumentedPlaylistMetadata() {
        val playlists = YotoClient.parseLibrary("""
            {"cards":[
              {"cardId":"A1","title":"Adventure","metadata":{"cover":{"imageL":"https://yoto.io/cover"},"media":{"duration":123.5}}},
              {"cardId":"B2","title":"Bedtime","metadata":{"cover":{"imageL":null}},"content":{"cover":{"imageL":"https://yoto.io/fallback"}}},
              {"cardId":"C3","title":null,"metadata":{"cover":{"imageL":"http://yoto.io/insecure"},"media":{"duration":-1}}},
              {"cardId":"D4","deleted":true},
              {"cardId":"A1","title":"Duplicate"}
            ]}
        """.trimIndent())
        assertEquals(listOf("A1", "B2", "C3"), playlists.map { it.id })
        assertEquals(Playlist("A1", "Adventure", "https://yoto.io/cover", 123), playlists[0])
        assertEquals("https://yoto.io/fallback", playlists[1].artwork)
        assertEquals("Untitled", playlists[2].title)
        assertNull(playlists[2].artwork)
        assertNull(playlists[2].seconds)
    }

    @Test fun distinguishesEmptyLibraryFromWrongEnvelope() {
        assertEquals(emptyList<Playlist>(), YotoClient.parseLibrary("""{"cards":[]}"""))
        assertThrows(org.json.JSONException::class.java) {
            YotoClient.parseLibrary("""{"data":{"cards":[]}}""")
        }
    }

    private fun release() = JSONObject("""
        {"draft":false,"prerelease":false,"tag_name":"v0.1.0","body":"Stable notes",
         "assets":[{"name":"CardLAB-0.1.0.apk","size":123,
         "browser_download_url":"https://github.com/joshlwilson87/CardLAB/releases/download/v0.1.0/CardLAB-0.1.0.apk"}]}
    """.trimIndent())

    @Test fun acceptsOnlyTheCanonicalStableAsset() {
        val parsed = StableRelease.parse(release())
        assertEquals("0.1.0", parsed.version)
        assertEquals("Stable notes", parsed.notes)
        assertEquals(123L, parsed.size)
        val badReleases = listOf(
            release().put("draft", true),
            release().put("prerelease", true),
            release().put("tag_name", "0.1.0"),
            release().put("tag_name", "v0.1.0-beta.1"),
            release().put("assets", JSONArray()),
            release().apply { getJSONArray("assets").getJSONObject(0).put("name", "CardLAB-0.1.0-beta.apk") },
            release().apply { getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://example.com/apk") },
            release().apply { getJSONArray("assets").getJSONObject(0).put("size", StableRelease.MAX_APK + 1) },
            release().apply { getJSONArray("assets").put(getJSONArray("assets").getJSONObject(0)) }
        )
        badReleases.forEach { assertThrows(RuntimeException::class.java) { StableRelease.parse(it) } }
    }
}
