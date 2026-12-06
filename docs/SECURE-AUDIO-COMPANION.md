# Secure audio companion — design checkpoint

Base CardLAB: 04b83815ba4f8518cc95a0bb14dbd5d01c101909.
Reviewed upstream: San-Shiro/SealEx at 107ce08df7f9033eb5aa92e615bec066812ed24a.
No upstream fork has been created: connected GitHub actions expose no fork operation.

## Trust boundary

Separate package com.cardlab.audioengine, no launcher or share-target entry in the intended companion. Visible in Android settings; no stealth behavior. Only user-approved imports of authorized audio. No general-purpose remote command/configuration interface. Keep legacy exported AIDL service disabled, including in test builds intended for distribution. No arbitrary downloader arguments, cookies, credentials, broad storage access, or self-updates.

Require signature-level permission and per-call Binder caller verification. CardLAB verifies exact pinned current signer set and matching application signature before any connection. Empty pin configuration fails closed. Do not reuse upstream committed keystore. Existing CardLAB signing identity must be preserved; never commit private keys. The verifier in this branch is not wired to a service yet. Package visibility declaration and explicit component verification must be added when the actual companion exists.

Use user-selected content URI or approved direct audio source; private working directory; scoped read grants for results; no raw filesystem paths across IPC. Isolate callbacks and jobs by caller; cancel/revoke grants and clean files. Keep network URL validation and limits in both processes. No Yoto or Spotify credentials in companion.

## Source review findings

Upstream manifest declares broad storage, install-package, battery exemption permissions, exported launcher/share activities, backup and legacy storage. ExternalDownloadService exposes arbitrary configuration and logs URLs; callback registry shared. Do not enable this service as-is. Removal of permissions alone may break inherited initialization and storage; audit actual runtime before enabling any replacement. GPL source and notices must accompany any distributed derivative as required.

## Installation

User-visible guided installation of two independently signed APKs, normal Android confirmation, same trusted signing identity. Verify both APKs before initiating install. No silent installation. Preserve existing CardLAB data and version identity. No production packaging or release yet.

## Acceptance gates

Compile and lint both packages; test wrong signer, missing signer, wrong caller, unauthorized URI, oversized file, callback isolation, revoked grants, cancellation, restart, update compatibility. Physical authorized audio import to Yoto and NFC. No claim of security clearance until tested.
