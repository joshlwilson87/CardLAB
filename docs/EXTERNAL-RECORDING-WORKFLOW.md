# External recording workflow

CardLAB imports playlist metadata; it does not acquire YouTube audio. Production review opens immediately with local suggestions instead of blocking on remote discovery. Existing remote permitted-recording search remains available through Options > Retry unmatched or failed.

For each unmatched track, Find on YouTube opens a public search using title and artist. A user can paste a chosen watch/share URL and save/open it through Android's standard app chooser. Only canonical public video IDs are stored in account-bound review drafts, not audio sources, download commands, credentials, cookies or extraction requests. CardLAB neither installs nor controls a third-party downloader. Any acquisition is separately performed by the user outside CardLAB, only for audio they are authorised to obtain and reuse.

Return to the review and tap Import audio files. Android's document picker supports multi-selection. Selected readable audio files are retained via document grants, inspected, matched to unmatched rows using metadata or cautious Artist - Title filename suggestions. Existing choices, approvals and skips are preserved. All new suggestions require review; no upload starts until explicit approval and job start. Manual Recordings selection remains available for uncertain matches.

Device acceptance: import Spotify playlist, open public search and saved video link, switch back, confirm draft survives, select several independently obtained authorised audio files, confirm suggestions and manual replacement, approve, process, verify Yoto library and write NFC. Test cancel picker, wrong filename/version, account change, process restart and previously approved rows. Existing local/direct permitted acquisition remains intact. No changes to companion repository required for this workflow.

## Follow-up usability
Review now shows a missing-audio count and a one-tap Missing audio only filter. Each unreviewed row can directly choose or replace an audio file through Android's document picker, even if file metadata cannot identify the song. The chosen file is inspected, retained and assigned to that row without approving it. Stale review snapshots and approved/skipped rows cannot be overwritten. Saved public video references can be copied with an explicit user tap, and no download-app-specific command is generated. Batch import remains available.
