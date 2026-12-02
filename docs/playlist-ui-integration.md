# Playlist UI integration

Branch: playlist-ui. Base: 3f32da5da6adf4c7eec89ef3a2c2afcb3e233e11.

Mount PlaylistFlowScreen inside the existing CardLabTheme from the lead-owned navigation. Supply a stable PlaylistReviewSession owned by an activity ViewModel, not a new instance on every recomposition. This is in-memory recovery only, not process-death persistence.

## Adapter contracts

- PlaylistWorkflowService: importText delegates to the shared import engine (CSV/M3U/plain text); matches returns ordered permitted candidates, best first. Confidence is optional, 0–100. Artwork must be a safe image reference. Preview must suspend until playback ends and stopPreview must stop active playback. submit must durably enqueue work before returning a job ID; it must not return a fake success.
- PlaylistFlowSpotifySource: expose connection and pagination state via StateFlow; connect delegates to OAuth; select retrieves all track metadata before publishing selectedPlaylist. clearSelection clears only the selected playlist, not authentication.
- PlaylistJobsUiSource: expose durable engine job snapshots, retry/cancel by ID. Set verifiedPlaylistId only after cloud verification. Set simulated=true for demo jobs. Job detail must be safe for display and contain no credentials.
- NFC and Card Studio callbacks receive the verified Yoto playlist ID. Lead developer resolves the ID to the existing NFC payload and design metadata. Do not assume the ID itself is an NFC payload.

## Integration checklist

1. Verify current shared model signatures after merging the engine branches; adapt interfaces rather than duplicating engines.
2. Mount host and supply stable session, adapters and existing navigation callbacks.
3. Confirm Spotify pagination, duplicates and playlist ordering.
4. Test cancelled matching, failed matching, retries, skipped tracks and reordered tracks.
5. Test rotation and back navigation; process death requires secure draft storage and stable candidate identifiers.
6. Test persistent jobs after restart, partial failure and verified completion.
7. Test NFC and Card Studio handover using a real verified MYO playlist.
8. Check light/dark themes, large font, TalkBack, narrow screens and keyboard.
9. Run assembleDebug, lintDebug, testDebugUnitTest and device smoke tests.

No shared navigation, dependencies, authentication, release signing or upload implementation is changed by this branch. Real provider integration and device verification remain outstanding.
