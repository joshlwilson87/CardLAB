package com.cardlab.android

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class SpotifyMetadataClientTest {
    private fun response(request: Request, code: Int, body: String, retry: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Mock")
            .body(body.toResponseBody("application/json".toMediaType())).apply {
                if (retry != null) header("Retry-After", retry)
            }.build()

    @Test fun paginationAndRefreshPreserveDuplicates() = runBlocking {
        val refresh = mutableListOf<Boolean>()
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (++calls) {
                1 -> response(req, 401, "{}")
                2 -> {
                    assertEquals("Bearer fresh", req.header("Authorization"))
                    response(req, 200, """{"items":[{"item":{"name":"Song"}}],"next":"https://api.spotify.com/v1/playlists/id/items?offset=1"}""")
                }
                else -> response(req, 200, """{"items":[null,{"item":{"name":"Song"}}],"next":null}""")
            }
        }.build()
        val client = SpotifyMetadataClient({ force -> refresh.add(force); if (force) "fresh" else "token" }, http)
        val rows = client.importPlaylist(SpotifyPlaylistSummary("id","Mix",null,null)).rows
        assertEquals(listOf(false,true,false), refresh)
        assertEquals(listOf(0,1,2), rows.map { it.position })
        assertNull(rows[1].track)
        assertEquals(rows[0].track, rows[2].track)
    }
    @Test fun rateLimitIsReported() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { response(it.request(),429,"{}","12") }.build()
        try {
            SpotifyMetadataClient({ "token" }, http).playlists()
            fail("Expected rate limit")
        } catch (e: SpotifyApiException) {
            assertEquals(429,e.status)
            assertEquals(12L,e.retryAfterSeconds)
        }
    }
    @Test fun hostilePaginationNeverReceivesToken() = runBlocking {
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor {
            calls++
            response(it.request(),200,"""{"items":[],"next":"https://example.com/v1/steal"}""")
        }.build()
        try {
            SpotifyMetadataClient({ "token" }, http).playlists()
            fail("Expected URL rejection")
        } catch (_: IllegalArgumentException) {
            assertEquals(1,calls)
        }
    }
}
