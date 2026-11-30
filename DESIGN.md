# Approved CardLAB design — Playful Geometry
Approved by user 1 Dec 2026. Independent Yoto companion, not official branding.
Tagline: Little cards. Big possibilities.
Palette: butter #FFDF70, coral #F47B67, mint #83C6B5 (light tile #C5E4D9), ink #25252D, cream #FFF8E9. Dark surface #24242C / #36363F. Keep dark text on bright tiles. Native Compose typography with bold headings, 16–24dp corners, no external fonts or animation libraries. Use provided Brand.kt and launcher resources.

## v0.1 screens
- Home dashboard (default): wordmark, settings, yellow Make a card tile, coral Copy tile, mint Read tile, recent history. Bottom navigation Home / Library / History.
- Library: connection status, refresh, search, A–Z, MYO playlist rows; actual artwork and metadata only if returned by API. No fabricated tracks or duration.
- Playlist detail: artwork, title, available metadata, Write to card; experimental direct write clearly identified; donor fallback.
- Scan: selected playlist, large yellow phone/card illustration, waiting status, cancel; source scan coral, step 1/2; read-only inspector mint with expandable technical details.
- Success: mint card/check, Written and verified (memory only), test playback separately; Write another copy, Choose another playlist, Done.
- Batch: count only distinct successfully verified destination UIDs; require removal/new card, no repeated count for same UID; Finish. Reuse payload only in current session.
- History: local successful writes, title/time/method; quick repeat by selecting playlist again. Do not persist raw donor payload or UID in history. Clear history option. Existing protected source UID store remains separate.
- Settings: Yoto connection, system appearance, NFC feedback if implemented, mandatory overwrite protection, licences/version. No nonfunctional controls.
- Errors: coral overwrite warning, current/new content if known; default Use another card. Existing blank-only engine must remain blank-only until explicit UID+payload-bound overwrite is implemented and tested. Unsupported card: yellow warning; only claim unchanged when no write occurred. Interrupted writes must be distinguished from preflight rejection.
- Dark mode follows system; same bright tiles with ink text.

## Later releases only
Audio file import, authorised audio links, Spotify track-list import, playlist editor and upload. Do not show dead controls in v0.1.

## Implementation status
Brand.kt, adaptive icon, splash resources and wordmark are supplied; existing library screen uses theme/header. Dashboard/navigation, batch/history, illustrations and full scan screens still need wiring. Preserve existing NFC safety and auth code; compile early. No Android build or hardware verification performed here.

## UI integration revision
Dashboard, library, playlist selection, scan/success, batch count, local history and settings are now wired in MainActivity.kt and Screens.kt. Inspector is deliberately limited to supported-link detection; technical fields, artwork/track metadata, overwrite and interrupted-write recovery remain pending. History is capped at 200 entries, stores no UID or payload; donor copies have generic labels until matched. No Android compilation performed. Verify NFC removal/rearm, cancellation and lifecycle before release.
