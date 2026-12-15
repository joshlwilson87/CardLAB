# Studio UX and public Canva onboarding

Preserve working private gateway, offline editing, saved designs, four themes, shared renderer and verified physical print geometry. No independent release, main merge or production deployment.

## Phase 2: editor
Top app bar Back/Save; consistent outlined icon-label Design, Print queue, Settings buttons; compact face selector and undo/redo; prioritize canvas; contextual native tools and snapping. Per-face Canva state: Design in Canva when unlinked; Edit in Canva and Update artwork when linked. Preserve independent design IDs and existing manual import. Add signed, expiring, single-use return navigation bound to owner/project/face, explicit safe import confirmation, stale callback rejection and fallback manual update. Test process death, face switching, offline and cancellation.

## Phase 3: self-service
Default gateway URL, optional Canva connection, no manual credentials for public users. Design authenticated enrollment using OAuth PKCE and one-time app-bound claim; no anonymous unrestricted bearer issuance. Isolate owners, sessions, designs and exports; device revocation, account deletion and renewal. Preserve private profile compatibility. Detect Canva capabilities and gracefully degrade to basic design/edit/export or manual PNG for unsupported accounts. Verify current Canva public integration review, scopes and redirect requirements before enabling external enrollment. First independent test on second phone/account.

## Phase 4: public beta
Feature flag off by default; enforce global and per-owner quotas, enrollment abuse controls, bounded D1 storage/cleanup and free-tier CPU/request budgets. Fail closed on exhausted quota, never auto-upgrade paid services. Privacy policy, deletion, redacted logs, threat model, cross-owner isolation tests and load tests. No public rollout until approval requirements and acceptance checks are satisfied.

## Handoff
Implement Phase 2 first, then Phase 3 behind disabled flag. Use existing branch and CI. Do not change print geometry or deploy production gateway without separate authorization. Report commits, tests, remaining live checks and next Codex prompt.

## Next release requirement: automatic tracklist label
Add a prominent Generate tracklist action on the rear face, using the associated playlist/card's actual ordered track metadata. Generate a native editable label with optional heading, numbered track titles, optional artist and duration, and theme-aware typography. Default to titles only for readability. Fit within existing trim/safe bounds; adapt font size and columns, preview overflow and warn rather than silently omit tracks or shrink to illegibility. Allow manual edits, regeneration with confirmation before replacing existing artwork, undo, and offline use. Persist generated content with saved designs; do not mutate playlist metadata. Handle missing metadata, empty lists, long titles, Unicode and large playlists. Use shared editor/print renderer; preserve physical print dimensions and Canva links unless user explicitly replaces artwork. Add unit and UI tests for ordering, fitting, persistence and front/rear isolation. Include in next integrated release handoff, not an independent release.

### Tracklist layout acceptance
Use actual font metrics, not character counts. Trim 52.4 × 84 mm; proposed internal inset 2 mm. Compare portrait and landscape with 1–3 columns, preserve reading order, wrap titles with hanging number indents. Rotate content within existing print geometry. Target 10–12 pt, prefer at least 8 pt; reduce spacing and shrink/remove header before sacrificing readability. Allow 6–8 pt only with explicit readability warning and user override; below 6 pt report overflow rather than silently omit tracks. Test 10, 16, 24, 32, 40 tracks, long Unicode titles and actual measured bounds. Generate physical-size print samples for acceptance. Header optional even for short lists. Auto orientation default with manual override.
