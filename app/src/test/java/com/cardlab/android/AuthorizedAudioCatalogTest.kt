package com.cardlab.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuthorizedAudioCatalogTest {
    private val json = """{"tracks":[{"title":"Song","artists":["Artist"],"duration_ms":1000,"url":"https://example.com/song.mp3","permission":"My recording"}]}"""
    @Test fun authorizedCatalogReturnsMatchingRecording() = runBlocking {
        val catalog = AuthorizedAudioCatalog.parse(json,true)
        val candidate = catalog.discover(ImportedTrack("Song",listOf("Artist"),1000)).single()
        assertEquals(AudioOrigin.AUTHORIZED_DOWNLOAD,candidate.origin)
        assertEquals("My recording",catalog.permissionFor(candidate))
        assertTrue(catalog.discover(ImportedTrack("Unrelated",listOf("Artist"),1000)).isEmpty())
    }
    @Test(expected = IllegalArgumentException::class) fun confirmationRequired() {
        AuthorizedAudioCatalog.parse(json,false)
    }
    @Test(expected = IllegalArgumentException::class) fun insecureUrlRejected() {
        AuthorizedAudioCatalog.parse(json.replace("https://","http://"),true)
    }
    @Test(expected = IllegalArgumentException::class) fun embeddedCredentialsRejected() {
        AuthorizedAudioCatalog.parse(json.replace("https://","https://user:password@"),true)
    }
    @Test(expected = IllegalArgumentException::class) fun permissionRequired() {
        AuthorizedAudioCatalog.parse(json.replace("My recording",""),true)
    }
}
