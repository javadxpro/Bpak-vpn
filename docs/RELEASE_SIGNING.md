# GitHub Actions release signing

Release APKs are signed by the `Release build` workflow using one persistent Android keystore. The workflow signs the universal APK and ABI-split APKs with the same Gradle signing configuration, verifies their signer-certificate SHA-256 fingerprints match, and publishes the fingerprint as `SIGNING_CERT_SHA256.txt`.

The v0.2.2 release is already published unsigned and is not changed by this workflow update. The v0.2.3 signed universal APK was verified in CI and attached to a draft release; the draft is not published. The original v0.2.3 Actions artifact remains unsigned. Later signed releases use the protected `release-signing` environment; PR/debug workflows do not receive its secrets, and debug APKs use the separate `.debug` application ID.

## 1. Choose the signing key

If an APK is already installed and must be updated in place, use the exact keystore and alias that signed that installed APK. A different certificate causes Android to reject the update. If you have no existing release key, create one once and use it for every future release:

```bash
keytool -genkeypair -v \
  -keystore bpak-release.jks \
  -alias bpak-release \
  -keyalg RSA -keysize 3072 -validity 10000
```

Keep the keystore in a secure backup outside the repository. Never commit it. Losing the key means future APKs cannot update installations signed with it.

## 2. Add protected GitHub Actions secrets

In the repository, open **Settings → Environments** and create an environment named `release-signing`. Add these environment secrets:

- `SIGNING_KEYSTORE_BASE64` — one-line Base64 encoding of the same `.jks` file (`base64 -w0 bpak-release.jks` on Linux; on macOS use `base64 bpak-release.jks | tr -d '\n'`).
- `SIGNING_STORE_PASSWORD` — keystore password.
- `SIGNING_KEY_ALIAS` — the alias used above.
- `SIGNING_KEY_PASSWORD` — password for that key entry.

Do not paste secret values or the keystore into chat, commit them, or put them in workflow logs. Configure environment deployment rules/reviewers so only trusted release tags can use the signing environment. The workflow decodes the keystore only into the runner's temporary directory and removes it at job end. The encoded keystore is protected as a GitHub Secret; Base64 itself is not encryption.

## 3. Publish and verify

Once the secrets are configured, push a new version tag to trigger the signed release workflow. The job fails closed if any secret is missing, if an APK is unsigned, or if any release APK has a different signing-certificate fingerprint. The universal output is `app-universal-release.apk`; its APK checksum remains in `SHA256SUMS.txt`, and its signer fingerprint is in `SIGNING_CERT_SHA256.txt`.

To independently inspect a downloaded APK with Android SDK Build Tools:

```bash
apksigner verify --verbose --print-certs app-universal-release.apk
```

Compare its `Signer #1 certificate SHA-256 digest` with `SIGNING_CERT_SHA256.txt` and with the digest from later releases. Do not re-sign an already signed release APK; signing it again changes its signer and can prevent in-place updates.
