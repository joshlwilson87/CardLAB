# CardLAB consolidated test build

The `consolidated-integration` branch starts at `playlist-integration` and merges the exact Card Studio handover. This is an Android 11+ device-test build, version 0.1.4 (version code 5), with the existing CardLAB application ID and the existing stable update channel.

| Starting point | Revision |
| --- | --- |
| Main | `3c69d0ddd2464d1551e01182a4f6f926e9e7be34` |
| Playlist integration | `64d980aee443f57a4511c98b2c180eb6b5ed232c` |
| Spotify import | `fef510f7fd1679af0324f6b7a81a9926dcc7c76e` |
| Audio and Yoto | `66bbd1e702e93466c0a4b121a51cddd034c5527c` |
| Playlist UI | `77399a3044ca66f11d07dde18a6e3079c42799df` |
| Card Studio | `a34d08228d94be2f35e21f91d21ab77b5a5b2cdc` |
| Consolidation merge | `16176533ff2edbc1afc1fc1c917c550909904174` |

Spotify import, audio and Yoto, and playlist UI were already ancestors of playlist integration. The merge resolved one conflict in `MainActivity.kt`, preserving Card Studio navigation and the NFC reader pause during scan transitions. Playlist integration already had the three main revisions absent from Card Studio (`8455975`, `6e8da40`, `3c69d0d`). Card Studio's manifest, FileProvider paths and backend workflow merged directly.

## Test the integrated flows

1. Upgrade the existing signed installation. Check retained Yoto login, write history and settings. Check library, NFC inspect, separate donor and destination prompts, write readback, overwrite and recovery using disposable generic cards. Confirm physical playback on a Yoto player as a separate test from NFC readback. Donor-free writing is still experimental.
2. Create a playlist directly from multiple local audio files, then try Spotify and text imports. Include duplicate tracks, change their order, add another recording during review and retry unmatched tracks. Exercise MP3, M4A, AAC, WAV, FLAC, OGG and M4B on-device. Verify preview, duration, titles and order in the official Yoto library and confirm the source files remain intact.
3. Queue a job and start it explicitly. Rotate during review and while processing, background the app, restart it, revoke a document grant and return to the app. Test notification permission and cancellation on Android 13+. Disconnect during a publish request and use the saved-playlist check. If verification is inconclusive, inspect the Yoto library before manually resubmitting. Switch between two authorized Yoto accounts and confirm each can see and resume only its own jobs. Include a Yoto account with an empty MYO library.
4. Open Card Studio from Home, the existing library and a verified new MYO job. Check return navigation from all three, gesture controls, front/rear independence, undo/redo, autosave, reopening, saved projects and print queues. Test large and EXIF-rotated images and ensure queued artwork survives cleanup. Test manual Canva PNG import. Check light and dark theme and large Android fonts.
5. Share the A4 PDF through FileProvider. Print at actual size (100%) on A4 adhesive stock using the laser printer's correct media setting. The 50 mm reference must measure 50 mm. Standard sheets fit ten positions. Each physical card measures 54 × 85.6 mm, the finished sticker measures 52.4 × 84 mm after 0.8 mm clearance per edge, and printed artwork measures 54.4 × 86 mm including 1 mm cutting allowance per edge. Check mixed sizes and front/rear pairing and trim to the finished sticker size.

## Live configuration

- Spotify uses PKCE and the exact redirect `com.cardlab.android://callback`. Register it against the app's existing public client ID. In Development Mode, verify the owner has Premium and the testing account is allowlisted. Test playlists the user owns or collaborates on, including pagination. Spotify supplies metadata. Audio comes from the user's selected documents in the integrated UI.
- Yoto library access retains its existing authorization. Connect management when prompted so the existing app registration can grant `openid`, `user:content:manage`, `user:content:view` and `offline_access`. Processing uses the authenticated UserInfo subject from Yoto's issuer. Rows created by earlier development builds under the provisional library-derived identity are not automatically assigned to the current account. Job and review checkpoints survive process exits. Start or resume jobs from the foreground after reopening CardLAB. Cloud verification checks saved content before exposing NFC or Studio actions.
- Reconciliation queries a bounded set of matching MYO titles in the active library and requires a unique result with matching ordered tracks. It does not submit another creation request. Production audio preparation accepts persisted local Android documents. Authorized catalog and cover upload adapters remain available for later wiring, and the Studio gateway deployment is optional for this APK.
- For connected Canva, follow [gateway setup](../canva-backend/README.md) and [Android integration](../CANVA-INTEGRATION.md). Use Node.js 22+, registered Canva client credentials and an exact HTTPS `/oauth/callback` behind a TLS proxy. Keep the SQLite database and vault key persistent and private. Allowlist independently verified exact export hosts. Run a single gateway process and issue a short-lived session on the trusted host. Configure the Android gateway privately and exchange the OAuth ticket, then confirm live entitlements, design ownership and single-page PNG export. Interrupted exports can require restarting the export, and automatic session renewal remains outstanding. Manual Canva PNG import works independently of gateway configuration.

Live Spotify, Yoto management and Canva requests, Android runtime behavior, physical printing, and NFC/player compatibility require separate device validation.
