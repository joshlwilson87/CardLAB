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
