# CardLab v0.1 — finish existing starter
Read HANDOVER.md. This is an uncompiled starter, not a finished app. Preserve package ID and public OAuth client. Do not implement Spotify/audio or rewrite working code. Use Gradle 8.9/JDK17/SDK35 if available. Generate wrapper. Build early and fix actual errors. Validate AppAuth callback, PKCE, refresh persistence and lifecycle (including concurrent 401 and activity recreation); verify scope registration and API response schema. Current parser deliberately leaves artwork/duration unset; complete from documented fields. Implement cache and dark theme. Replace development-only dialog with real NFC flow. Extract pinned upstream Java NFC engine and tests per HANDOVER, retain license; protect sources, validate configuration, bind write authorization to UID/payload, preserve Samsung reader lifecycle fix. Direct mode explicitly experimental; never claim playback verified. Add independent donor copy action. Add focused tests. CI debug artifacts are not stable-signed releases; establish persistent signing before publishing stable APK; never commit secrets. Implement signature-checked release update mechanism if practical, otherwise document manual update. Commit and push to target repo, report tests and exact remaining hardware checks. Do not spend time on unrelated architecture or repeated research. No placeholder controls in release.

## Integrated revision
CardEngine.java and MainActivity NFC flow now exist; do not reimplement blindly. Review and compile them first. Conservative blank-only writes are intentional until UID-bound retry/overwrite is fully implemented; interrupted nonblank cards may require a controlled recovery workflow. Verify MF0UL11 configuration read against datasheet and physical tags. Audit foreground cancellation, repeated scans, and Compose state updates. Add upstream license and memory tests if reusing upstream code. Direct candidate remains experimental. Complete remaining items only after early build.

Read REVIEW.md for the latest code audit and API correction; it supersedes conflicting earlier assumptions.

## Approved visual integration
Read DESIGN.md, INTEGRATION.md and DESIGN-MERGE.md. The approved assets and UI are already merged; preserve them. Do not re-design. Compile and fix actual errors, then complete outstanding functional acceptance tests.

## Required updater (supersedes optional updater wording above)
Read UPDATES.md. Updates.kt and VersionOrder.java are integrated; compile and audit rather than rewrite. Stable in-app updates are mandatory for v0.1.
