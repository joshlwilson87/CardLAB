# Lead developer handover

## Device evidence — NFC follow-up
Single-recording physical test now extends to CardLAB library refresh and reported successful blank-card write. Preserve current NFC behavior; false failure in processing job remains outstanding. Await physical card playback confirmation.

## Device evidence — 2026-12-07
New physical milestone: existing installed CardLAB successfully created Imported playlist in official Yoto library; one track 4:40 and active phone playback shown, despite CardLAB failure UI. Exact failure stage and installed revision not yet known. Integration 04b83815 build #149 passed, signed trial #10 failed. Prioritize verification diagnosis, not duplicate creation. No app code change in this checkpoint.

## Lead pass 4
Started at f464111460778783ef03b21c76cbb41d114b87ef; CI #148 success. New integration 04b83815ba4f8518cc95a0bb14dbd5d01c101909 adds MYO limits and persistent safe limit error, before ambiguous-publication checkpoint. New regression tests; CI #149 running and signed trial #10 failed at checkpoint. No merge/release or version/signing/dependency changes. Next verify CI; owner/admin restores four established signing secrets or use existing signed build for local test. Do not generate new key or uninstall existing app.

## Lead pass 3
Starting integration e4892142ab593f087ff863704657967d4d54d52d; CI #147 confirmed successful. New integration f464111460778783ef03b21c76cbb41d114b87ef changes acquisition contracts, engine, approved provider and direct-file network defaults, plus regression tests. No dependency, manifest, signing, version, navigation, prototype or main changes. CI #148 running; signed trial #9 failed. Continue with exact CI verification, signing recovery and device test.

## Lead pass 2 checkpoint
Started at 7d1615b80308a3cb65a4907b90b63ca17eae55e3; exact CI #146 success. Integration now e4892142ab593f087ff863704657967d4d54d52d. Modified PlaylistWorkflow.kt and PlaylistReviewSessionTest.kt for local-only ranked suggestions and explicit duplicate occurrences. CI #147 pending; signed trial #8 failed. No shared navigation, external provider, version or signing changes. Next: verify CI, test physical local publication, resolve original signing configuration, then review acquisition security. No merge or release.

## Lead takeover checkpoint
Verified all four named branch heads against GitHub before editing. Starting integration revision ca8eacaf9ab4f3d1709ebcdbb7ab534fdb663ee6; new integration revision 7d1615b80308a3cb65a4907b90b63ca17eae55e3. Eight files changed in one commit: safe persisted failure stage/status, transport/gateway status classification, job UI messages and tests. No dependencies, navigation, credentials, provider, signing or version changes. CI #146 pending, signed trial #7 failed. Next check exact CI and obtain local-audio device result; use original signing key only. Baselines below are historical.

Read PROJECT-STATUS.md, ROADMAP.md, KNOWN-ISSUES.md, DEVICE-TESTS.md and SECURITY.md in this directory first. This documentation branch is a snapshot based on ca8eacaf9ab4f3d1709ebcdbb7ab534fdb663ee6; do not merge it into main or mistake it for the latest application branch.

## Branches at snapshot
| Branch | Exact revision |
| --- | --- |
| consolidated-integration | ca8eacaf9ab4f3d1709ebcdbb7ab534fdb663ee6 |
| sealex-poc | 14c2a94d90674490c566f1258b9e6c3d18384481 |
| main | 3c69d0ddd2464d1551e01182a4f6f926e9e7be34 |
| nfc-management | 5653bfbb6c1ef47a0aae85fa91f7be18d1773d18 |
| playlist-integration | 64d980aee443f57a4511c98b2c180eb6b5ed232c |
| playlist-pipeline | 3f32da5da6adf4c7eec89ef3a2c2afcb3e233e11 |
| spotify-import | fef510f7fd1679af0324f6b7a81a9926dcc7c76e |
| audio-yoto | 66bbd1e702e93466c0a4b121a51cddd034c5527c |
| playlist-ui | 77399a3044ca66f11d07dde18a6e3079c42799df |
| card-studio | a34d08228d94be2f35e21f91d21ab77b5a2bcdc |

Previous integration handovers: docs/consolidated-integration.md, docs/spotify-import-integration.md, docs/audio-yoto-integration.md, docs/playlist-ui-integration.md, CANVA-INTEGRATION.md, canva-backend/README.md and UPDATES.md. Some historical docs are stale: inspect current source. In particular Yoto identity verification changed after the 0.1.4 handover. Do not reintroduce the old mandatory UserInfo dependency; owner confirmed newer authorization works. UPDATES.md includes generic first-key instructions which do NOT apply to this established app.

## Working rules
Report starting revision; inspect actual code and CI; keep scope and branches isolated; batch related commits; use [skip ci] only for intermediate work; validate final code changes; never claim device tests from compilation. Avoid unnecessary rebuilds/refactors and preserve Android 11+, package ID, signing identity, data, branding, themes and existing NFC safety. Protect credentials and private URLs. No main merge or stable release without explicit authorization. Do not spend Codex allowance on routine repository work if connector and Actions suffice.

Use this documentation branch as durable project memory. At each checkpoint update affected documents (new verified evidence, branch head, CI, defects, decision, next action). Reconcile docs with actual code rather than repeating old assumptions. Keep existing specialized handovers as historical references. Keep public documentation free of owner personal/account details.

Current next step: security assessment and local audio-to-Yoto device validation. Do not expand UI around unverified acquisition. If Codex necessary, supply a single self-contained scoped prompt with repo/revision, evidence, changes, verification and APK needs. Report completed work, commits, validation, blockers and next actions. End with Awaiting you / Awaiting Codex / Ready to continue.
