# CardLab v0.1 — finish existing starter
Read HANDOVER.md. This is an uncompiled starter, not a finished app. Preserve package ID and public OAuth client. Do not implement Spotify/audio or rewrite working code. Use Gradle 8.9/JDK17/SDK35 if available. Generate wrapper. Build early and fix actual errors. Validate AppAuth callback, PKCE, refresh persistence and lifecycle (including concurrent 401 and activity recreation); verify scope registration and API response schema. Current parser deliberately leaves artwork/duration unset; complete from documented fields. Implement cache and dark theme. Replace development-only dialog with real NFC flow. Extract pinned upstream Java NFC engine and tests per HANDOVER, retain license; protect sources, validate configuration, bind write authorization to UID/payload, preserve Samsung reader lifecycle fix. Direct mode explicitly experimental; never claim playback verified. Add independent donor copy action. Add focused tests. CI debug artifacts are not stable-signed releases; establish persistent signing before publishing stable APK; never commit secrets. Implement signature-checked release update mechanism if practical, otherwise document manual update. Commit and push to target repo, report tests and exact remaining hardware checks. Do not spend time on unrelated architecture or repeated research. No placeholder controls in release.

## Integrated revision
CardEngine.java and MainActivity NFC flow now exist; do not reimplement blindly. Review and compile them first. Conservative blank-only writes are intentional until UID-bound retry/overwrite is fully implemented; interrupted nonblank cards may require a controlled recovery workflow. Verify MF0UL11 configuration read against datasheet and physical tags. Audit foreground cancellation, repeated scans, and Compose state updates. Add upstream license and memory tests if reusing upstream code. Direct candidate remains experimental. Complete remaining items only after early build.

Read REVIEW.md for the latest code audit and API correction; it supersedes conflicting earlier assumptions.

## Approved visual integration
Read DESIGN.md, INTEGRATION.md and DESIGN-MERGE.md. The approved assets and UI are already merged; preserve them. Do not re-design. Compile and fix actual errors, then complete outstanding functional acceptance tests.

## Required updater (supersedes optional updater wording above)
Read UPDATES.md. Updates.kt and VersionOrder.java are integrated; compile and audit rather than rewrite. Stable in-app updates are mandatory for v0.1.

## Model-aware development and continuation

Optimise reliable, tested functionality per unit of Codex allowance, balancing speed, quality and reasoning cost. Prefer Luna for well-specified implementation, UI, repetitive coding, straightforward fixes, tests, documentation and packaging; Sol Light for targeted work needing stronger implementation; Sol Medium for substantial features, architecture, ambiguous tasks, debugging and integration; Sol High for difficult engineering, migrations and refactoring; Astra Medium/High for independent architecture/security/data-integrity audits and hard unresolved problems. Reserve Extra High for exceptional complexity or failed lower-effort attempts. Distinguish implementation volume from reasoning complexity. Adapt to actual available models and allowance; do not assume exact cost ratios.

Continue autonomously through implementation, tests, debugging and refinement. Do not stop prematurely merely to switch models. At a natural checkpoint where a different model or effort materially improves efficiency or quality, finish and commit a coherent unit, update persistent project documentation, and recommend the most economical capable model. Respect existing branch, push, review and release rules; do not override them.

Where further work is appropriate, conclude with:
- **Development status:** completed work and actual verification.
- **Recommended next model:** model and reasoning effort, with concise rationale. If the current model remains optimal, say so.
- **Continuation prompt:** complete copy-ready standalone prompt for the next pass, including repository, branch, latest relevant commit SHA, files/docs to inspect, current status, prioritised objectives, architectural constraints, known defects/blockers, tests and acceptance criteria, and instruction to implement and test autonomously rather than just plan. Maintain enough repository context that the next developer need not reconstruct chat history.

Do not manufacture extra work or model changes when genuinely complete. Minimise repeated context processing, unnecessary reasoning, manual intervention and avoidable rework.
