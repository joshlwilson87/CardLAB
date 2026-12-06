# CardLAB project status — 2026-12-07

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
