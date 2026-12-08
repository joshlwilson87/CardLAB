# Secure audio companion — design checkpoint

Base CardLAB: 04b83815ba4f8518cc95a0bb14dbd5d01c101909.
Reviewed upstream: San-Shiro/SealEx at 107ce08df7f9033eb5aa92e615bec066812ed24a.
Companion repository: joshlwilson87/CardLAB-AudioEngine. (including trailing full stop), branch companion-hardening.

## Trust boundary

Separate package com.cardlab.audioengine, no launcher or share-target entry in the intended companion. Visible in Android settings; no stealth behavior. Only user-approved imports of authorized audio. No general-purpose remote command/configuration interface. Keep legacy exported AIDL service disabled, including in test builds intended for distribution. No arbitrary downloader arguments, cookies, credentials, broad storage access, or self-updates.

Require signature-level permission and per-call Binder caller verification. CardLAB verifies exact pinned current signer set and matching application signature before any connection. Empty pin configuration fails closed. Do not reuse upstream committed keystore. Existing CardLAB signing identity must be preserved; never commit private keys. The status client verifies package visibility, explicit component, signature permission ownership/protection and exact pins before binding; the probe unbinds and limits concurrent Binder reads. No acquisition or file grants are exposed.

Use user-selected content URI or approved direct audio source; private working directory; scoped read grants for results; no raw filesystem paths across IPC. Isolate callbacks and jobs by caller; cancel/revoke grants and clean files. Keep network URL validation and limits in both processes. No Yoto or Spotify credentials in companion.

## Source review findings

Upstream manifest declares broad storage, install-package, battery exemption permissions, exported launcher/share activities, backup and legacy storage. ExternalDownloadService exposes arbitrary configuration and logs URLs; callback registry shared. Do not enable this service as-is. Removal of permissions alone may break inherited initialization and storage; audit actual runtime before enabling any replacement. GPL source and notices must accompany any distributed derivative as required.

## Installation

User-visible guided installation of two independently signed APKs, normal Android confirmation, same trusted signing identity. Verify both APKs before initiating install. No silent installation. Preserve existing CardLAB data and version identity. No production packaging or release yet.

## Acceptance gates

Compile and lint both packages; test wrong signer, missing signer, wrong caller, unauthorized URI, oversized file, callback isolation, revoked grants, cancellation, restart, update compatibility. Physical authorized audio import to Yoto and NFC. No claim of security clearance until tested.

## Status-only device checkpoint
Settings includes an explicit authenticated status check. Build with `-PcardlabCompanionSignerSha256=<lowercase SHA-256 certificate fingerprint>` (comma-separated for an exact multi-signer set). The value is a public certificate fingerprint, not a private key. Default builds have no pins and cannot connect. Do not configure an upstream or random debug certificate for a production build. The Audio Engine debug package has a distinct identity and intentionally cannot satisfy this production package/permission check. A physical integration trial therefore needs both packages signed with the existing CardLAB identity, using the production companion package, without publishing a release. Existing Yoto, NFC, and local audio flows remain unchanged. Status results do not enable acquisition.

## Protocol 2 contract
Audio Engine has appended authenticated start/status/take/cancel methods to the original AIDL interface. Status probes accept versions 1 and 2; version 1 is status-only. Acquisition clients must explicitly require version 2 and supportsAudioImport before invoking any new method. State tuple: [state, bytes, total or -1], with 0 missing, 1 running, 2 ready, 3 failed, 4 cancelling. The companion returns a single read-only descriptor for a completed job and unlinks its private file. CardLAB must close the descriptor, bound the copied size, discard incomplete copies and validate audio using existing preparation. The caller holds the authenticated binding through job completion and transfer and cancels on all unsuccessful paths. Do not silently route existing providers through the companion. No acquisition call is wired in CardLAB yet.

Client transfer primitive now implemented. Explicit verified bind, protocol 2/capability check, one dedicated worker and no queued jobs, bounded polling, revalidation before taking the descriptor, exact size and byte-count checks, partial destination cleanup, cancellation and unbind. The caller supplies a fresh private engine-owned destination. Synchronous Binder transactions cannot be forcibly interrupted by coroutine timeouts; this requires negative device testing. The client is not yet selected by the production playlist pipeline. Next: explicit opt-in source route and account-bound cancellation, retain original local/direct acquisition paths.

## Explicit playlist pilot route
The Add permitted audio dialog offers an unchecked Audio Engine trial option only when signer pins are configured. Approval uses a distinct encrypted account registry namespace; persisted drafts and jobs contain opaque references. Existing local/direct providers remain unchanged. The companion provider checks account ownership throughout polling and copy, passes only source type and public URL and feeds existing audio preparation/upload. No automatic fallback. Existing discovered recordings and podcasts retain their prior route. Initial device pilot requires a manually approved direct Wikimedia Commons or Internet Archive link. Physical signed testing remains required.

## Production-identity unsigned artifacts
Branch CI now additionally builds unsigned CardLAB with the existing public certificate pin from signed-trial.yml (34928fd0f0d241d9502fbc4360e79b195bbd5a5de8367889c7e5aa0fe27df24f). The existing debug build stays fail-closed with no pins. No signing secret is accessed, no tag or release is created. Audio Engine branch also builds an unsigned ARM64 production-identity artifact with its release manifest gate. Sign both only with the established CardLAB key in a trusted environment, after validating provenance and checksums. See COMPANION-DEVICE-ACCEPTANCE.md. This does not alter the existing signed trial/release workflows.

## Physical pilot follow-up
User screenshots confirm production installation, positive authenticated status, retained Yoto connection/library and Spotify metadata import of 17 tracks. First FurElise.ogg companion acquisition failed, 0/1 tracks. Companion now sends a descriptive User-Agent and appends an optional owner-scoped numeric diagnostic transaction to protocol 2. Old clients remain compatible; new clients fall back to a generic code for old companions. The current job UI reports only safe fixed text and numeric HTTP status, not URLs or response contents. Separate earlier job reported HTTP 403 during Yoto saved-playlist verification, after 1/1 tracks. Neither failure is resolved by build success alone. Retest with signed updated builds.

## Wider direct-file route
The explicit per-recording companion option now accepts authorised direct audio files from other public HTTPS domains with supported audio extensions, no tokens/credentials, and the companion's same-host redirect and public DNS restrictions. Commons and Archive rules remain distinct. A new optional protocol 2 capability query prevents submitting the new route to an old companion. No original SealEx arbitrary config/command API or webpage extraction is restored. This does not make a Spotify or YouTube track downloadable; the user needs an authorised file or source. Existing local import remains available. No changes to Yoto publication verification.
