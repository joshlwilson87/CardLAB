# Open issues and release blockers — 2026-12-07

## Device evidence — 2026-12-07
New device evidence: successful MYO publication incorrectly reported as failure by CardLAB. Investigate verification response normalization, receipt persistence and cleanup; exact cause not established. Do not blindly create again. User's installed revision not established; newer diagnostics not confirmed installed.

## Physical test failure
Installed build reported "Could not finish" after 1/1 tracks processed. Investigate publication, verification or cleanup, not assume audio acquisition failed. Need installed version and original job's safe failure stage/status; newer diagnostic implementation passed CI but signed upgrade remains blocked.

## Lead pass 4
CI #148 passed. MYO limit changes at 04b83815 pending build #149. Rejected limit jobs retain fixed safe diagnostics and require a revised submission; no automatic splitting. This does not establish actual Yoto acceptance or playback. Signed trial #10 failed; original signing material/configuration is required. No new SealEx clearance.

## Lead pass 3
CI #147 passed. New security changes at f464111 are pending Android CI #148. Account changes may still require user retry or selection after cancellation; runtime race behavior is not physically verified. Network filtering is defense-in-depth, not an exhaustive security audit. Signed trial #9 failed. No end-to-end Yoto publication evidence yet.

## Lead pass 2
Diagnostics CI #146 passed. Local matching and duplicate-track UI implemented at e4892142; build #147 pending. Local matches use existing metadata heuristics, so missing tags or mismatched titles still require manual replacement. No claim of automatic acquisition or verified playback. Signed trial #8 failed; signing remains a blocker.

## Lead checkpoint
Integration commit 7d1615b implements persistent stage/status diagnostics for failed audio jobs, including ordinary legacy-job compatibility. CI #146 pending at checkpoint. Signed trial #7 failed; original signing configuration still requires owner/admin attention. Diagnostics do not include raw network response text or source references. Reconciliation lookup failures still primarily use the existing generic guidance; no change to publication retry policy.

| Issue | Evidence | Next step |
| --- | --- | --- |
| Signing automation blocked | 47592010680 fails Check signing configuration | Configure original four secrets securely per UPDATES.md; verify against existing signer. Never generate replacement key. |
| Stable updater stale | Latest published stable v0.1.3, two empty draft releases | Obtain verified signed APK for authorized version; avoid empty draft publication; confirm updater on phone. |
| External acquisition security | Source audit found unauthenticated IPC, broad storage, public keystore file; APK provenance unverified | Keep external service disabled outside isolated tests; review security before using companion in production. |
| Batch acquisition unverified | Latest probe 14c2a94, Android CI passed | Security gate first; test approved sources only, then report individual outcomes. |
| Discovery coverage | Phone imported 17 contemporary tracks, 0 matched; open catalogues insufficient for that case | Do not infer all providers failed; separate search failures from no matches. Assess lawful useful discovery and user-selected files. |
| Yoto publication/playback | No end-to-end successful upload documented in this handover | Test local audio to MYO then actual player playback independently. |
| Connected Canva | Backend/Android implementation exists, live configuration not verified | Verify registered integration, HTTPS callback, persistent private storage and entitlements; manual fallback. |
| Physical print geometry | PDF opened, actual printed measurement not supplied | Print 100% and measure calibration. |
| NFC maintenance completeness | Separate branch exists; later integration changes reported | Inspect ancestry and actual code; do not blindly merge or assert all maintenance is complete. |

Historical issues: Yoto authorization failures across v0.1.5/0.1.6 resolved on owner phone after v0.1.7; Spotify redirect mismatch resolved after exact callback registration; playlist review clipping fixed and track cards subsequently visible. Reopen only if reproduced.
