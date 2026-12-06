# Security handover — external acquisition

## Lead pass 4
Acquisition account isolation and public-network changes passed CI #148. MYO limits validate before publication to avoid unnecessary/uncertain cloud writes; diagnostic codes remain enumerated, no raw URLs or credentials. SealEx still unapproved. No new permissions or external code added. Android CI #149 pending, real device testing outstanding.

## Lead pass 3 security checkpoint
Identified account-scope weakness in prior ApprovedAudioAcquisition: it obtained the account from mutable active state rather than the job identity. At f464111 the engine supplies its saved account; approved provider requires that identity, checks it before/after resolution, during redirect approval and transfer, and rejects unscoped acquisition. DirectAudioAcquisition defaults to guarded public-network client and URL validation; non-public IP literals, trailing-dot local names and more IPv6 special-use ranges are rejected. Regression tests added; CI #148 pending, device behavior unverified. No SealEx production approval, no third-party binary validation, no broader network-security certification.

## Lead pass 2
Local-only matching uses existing user-selected content URIs and in-memory metadata without remote provider queries. It does not add IPC, permissions, external acquisition code or credentials. Existing durable grant and account-bound submission protections are retained. SealEx remains outside production integration; no new APK provenance or security clearance. Diagnostics CI #146 passed; local workflow CI #147 pending.

## Lead checkpoint
SealEx production gate remains closed; no changes to prototype or external provider. The integrated app now records only enumerated processing stage and numeric HTTP status for new generic job diagnostics, not raw exception text, request URLs, signed upload URLs, response bodies or token material. Existing job private storage retained. CI and physical verification of this change are outstanding at checkpoint.

## Audit scope
SealEx 2.0.0-alpha.5, San-Shiro/SealEx, source tag commit 107ce08df7f9033eb5aa92e615bec066812ed24a. Compared against upstream Seal ancestor a297a312589b75f67dc4ee4e3483d500c1d6c927. Six commits ahead; 146 changed paths largely package renaming; no changes to dependency version catalogue or CI workflows in comparison. Inspected manifest, AIDL service, manager, configuration, updater, and selected inherited credential/storage paths.

Sources:
- https://github.com/San-Shiro/SealEx/compare/a297a312589b75f67dc4ee4e3483d500c1d6c927...107ce08df7f9033eb5aa92e615bec066812ed24a
- https://github.com/San-Shiro/SealEx/releases/tag/2.0.0-alpha.5

## Findings
- No obvious deliberate malicious behavior identified in reviewed fork-specific source changes. This is NOT malware clearance.
- Exported external download service is disabled by default but has no caller authentication when enabled. Other apps may request/cancel external tasks and query config/presets.
- Callbacks broadcast to all registered clients, exposing metadata/path information across clients.
- Committed file seal-ex-release.keystore exists at release revision. Whether it contains the actual production signing key or is usable by others is unverified. Treat as a supply-chain concern, not proof of compromise.
- Broad All Files Access, unknown-app installation permission, WebView cookie handling, engine updates inherited from upstream. Application updater now points to fork. Avoid granting unnecessary permissions or using account cookies.
- APK binary/signing certificate, build reproducibility, malware scans, runtime network traffic and native dependencies not independently validated. GitHub reported no matching Actions runs at exact release head when checked; absence of CI provenance is not proof of malicious binary.

## Immediate measures
Disable third-party external service after testing, force stop, revoke unnecessary storage and unknown-app installation access, avoid sign-ins/cookies, scan with Play Protect; consider uninstalling the third-party APK until reviewed. No evidence of actual phone compromise established. Don't expose CardLAB/Yoto/Spotify tokens to external providers.

## Production gate
Do not treat single successful acquisition as security clearance. Prefer audited, independently built components and minimal permissions, scoped files, explicit grants, authenticated callers and per-client result isolation. Verify APK provenance/certificate and dependencies; pin versions and avoid untrusted self-updates. Maintain authorized acquisition and platform permissions. Never copy third-party signing material or secrets into CardLAB. Keep prototype separate from production. Security findings here are defensive; no exploitation testing authorized against third-party devices or services.
