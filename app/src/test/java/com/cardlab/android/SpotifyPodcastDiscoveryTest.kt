package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class SpotifyPodcastDiscoveryTest {
    private val id = "1234567890abcdefghijkl"
    @Test fun picksShowOrEpisodeFromShareText() {
        assertEquals(SpotifyPodcastLink("show", id), spotifyPodcastLink("Listen https://open.spotify.com/show/$id?si=abc"))
        assertEquals(SpotifyPodcastLink("episode", id), spotifyPodcastLink("https://open.spotify.com/intl-de/episode/$id"))
        assertNull(spotifyPodcastLink("https://open.spotify.com.evil.example/show/$id"))
        assertNull(spotifyPodcastLink("https://open.spotify.com/track/$id"))
    }

    @Test fun checksTitleAndPublisherAndUsesEpisodeToBreakATie() {
        val show = SpotifyPodcast("A Great Show", "Publisher", null, "New Episode")
        val feed = PodcastFeed(show.title, listOf(PodcastEpisode("id", "New episode", "https://example.org/audio", null)))
        assertTrue(confidentPodcastMatch(show, "PUBLISHER", feed))
        assertFalse(confidentPodcastMatch(show, "Different publisher", feed))
        assertFalse(confidentPodcastMatch(show, show.publisher, feed.copy(title = "Another show")))
        val a = PodcastFeedMatch("https://example.org/rss", show.publisher, feed, true, true)
        val b = a.copy(url = "https://example.net/rss", episodeMatches = false)
        assertEquals(a, automaticPodcastFeed(listOf(a, b)))
        assertNull(automaticPodcastFeed(listOf(a, b.copy(episodeMatches = true))))
        assertNull(automaticPodcastFeed(listOf(a.copy(confident = false))))
    }
}
