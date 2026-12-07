# Secure companion device pilot — acceptance checklist

## Preconditions
- Record exact repository commits and successful CI run IDs for both artifacts.
- Download CardLAB-unsigned-companion-pilot and AudioEngine-unsigned-device-pilot; check SHA256SUMS.txt against the extracted APKs. Keep the tested source revisions available and preserve GPL attribution.
- On a trusted machine, verify the existing installed CardLAB APK package, versionCode and signer with apksigner/aapt. Expected signer from the existing signed-trial workflow: 34928fd0f0d241d9502fbc4360e79b195bbd5a5de8367889c7e5aa0fe27df24f.
- If the installed versionCode exceeds the unsigned CardLAB build, bump versionCode on this branch and rebuild; do not uninstall the existing app or bypass downgrade protection. Preserve existing app data and account credentials.
- Use the established CardLAB key only, never the inherited SealEx key or a replacement. Align and sign both APKs using Android build-tools 35.0.0 in a trusted environment; never expose secrets in logs or source. Verify each final APK with apksigner verify --min-sdk-version 30 --print-certs and ensure exact expected current signer set.
- Verify production identities com.cardlab.android and com.cardlab.audioengine, no debuggable flag, no Audio Engine launcher, and no legacy enabled exported services. Record SHA256 checksums of signed APKs. Do not publish releases.

## User trial
1. Install/update CardLAB normally, preserving existing data. Install Audio Engine through normal Android approval.
2. Confirm the Audio Engine appears in Android Settings > Apps but not the launcher. Confirm CardLAB library and existing NFC functionality still work.
3. In CardLAB Settings, Check Audio Engine should report authenticated trial acquisition available.
4. Choose Create > Audio & artwork > Add a permitted audio link. Enter an independently authorised direct audio file on Wikimedia Commons or Internet Archive, with no query tokens. Select Use CardLAB Audio Engine (trial) and approve the link.
5. Approve the recording in the playlist review, queue the job and explicitly start processing. Confirm progress, successful audio inspection, upload, Yoto personal playlist verification, library refresh and write to a blank NFC card.
6. Repeat with the trial checkbox off and with a local file, verifying both original routes remain operational.

## Negative and lifecycle tests
- Missing companion, wrong signer, wrong package, wrong permission ownership, incompatible protocol and unconfigured pin: no trusted connection.
- Independently signed application cannot bind. Same-signer application with a different package cannot invoke the status or acquisition methods. A passed Binder handle from an unauthorised caller must fail every transaction.
- Invalid URL/source, credentials, query tokens, disallowed redirects, private DNS addresses, oversized/empty/truncated downloads fail without handing over a valid result.
- Start a second concurrent job, use wrong job ID, take before ready, take twice, cancel wrong ID: no cross-job leakage.
- Cancel a running job, force-stop CardLAB, kill companion process, disconnect account, interrupt network, retry, leave a completed job unclaimed: no partial upload, no stale file acceptance, cleanup/expiry and rebind work. Explicitly test blocked Binder calls and client worker recovery; do not claim timeouts forcibly interrupt synchronous Binder calls.
- Review merged manifests and device logs for legacy startup, leaked sensitive data, unexpected permissions or network destinations. Verify that only the private temporary directory is used and that file descriptors are read-only.
- Validate upgrade of both apps with original signer, preserving CardLAB data; reject wrong-signed or lower-version APKs.
- Record OS version, device model, commit hashes, logs with sensitive values removed, pass/fail for each case. A successful happy-path test alone is not production security approval.

## Scope
This is a pilot of direct authorised audio only, not generic platform extraction. Guided installation, coordinated updates, wider approved discovery routing, dependency audit and further runtime hardening remain outstanding.
