# Dependencies and license compliance

## Runtime dependencies

| Dependency | Version | Source | License | Purpose | Notes |
| --- | --- | --- | --- | --- | --- |
| Kotlin standard library | 2.1.21 | Kotlin compiler / Maven Central | Apache-2.0 | Language runtime | bundled by Gradle |
| ZXing `core` | 3.5.3 | Maven Central | Apache-2.0 | QR code decoding (camera frames and images) | only external runtime library |
| Android framework | compileSdk 35 | Android SDK | Android SDK license | VpnService, UI, Keystore | no AndroidX |
| sing-box / libbox | `v1.14.9` | `SagerNet/sing-box` built from source | GPL-3.0 | optional multi-protocol engine | **not bundled**; built by `tools/build-libbox.sh` from a pinned commit |

The `:core` module has **no dependencies at all** — its JSON, Base64, packet and DNS codecs are implemented in this repository.

## Build/test dependencies

| Dependency | Version | Source | License |
| --- | --- | --- | --- |
| Gradle | 8.13 | services.gradle.org (SHA-256 verified) | Apache-2.0 |
| Android Gradle Plugin | 8.7.3 | Google Maven | Apache-2.0 |
| Kotlin Gradle plugins | 2.1.21 | Maven Central | Apache-2.0 |
| JDK (CI) | Temurin 17 | actions/setup-java | GPL-2.0 with Classpath Exception |
| JDK (local verification) | Temurin 21.0.8.2 via PyPI `jdk4py` | PyPI | GPL-2.0 with Classpath Exception |
| Kotlin compiler (local verification) | npm `kotlin-compiler@2.1.21` | npm registry | Apache-2.0 |
| aapt2 (local manifest checks) | npm `aaptjs3@2.0.2` | npm registry | AOSP / Apache-2.0 |
| `android.jar` stubs | `Sable/android-platforms` android-35 | GitHub (Git blob SHA verified) | Android SDK license |
| Go toolchain (optional engine build) | 1.26.0 | go.dev | BSD-3-Clause |
| gomobile (optional engine build) | `github.com/sagernet/gomobile@v0.1.12` | Go modules | BSD-3-Clause |

## License compliance

- This project's own code is licensed **Apache-2.0** (`LICENSE`). `NOTICE` lists upstream attributions.
- GPL-3.0 (sing-box, LxBox, hiddify, ZedSecure is AGPL-3.0) and AGPL-3.0 (openvpn3, ZedSecure) code is **not copied** into this repository. Only build commands, API signatures and architectural ideas from those projects were studied; `docs/RESEARCH.md` records the sources.
- If you build and distribute an APK containing the optional `libbox.aar`, the GPL-3.0 obligations of sing-box apply to the combined work: you must offer the corresponding complete source (including the exact AAR build inputs) under GPL-compatible terms. Apache-2.0 code in this repository is compatible with GPL-3.0; the combined binary must be distributed under GPL-3.0.
- MPL-2.0 (Xray-core) and Apache-2.0 (WireGuard, amneziawg-android, ZXing) files are not vendored.
- The Android SDK platform stubs are used only for compilation/type-checking, never shipped.
- No credentials, private keys, personal VPN configurations or signing material are committed. Release signing material is supplied through GitHub Secrets only.

## Verification of sources

- Gradle wrapper distribution URL is pinned **and** verified by SHA-256.
- `tools/build-libbox.sh` verifies the checked-out upstream commit against the pinned SHA before running `gomobile bind`.
- `tools/bootstrap-tools.sh` verifies the downloaded `android.jar` against its Git blob SHA-1.
- `tools/validate.py` fails CI if dependency pins disappear, if a private key/token appears in the tree, or if a binary artifact is committed.
- `app/libs/` is ignored by git. CI's `build-libbox.yml` builds the AAR from upstream source and uploads it as an artifact; no third-party binary mirror is used.
