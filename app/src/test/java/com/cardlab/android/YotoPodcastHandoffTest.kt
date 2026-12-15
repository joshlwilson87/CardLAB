package com.cardlab.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YotoPodcastHandoffTest {
    @Test fun preservesThePublisherFeedExactlyForCopying() {
        val feed = "https://podcast.example.org/feed.xml?source=Yoto%2BCard"
        assertEquals(feed, podcastHandoffFeed("  $feed  "))
    }

    @Test fun rejectsNonPublicAndSpotifyLinks() {
        listOf("", "http://podcast.example.org/rss", "https://localhost/rss",
            "https://127.0.0.1/rss", "https://user:password@podcast.example.org/rss",
            "https://open.spotify.com/show/abc", "https://open.spotify.com/episode/abc",
            "https://podcast.example.org/feed#episode").forEach { assertNull(podcastHandoffFeed(it)) }
    }
}
