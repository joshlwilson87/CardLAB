# CardLAB project status — 2026-12-07

## Device evidence — NFC follow-up
User confirmed CardLAB library refresh retrieved the newly created MYO playlist and successfully wrote it to a blank NFC card. Physical card insertion and audible playback still awaiting confirmation.

## Device evidence — 2026-12-07
Physical single-track test on user's existing installed CardLAB (exact installed revision not established): CardLAB reported Could not finish, 1 of 1 tracks processed, Resume processing. Official Yoto app subsequently displayed Imported playlist, correct single track and 4:40 duration, with active phone playback controls. This establishes successful cloud creation and playback initiation; audible output and physical player/NFC remain to be confirmed. Build #149 passed. Do not resubmit this job.

## 7 December 2026 physical-test checkpoint
Integration 04b83815 passed Android build #149. Signed trial #10 failed. Owner's installed-build screenshot shows one of one tracks processed, then job failed. Likely post-transcode failure; exact stage unknown. Official Yoto library and playback check pending. No proof of end-to-end publication.

## Lead pass 4
- Acquisition security commit f464111 passed Android build #148 (repository tests, debug assembly, lint and unit tests).
- Integration advanced to 04b83815ba4f8518cc95a0bb14dbd5d01c101909 for MYO limit validation before submission, upload and publication. [CI #149](https://github.com/joshlwilson87/CardLAB/actions/runs/47698388842) running at checkpoint; [signed trial #10](https://github.com/joshlwilson87/CardLAB/actions/runs/47698389117) failed.
- No new physical evidence. The next meaningful milestone is signing recovery and a real local audio publication test, rather than speculative feature growth.

## Lead pass 3
- Local matching and duplicate tracks at e4892142 passed Android build #147, including repository tests, debug assembly, lint and unit tests.
- Integration advanced to f464111460778783ef03b21c76cbb41d114b87ef for original-account acquisition binding and public-network hardening. [CI #148](https://github.com/joshlwilson87/CardLAB/actions/runs/47682987580) running at checkpoint; [signed trial #9](https://github.com/joshlwilson87/CardLAB/actions/runs/47682987562) failed.
- No new physical verification or external provider integration.

## Lead pass 2
- Audio diagnostics commit 7d1615b passed Android build #146 (repository tests, assembleDebug, lintDebug and unit tests).
- Integration advanced to e4892142ab593f087ff863704657967d4d54d52d: local-only recording matching in existing review and explicit duplicate occurrence insertion. [Build #147](https://github.com/joshlwilson87/CardLAB/actions/runs/47682136351) pending at checkpoint; [signed trial #8](https://github.com/joshlwilson87/CardLAB/actions/runs/47682136560) failed.
- No new physical verification; main, SealEx probe, version and signing identity unchanged.

## Lead takeover checkpoint — 2026-12-07
- Live integration head advanced to 7d1615b80308a3cb65a4907b90b63ca17eae55e3 (privacy-safe audio failure diagnostics). [CI #146](https://github.com/joshlwilson87/CardLAB/actions/runs/47681775047) was running at checkpoint; [signed trial #7](https://github.com/joshlwilson87/CardLAB/actions/runs/47681775048) failed. The previous baseline below remains the last confirmed successful integration CI at this checkpoint.
- All six handover documents and live branch heads were independently read. No new physical verification; app version/signing identity unchanged.
- Prototype and main unchanged. No release or merge performed.

This is a point-in-time handover, not a claim that all implemented features work on hardware. Re-read live branch heads and CI before work. The public repository is authoritative for code; device observations are separately attributed to owner reports.

## Current baselines
- consolidated-integration: ca8eacaf9ab4f3d1709ebcdbb7ab534fdb663ee6; app 0.1.8 (version code 9), Android 11+, package com.cardlab.android, Kotlin/Compose.
- Android CI at exact integration head: [passed](https://github.com/joshlwilson87/CardLAB/actions/runs/47592010677).
- sealex-poc: 14c2a94d90674490c566f1258b9e6c3d18384481; independent debug probe, [CI passed](https://github.com/joshlwilson87/CardLAB/actions/runs/47680420876). Batch probe physical validation outstanding.
- main: 3c69d0ddd2464d1551e01182a4f6f926e9e7be34.
- Latest published stable release: v0.1.3, APK attached. v0.1.5 and v0.1.6 are drafts without assets. No v0.1.7/0.1.8 published release was returned.
- Signed trial workflow at integration head: [failed](https://github.com/joshlwilson87/CardLAB/actions/runs/47592010680), specifically at signing configuration, before checkout/compilation. Debug CI is NOT a signed upgrade.

## Confirmed on owner phone
Yoto authorization (after v0.1.7 issuer-signed token fix), Spotify authorization (after dashboard callback registration), selecting a Spotify playlist, track metadata import, review list visible after layout fix. Studio thumbnails, image aspect preservation, basic editing, saving, print queue, PDF generation/sharing/opening previously observed. Single authorized external recording acquisition through separate probe: callback, automatic copy and CardLAB audio preparation succeeded (3,421,026 bytes, audio/mp4, 279 seconds); no Yoto upload in that probe.

## Implemented, not fully verified
Spotify metadata pipeline, open recording discovery (Wikimedia Commons and Internet Archive), persistent preparation jobs, audio upload/transcode/MYO publication and recovery, podcasts, NFC identification/maintenance, Studio improvements, connected Canva gateway. See existing integration documents and inspect actual source before assuming coverage. Real Yoto upload, playback, batch acquisition, automatic recording search/matching for desired contemporary playlists, connected Canva and printing accuracy remain unverified.

## Priority
Security gate on third-party acquisition software; prove authorized file handoff across multiple recordings and one complete local-audio-to-Yoto playlist before broad expansion. Do not promise unrestricted downloading. See ROADMAP.md, SECURITY.md and DEVICE-TESTS.md.

## Owner workflow
Ordinary ChatGPT + GitHub for scoped changes and review, GitHub Actions for CI, Codex for genuine Android/environment/signing tasks. Single C/c means continue development, not a status-only reply. Keep responses concise and conclude with Awaiting you / Awaiting Codex / Ready to continue. Ready means another continue request is useful, not merely technically possible.
