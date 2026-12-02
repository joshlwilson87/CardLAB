# Audio-Yoto integration handover

Base: playlist-pipeline at 3f32da5da6adf4c7eec89ef3a2c2afcb3e233e11.
Implementation and regression tests through a0f48e8fc5f07e25c5a430c31c80de3ae733c3ab.
No shared navigation, manifest, dependencies or release changes.

## Wiring
- Convert approved PlaylistReview with AudioCollection.from(review, artwork).
- Own PrivateAudioJobStore, AudioProcessingEngine and AudioJobManager at application scope. Use an app-private working directory, not a user-selected directory.
- Inject LocalAudioAcquisition and explicitly authorised DirectAudioAcquisition providers. Retain document permissions.
- Inject AndroidAudioPreparation with a verified cloud compatibility policy and NativeAacConverter.
- Construct YotoAudioGateway with an account-bound token supplier, actual MIME detection and a cover resolver that stages permitted artwork and invokes YotoCoverUpload.
- Restore jobs, enqueue, start and cancel via AudioJobManager; observe snapshots. Only expose jobs for the current account.
- After COMPLETE use the verified playlist receipt to resolve the existing NFC/card studio handover; do not treat the card ID as a verified NFC URL.
- Use AudioPreview on main thread and close on disposal.

## Integration gates
- Coordinate user:content:manage permission, consent, stable account identity and token refresh checks with lead. Never log credentials or signed URLs.
- Foreground execution requires manifest/service coordination and Android lifecycle testing.
- Export must occur before cleanup; currently only standalone export exists.
- Ambiguous publication requires explicit reconciliation; never blindly retry creation.
- Private job JSON is not individually encrypted. Protect sensitive references before production.
- Confirm official API schemas, checksum encoding, upload MIME compatibility and response handling with live permitted fixtures. No live cloud test performed.
- Native conversion needs physical device tests for supported codecs, PCM layouts and cancellation.
- Existing playlist updates require concurrency and metadata preservation review.
- Add cancellation, transport mock and real audio fixture tests; inspect actual CI test tasks, not just workflow conclusion.

## Validation
Android workflow succeeded through cover upload (3434559; run 46994858166). Deduplication build 46995005506 was in progress at handover. Regression test commit a0f48e8 awaits validation. No claim of live or device testing.
