package com.cardlab.android

import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class PublicAudioNetworkTest {
    @Test fun nonPublicLiteralDestinationsRejectedBeforeNetwork() {
        listOf("127.0.0.1", "10.0.0.1", "169.254.169.254", "100.64.0.1",
            "192.0.2.1", "198.18.0.1", "203.0.113.1", "[::1]", "[fc00::1]",
            "[2001:db8::1]", "[2002::1]", "[2001:0::1]", "[3fff::1]",
            "localhost.", "device.local.", "device.localhost.").forEach {
            assertFalse(it, publicDownloadUrl("https://$it/audio".toHttpUrl()))
        }
    }

    @Test fun publicNetworkDestinationsRemainEligible() {
        listOf("example.com", "8.8.8.8", "[2606:4700::1111]").forEach {
            assertTrue(it, publicDownloadUrl("https://$it/audio".toHttpUrl()))
        }
        assertTrue(isPublicAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test fun providerRedirectsRemainConstrained() {
        val commons = RecordingProvenance("Wikimedia Commons", "Permission")
        assertTrue(recordingDownloadAllowed(commons, "https://upload.wikimedia.org/audio".toHttpUrl()))
        assertFalse(recordingDownloadAllowed(commons, "https://example.com/audio".toHttpUrl()))
        assertFalse(recordingDownloadAllowed(null, "https://127.0.0.1/audio".toHttpUrl()))
    }
}
