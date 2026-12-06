# Physical validation log

## Device evidence — NFC follow-up
Follow-up 2026-12-07: user explicitly reports refreshed CardLAB library, found the created playlist, and successfully added it to a blank card. This confirms CardLAB library retrieval and reported NFC write success; not yet physical player playback. No new APK or CI required for this evidence.

## Device evidence — 2026-12-07
2026-12-07: single local recording test. CardLAB job Imported playlist: 1/1 processed, Could not finish, Resume processing. Official Yoto library: matching playlist, one track, 4:40 duration, active playback on This phone. User reported good news with screenshot. Cloud creation verified, phone playback initiated; audible confirmation and physical Yoto/NFC playback outstanding. No duplicate submission requested.

## 7 December 2026 — first physical local-audio job
Owner screenshot: installed CardLAB, job titled "Imported playlist", "Could not finish", "1 of 1 tracks processed", "Resume processing". This is evidence of a ready audio occurrence in the installed app, consistent with upload/transcode completion, not proof of publication or playback. Installed exact revision not independently confirmed. Failure stage/status unavailable on this older UI. Requested owner check official Yoto library for the existing playlist before resuming. Do not blindly create duplicate job or uninstall.

## Lead pass 4 (not executed)
Prioritize the two short authorized local-file test described below. For a signed build containing 04b83815, additionally confirm invalid titles and more than 100 approved tracks cannot be submitted; no need to upload oversized real files merely to test boundaries covered by unit tests. Distinguish official library display, physical player playback, and NFC separately.

## Lead pass 3 (not executed)
After signed installation, test an authorized HTTPS audio file and original-account cancellation/resumption; avoid private URLs or secrets in reports. Confirm ordinary local audio publication and playback first. Do not test against unauthorized services or private-network devices. No new physical evidence in this pass.

## Lead pass 2 device procedure (not executed)
Once a compatible signed build containing e4892142 is installed, use two authorized files through Audio & artwork > Create from audio files. On one selected row use More > Duplicate track, approve all three occurrences, name the test uniquely, submit, start processing, check official Yoto library and play in order. Separately import Spotify metadata, add authorized local recordings, use Options > Match local recordings only, confirm that previously approved/skipped rows remain unchanged and new suggestions require review. On older installed builds duplicate-track and local-only matching options may not exist.

## Lead checkpoint — no new physical evidence
Existing installed signed build may be used for the prioritized local-audio test. New diagnostic code at 7d1615b requires an upgrade signed with the established key before it can be observed on the phone. If failure occurs, report last visible stage and safe HTTP status if shown; do not send private card URLs or tokens. Confirm official Yoto app display and actual playback separately.

Owner-reported evidence from development conversations (not automated tests). No private card URLs, credentials, account names, playlist names, UIDs or screenshots are included in this public repository.

| Test | Outcome |
| --- | --- |
| Early Play Protect scan | No harmful apps found; does not guarantee safety of later builds. |
| Yoto login / library | Playlist list displayed; later management authorization initially failed, then owner confirmed success on newer build. |
| Spotify OAuth / playlist selection | Owner registered exact callback, connected successfully and selected own playlists. 15-track and 17-track imports observed. |
| Review layout | Earlier build clipped controls and track list; subsequent screenshot displayed individual tracks and summary. Full scroll behavior not separately documented. |
| Contemporary recording matching | 0 matched / 17 unmatched observed. Cause not established by screenshot. |
| Studio editing | Basic design creation and save, image aspect preservation, saved design thumbnails confirmed. Frame sizing and fixed canvas refinements require current-build retest. |
| PDF | Print queue preview, PDF export/share and external PDF opening observed; no physical dimensional verification. |
| NFC | Earlier repeated scan loss, subsequent read-only results on compatible cards. Personal RSS card writing previously reported; exact playback/readback pairing not established in this log. Do not infer all card types work. |
| Single acquisition probe | At c392eaa build, owner screenshot reports PASS: callback -> automatic file copy -> CardLAB audio preparation. 3,421,026 bytes, audio/mp4, 279 s. No Yoto upload. |
| Latest batch probe | CI passed; no owner phone result in this handover. |

## Next prioritized physical test
Use the current signed installed CardLAB (confirm version in Settings), not the independently debug-signed probe. Import two short owned/authorized local audio files, include one duplicate occurrence if possible, preview/approve, submit one clearly named test MYO, then inspect the official Yoto app and play on the player. Report exact failing stage/error if blocked; avoid repeated publication if outcome uncertain. No need for new APK if existing build can perform this test.

## Studio print calibration
Card 54 x 85.6 mm, finished sticker 52.4 x 84 mm, printed artwork 54.4 x 86 mm with cutting allowance. Up to ten standard positions per A4. Print at 100%, measure 50 mm reference. Test actual alignment, not just PDF display.

For future entries record date, app version/revision, exact steps, observed result and whether physical playback was independently checked.
