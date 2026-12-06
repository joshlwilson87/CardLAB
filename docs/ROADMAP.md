# CardLAB roadmap

## Device evidence — 2026-12-07
Prioritize false failure after successful MYO creation using actual response schema and privacy-safe diagnostic fixtures. Preserve already published playlists. Next prove audible playback and then physical Yoto/NFC. Do not expand external acquisition before resolving this verification issue.

## Lead pass 4
MYO validation follows https://yoto.dev/reference/card-content-schema/ and https://support.yotoplay.com/en_gb/how-much-audio-fits-on-a-make-your-own-card-r1ssdFimfl. Title/count validated before submission; per-track duration and prepared bytes checked before upload; transcoded occurrence totals validated before publication. Conservative decimal MB interpretation. No automatic splitting or destructive edits. Prioritize signed install and physical publication before broadening acquisition.

## Lead pass 3
Hardened existing authorized direct-file route before expanding acquisition. Job identity is now passed explicitly to providers; approved URL resolution, redirect policy and transfer progress check the original active account. Public-network URL policy rejects additional local/special-purpose literal addresses. Next verify CI #148 and physical local audio-to-Yoto publication; signing remains a blocker. Do not infer SealEx clearance.

## Lead pass 2
User-selected authorized files are the independent acquisition route. After adding local recordings to an existing Spotify review, Options > Match local recordings only can fill unassigned tracks without remote searches. Existing selections, approval and skips are retained. More > Duplicate track adds a separately reviewed occurrence. Validate this route before connecting any third-party acquisition service. These changes are not a new download provider.

## Current lead checkpoint
Integration commit 7d1615b adds stage and numeric HTTP-status diagnostics for the upcoming local-audio-to-Yoto test. This is preparation for Gate 2, not proof of publication. Gate 1 remains closed for SealEx production integration. Do not delay the independent local-audio test for a batch acquisition test or cosmetic work.

## Gate 1 — security and acquisition feasibility
The desired workflow is Spotify playlist metadata -> recording discovery/matching -> approval -> permitted audio acquisition -> preparation -> Yoto MYO -> NFC and label. Open catalogues alone did not meet the owner's contemporary music use case. Official YouTube search is a possible discovery route; it does not supply MP3 downloads. Be explicit about service permissions and limitations before spending resources. User-controlled local audio import and authorized direct files remain valid paths. No automatic licence verification system has been requested. Do not bypass access controls or treat a checkbox as authorization from a platform.

A separate external-acquisition probe succeeded for a single recording. Latest batch probe is compiled but not physically tested. Do not merge the probe application ID, test manifest or debug signing into the production app. SealEx is not approved as a permanent dependency; see SECURITY.md. Evaluate secure, independently reviewed components or user-selected file import, and keep acquisition isolated from Yoto/Spotify credentials. Any subsequent implementation must respect permitted acquisition and be gated by security review.

## Gate 2 — prove Yoto publication independently
Use two short authorized local audio files, ideally with a duplicate occurrence, to verify preparation, ordered upload, cloud persistence, official library display and physical Yoto playback. Confirm upload failure recovery and no duplicate publication. This test does not need external acquisition or further authentication changes unless it reveals a defect.

## Gate 3 — integrate and test
After gates 1 and 2, connect approved audio to the existing production workflow; preserve ordering, duplicates, stable identifiers, draft/job isolation, cancellation and explicit user review. Test a small collection before a full playlist. Keep diagnostic outcomes distinguishable (discovery, permission, transfer, preparation, upload, playback).

## Other work
- Studio: fixed canvas/scrolling control pane, proportional image selection frames, in-place text editing, thumbnails/rename, direct PDF download. Validate recent refinements on phone, preserve existing designs.
- NFC: read content first with technical details expandable; preserve personal MYO donor protections and verified memory vs actual playback distinction; inspect maintenance branch before changing it. Donor-free remains experimental.
- Podcasts: selected favourites and fresh episodes, pins, ordering and explicit distinction between observed and manually marked playback.
- Canva: manual PNG import remains usable; connected backend requires actual deployment and live account validation. No paid hosting or public deployment without authorization.
- Release automation: restore original signing configuration in GitHub Actions. No replacement key. Produce signed ZIP for phone; stable promotion only with specific authorization for the tested version. 
