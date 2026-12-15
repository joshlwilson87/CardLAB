package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SpotifyPodcastImport(
    spotify: SpotifyBrowserAdapter,
    sharedLink: String?,
    feeds: PodcastFeeds,
    canSave: Boolean,
    onSave: (PodcastFeedMatch) -> Unit
) {
    val state by spotify.state.collectAsState()
    val scope = rememberCoroutineScope()
    val discovery = remember(feeds) { SpotifyPodcastDiscovery(feeds) }
    var input by rememberSaveable(sharedLink) { mutableStateOf(sharedLink.orEmpty()) }
    var podcast by remember(sharedLink) { mutableStateOf<SpotifyPodcast?>(null) }
    var matches by remember(sharedLink) { mutableStateOf(emptyList<PodcastFeedMatch>()) }
    var selected by remember(sharedLink) { mutableStateOf<PodcastFeedMatch?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var autoAttempted by remember(sharedLink) { mutableStateOf(false) }
    fun search(link: SpotifyPodcastLink) {
        if (busy) return
        busy = true
        message = null
        podcast = null
        matches = emptyList()
        selected = null
        scope.launch {
            try {
                val metadata = spotify.podcast(link)
                podcast = metadata
                matches = discovery.find(metadata)
                selected = automaticPodcastFeed(matches)
                if (matches.isEmpty()) message =
                    "No public RSS feed was found. Spotify-exclusive shows may only be available in Spotify. You can enter a publisher's RSS URL if you have one."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SpotifyApiException) {
                message = "Spotify could not provide podcast metadata for this link or account."
            } catch (_: Exception) {
                message = "Could not finish podcast discovery. Try again or enter a public RSS URL."
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(sharedLink, state.connected) {
        if (sharedLink != null && state.connected && !autoAttempted) {
            autoAttempted = true
            spotifyPodcastLink(sharedLink)?.let(::search)
        }
    }
    Text("Import from Spotify", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(input, { input = it.take(4096) }, enabled = !busy, singleLine = true,
        label = { Text("Spotify show or episode link") }, modifier = Modifier.fillMaxWidth())
    val link = spotifyPodcastLink(input)
    if (!state.connected) {
        TextButton(onClick = spotify::connect, enabled = !state.busy) { Text("Connect Spotify") }
        state.error?.let { Text(it) }
    } else {
        Button(onClick = { link?.let(::search) }, enabled = link != null && !busy) { Text("Find public RSS feed") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    message?.let { Text(it) }
    podcast?.let {
        if (it.artwork != null) AsyncImage(it.artwork, contentDescription = null, modifier = Modifier.size(80.dp))
        Text(it.title, style = MaterialTheme.typography.titleMedium)
        if (it.publisher.isNotBlank()) Text(it.publisher)
        it.episode?.let { title -> Text("Shared episode: $title") }
    }
    val match = selected
    if (match != null) {
        Text(match.feed.title)
        match.feed.episodes.take(3).forEach { Text(it.title) }
        YotoPodcastHandoff(match.url)
        OutlinedButton(onClick = { onSave(match) }, enabled = canSave) { Text("Add to curated collections") }
    } else if (matches.isNotEmpty()) {
        Text("Choose the publisher’s feed")
        matches.forEach { candidate ->
            OutlinedButton(onClick = { selected = candidate }) {
                Text(listOf(candidate.feed.title, candidate.publisher).filter(String::isNotBlank).joinToString(" · "))
            }
        }
    }
}
