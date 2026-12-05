# CardLAB updates and stable releases

CardLAB checks the latest stable GitHub Release for `joshlwilson87/CardLAB` on launch, with a six-hour throttle per installed version code. Settings also offers a manual check, the installed version, the current status, and the last successful verification time. An update offer includes release notes. CardLAB downloads the APK privately, verifies its package, version and signing certificates against the installation, and hands it to Android's installer on request. An interrupted download can be restarted. Temporary files are removed after cancellation, installation, discard, or the next process launch.

## Signing and publishing

Keep one persistent signing key under repository-owner custody, with a secure backup. Configure these GitHub Actions repository secrets at **Settings → Secrets and variables → Actions**.

| Secret | Value |
| --- | --- |
| `CARDLAB_KEYSTORE_BASE64` | Base64 of the persistent PKCS#12 or JKS keystore |
| `CARDLAB_STORE_PASSWORD` | Keystore password |
| `CARDLAB_KEY_ALIAS` | Alias of the release key |
| `CARDLAB_KEY_PASSWORD` | Release key password |

If creating a new key, run `keytool -genkeypair -keystore cardlab-release.p12 -storetype PKCS12 -alias cardlab -keyalg RSA -keysize 3072 -validity 10000` in a private directory outside the checkout. Enter the password at the prompt. PKCS#12 uses the same password for the key and keystore. Pipe the encoded keystore directly to `gh secret set CARDLAB_KEYSTORE_BASE64 --repo joshlwilson87/CardLAB` with a GitHub identity authorized to manage Actions secrets. Never commit or paste the keystore or passwords into comments or chat.

Set the app's `versionName` to the new version and increment `versionCode`. Update `RELEASE-NOTES.md`, then tag the tested commit `vX.Y.Z` and push the tag. The stable workflow validates the version and builds, lints, signs and verifies the APK. After the first release, it compares the signer and version code with the previous stable APK. The workflow publishes exactly one stable asset named `CardLAB-X.Y.Z.apk`. Debug builds and prereleases are separate from this workflow.

After a successful first publish, the download URL will be [CardLAB-0.1.0.apk](https://github.com/joshlwilson87/CardLAB/releases/download/v0.1.0/CardLAB-0.1.0.apk).

## Signed trial builds

Push a trial-vX.Y.Z tag at a reviewed commit when an Actions-built trial is needed. An optional -rN suffix identifies a replacement candidate before any APK for that version has been distributed. The signed trial workflow uses the same signing secrets, checks the established certificate, and returns the APK and SHA-256 in a GitHub Actions artifact. The trial tag does not enter the stable release workflow or the in-app updater. Test the signed APK over the previous build before creating a stable version tag. A draft should have its matching APK attached and verified before publication.

### Repeated signed trial ZIPs

The Signed trial ZIP workflow runs when consolidated-integration is pushed. To rebuild the current revision without changing the development branch, create a new branch named trial-zip/REQUEST from the exact current consolidated-integration commit. Use a new request name each time. The Actions run verifies the revision, package, version and certificate, then uploads a ZIP artifact named CardLAB-X.Y.Z containing the APK and checksum. Sign in to GitHub to download the artifact. Manual workflow dispatch depends on the workflow being present on the default branch.

Use the existing signing key and configure the four repository secrets above once using a repository administrator's GitHub session. Enter the values through GitHub Actions secret settings or the authenticated gh secret set command. Rerun the signing job after configuration.
