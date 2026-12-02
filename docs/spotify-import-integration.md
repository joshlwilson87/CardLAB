# Spotify import integration

Base: playlist-pipeline 3f32da5. No shared model or navigation changes.

## UI contract
- Own one SpotifyImportService in a lifecycle-aware owner, use main thread for connected, authorizationIntent, disconnect and close.
- Launch authorizationIntent using StartActivityForResult; pass result Intent to suspend complete. Show errors without logging tokens or raw URLs.
- Call suspend playlists(), then importPlaylist(summary, force=false, progress={ count -> ... }). Progress counts all rows. Show unavailable rows before explicitly converting with availablePlaylist().
- Display Spotify attribution and links when displaying Spotify metadata/artwork; do not reuse Spotify artwork for printed cards or Yoto uploads without permission. Strip artwork from downstream transfer if needed.
- AlternativePlaylistImporter.parse(title, text, format) returns playlist and warnings. M3U is metadata-only; no automatic URL downloads.
- Use Android OpenMultipleDocuments for audio; retain URI grants when available, or coordinate copying into app-private storage with audio engine. LocalAudioCatalog.inspect returns candidates and unreadable URIs; its progress callback runs on IO, marshal UI updates to main.
- PlaylistDiscovery(listOf(DiscoveryProvider("Local", LocalAudioDiscovery(candidates)))).match(playlist) returns ordered TrackMatches. Show alternatives and failures, distinguish unmatched from failed discovery. Use TrackReview.select(candidate).approve() only after user approval. Never infer approval from score.
- Cache is session-local, five minutes, max eight playlists, snapshot keyed. Force refresh bypasses it. Clear on disconnect.

## Configuration and policy
Existing manifest accepts com.cardlab.android://callback, not spotify-callback. Register exact callback in Spotify dashboard before live test; coordinate any alternative with lead. Public client ID already in SpotifyAuth. No client secret.
Spotify is metadata only. External discovery adapters must independently establish rights and provider terms; no streaming extraction. No concrete external provider shipped here.
Official references:
- https://developer.spotify.com/documentation/web-api/tutorials/code-pkce-flow
- https://developer.spotify.com/documentation/web-api/concepts/redirect_uri
- https://developer.spotify.com/documentation/web-api/reference/get-playlists-tracks
- https://developer.spotify.com/policy

## Acceptance checks
CI compile/lint/unit tests; device login, cancellation, expired token, reconnect, disconnect, playlist pagination, duplicate and unavailable items, rate limiting, local URI grants across restart, audio metadata formats. Confirm current Spotify development-mode account and playlist access limits. No live device tests claimed.

## Optional authorized audio catalog
Import a user-provided JSON document with explicit rights confirmation:
```json
{"tracks":[{"title":"Family song","artists":["Family"],"duration_ms":120000,"url":"https://example.com/recording.mp3","permission":"Our own recording"}]}
```
Call AuthorizedAudioCatalog.parse(json, permissionConfirmed=true), then add DiscoveryProvider("Authorized catalog", catalog) to PlaylistDiscovery. The catalog does not fetch any URL or verify licenses. Display permissionFor(candidate) during review. Preserve the permission note separately if the audio engine needs durable provenance; the shared AudioCandidate does not currently carry it. Do not log or persist signed URLs in unencrypted job records. HTTPS validation is not sufficient for safe acquisition: the audio engine must validate redirects, destination, media type, size and permissions. No Spotify audio extraction or third-party search is implemented.
OAuth pending state is memory-only: retain the service across configuration changes; if the process dies, restart authorization.

## Integration review
Discovery providers run on Dispatchers.Default and have a configurable cooperative timeout (30 seconds by default). Providers must cooperate with cancellation and dispatch blocking IO appropriately. Progress callbacks remain in the caller context. SpotifyImport.availablePlaylist now strips Spotify artwork by default; source metadata remains available for attributed review.
Merge/cherry-pick only after lead approval and green CI. No shared navigation, dependencies, manifest or release changes are included. The lead must coordinate provenance persistence and live OAuth callback registration. Automatic third-party commercial recording discovery is not supplied; user-owned local and explicitly authorized HTTPS catalogs are the implemented sources.
