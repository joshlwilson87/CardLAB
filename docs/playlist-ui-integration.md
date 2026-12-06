# Playlist UI integration

Branch: playlist-ui. Base: 3f32da5da6adf4c7eec89ef3a2c2afcb3e233e11.

Mount PlaylistFlowScreen inside the existing CardLabTheme from the lead-owned navigation. Supply a stable PlaylistReviewSession owned by an activity ViewModel, not a new instance on every recomposition. The session retains full in-memory review state. Metadata-only restart recovery uses private no-backup storage; recording choices must be rediscovered and approved again. Disable persistDrafts for demonstrations. Clear or isolate drafts on account changes.

## Adapter contracts

- PlaylistWorkflowService: Override importText(text, format) to select the explicit CSV/M3U/TEXT parser; importText delegates to the shared import engine (CSV/M3U/plain text); matches returns ordered permitted candidates, best first. Confidence is optional, 0–100. Artwork must be a safe image reference. Preview must suspend until playback ends and stopPreview must stop active playback. Override submit(review, artwork) to preserve original track titles and occurrence positions using AudioCollection.from(review, artwork). submit must durably enqueue work before returning a job ID; it must not return a fake success.
- PlaylistFlowSpotifySource: expose connection and pagination state via StateFlow; connect delegates to OAuth; select retrieves all track metadata before publishing selectedPlaylist. clearSelection clears only the selected playlist, not authentication.
- PlaylistJobsUiSource: expose durable engine job snapshots, retry/cancel by ID. Set verifiedPlaylistId only after cloud verification. Set simulated=true for demo jobs. Job detail must be safe for display and contain no credentials.
- NFC and Card Studio callbacks receive the verified Yoto playlist ID. Lead developer resolves the ID to the existing NFC payload and design metadata. Do not assume the ID itself is an NFC payload.

## Integration checklist

1. Verify current shared model signatures after merging the engine branches; adapt interfaces rather than duplicating engines.
2. Mount host and supply stable session, adapters and existing navigation callbacks.
3. Confirm Spotify pagination, duplicates and playlist ordering.
4. Test cancelled matching, failed matching, retries, skipped tracks and reordered tracks.
5. Test rotation and back navigation; process death restores metadata only; stable candidate identifiers are needed for full approval recovery.
6. Test persistent jobs after restart, partial failure and verified completion.
7. Test NFC and Card Studio handover using a real verified MYO playlist.
8. Check light/dark themes, large font, TalkBack, narrow screens and keyboard.
9. Run assembleDebug, lintDebug, testDebugUnitTest and device smoke tests.

No shared navigation, dependencies, authentication, release signing or upload implementation is changed by this branch. Real provider integration and device verification remain outstanding.

## Concrete engine mapping (inspected branches)

- SpotifyImportService: authorizationIntent and complete(Intent?) are owned by the activity result adapter. playlists() already retrieves the list; expose hasMore=false unless the adapter intentionally pages the loaded results. importPlaylist(summary) returns richer metadata; retain its artwork mapping in memory. Close service on owner disposal.
- AlternativePlaylistImporter.parse(title, input, format): map PlaylistTextFormat by enum name; surface safe import warnings. Do not treat M3U references as permission to download.
- PlaylistDiscovery.match: map RankedAudio candidates in rank order and retain scores. Distinguish provider failures from truly unmatched results.
- AudioPreview: load authorized local content, await READY, play, await ENDED or FAILED, close on cancellation. All controller calls on main thread.
- AudioCollection.from(review, artwork): preserve occurrence identity, original titles and approved order.
- AudioJob: map stages to UI; NEEDS_RECONCILIATION must not offer blind retry. Only verified receipts can enable completion callbacks. Account-filter jobs before displaying them.
- Submission must be idempotent across lifecycle interruptions; UI navigation guards alone do not guarantee exactly-once enqueue. Durable job storage is the engine's responsibility.

Debug PlaylistDemoScreen is intentionally not mounted in shared navigation. It never writes a real draft or cloud job.

## Recording discovery in v0.1.8

Spotify imports metadata. The Audio & artwork menu controls anonymous title searches of Wikimedia Commons and Internet Archive. CardLAB accepts recording-level public-domain and CC0 declarations, skips missing or ambiguous rights, and keeps source and rights information with selected recordings. Open Source in the recording picker to review the provider's original rights statement. Audio previews fetch a bounded prefix. Files with container metadata at the end may need to be previewed separately.

You can import a private permitted catalog from the same menu. Its JSON is an object with a tracks array. Each entry needs title, artists, an optional duration_ms value, an HTTPS url and a permission note. Confirm that you have the necessary usage rights before importing it. Private catalog and download URLs stay in encrypted account storage. A removed or expired link may need to be replaced in a new review.
