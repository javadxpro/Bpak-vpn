# Dependencies and license compliance

## Runtime dependencies

| Dependency | Version | Source | License | Purpose | Notes |
| --- | --- | --- | --- | --- | --- |
| Kotlin standard library | 2.1.21 | Kotlin compiler / Maven Central | Apache-2.0 | Language runtime | bundled by Gradle |
| ZXing `core` | 3.5.3 | Maven Central | Apache-2.0 | QR code decoding (camera frames and images) | pinned |
| WireGuard `tunnel` AAR | `com.wireguard.android:tunnel:1.0.20250531` | Maven Central | Apache-2.0 | WireGuard userspace engine (`wireguard-go`, `GoBackend`) | Gradle-pinned; bundled in verified v0.1.4 APKs and the current v0.2.0 debug APKs, and supplies `libwg-go.so` for arm64-v8a, armeabi-v7a, x86, x86_64. Debug APK assembly is CI-verified; device operation is not. |
| AndroidX `annotation` (transitive) | 1.9.1 | Maven Central | Apache-2.0 | annotations used by the AAR | runtime only, resolved from AAR metadata |
| AndroidX `collection` (transitive) | 1.5.0 | Maven Central | Apache-2.0 | `ArraySet` used by `GoBackend` | runtime only, resolved from AAR metadata |
| `desugar_jdk_libs` | 2.1.5 | Google Maven | Apache-2.0 | Java 17 library APIs on API 23+ | `coreLibraryDesugaring`; required by the AAR |
| Android framework | compileSdk 35 | Android SDK | Android SDK license | VpnService, UI, Keystore | UI still uses framework `View`s; AndroidX is enabled only for the AAR's transitive runtime deps |
| sing-box / libbox AAR | `v1.14.9` (`45705f2fd5aaece9b64ee55802b5ec04e658c6a0`) | `SagerNet/sing-box` source build; upstream Android tags plus project `with_grpc` tag | GPL-3.0 | multi-protocol engine | **Configured but not verified**: release and dedicated AAR workflows invoke `.github/actions/build-libbox`; PR/debug workflows compile the app without this optional AAR. No successful AAR build is recorded for this branch. Local source builds use `tools/build-libbox.sh`. |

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
| Go toolchain (libbox AAR build) | 1.26.0 | go.dev / `actions/setup-go` | BSD-3-Clause |
| gomobile (libbox AAR build) | `github.com/sagernet/gomobile@v0.1.12` | Go modules | BSD-3-Clause |
| Android NDK (libbox AAR build) | `28.0.13004108` | Android SDK Manager | Android SDK license |

## License compliance

- This project's own code is licensed **Apache-2.0** (`LICENSE`). `NOTICE` lists upstream attributions.
- This branch configures a source build of sing-box `v1.14.9` libbox, but no current-branch AAR or APK containing it has been verified or published. The latest verified public release is v0.1.4 and does not include libbox. Its GPL-3.0 license text is included at `licenses/GPL-3.0.txt`, and its original notice is `licenses/SAGER.NET-SING-BOX-GPL-3.0.txt`.
- The app's original source remains Apache-2.0. Any APK that links GPL-3.0 code must be distributed in compliance with the applicable GPL-3.0 terms. This branch includes a pinned source-build script, toolchain pins, license text, and intended source-build instructions; no libbox-containing APK has been verified or published from this branch. Review the materials before redistributing; this is not legal advice.
- OpenVPN 3 (AGPL-3.0), Xray-core (MPL-2.0), AmneziaWG, Psiphon and other research entries are not copied or bundled by this branch. Some protocol implementations exist in the pinned sing-box source-build configuration; see `docs/PROTOCOL_MATRIX.md` for the unverified engine status and config-format restrictions.
- MPL-2.0 (Xray-core) and Apache-2.0 (amneziawg-android, ZXing) files are not vendored.
- The Apache-2.0 WireGuard tunnel AAR is **linked as a binary dependency** from Maven Central; its source is not copied into this repository. `NOTICE` attributes it, and `app/proguard-rules.pro` keeps its JNI/reflection entry points intact if minification is ever enabled. Its AndroidX transitive dependencies are Apache-2.0.
- The Android SDK platform stubs are used only for compilation/type-checking, never shipped.
- No credentials, private keys, personal VPN configurations or signing material are committed. Release signing material is supplied through GitHub Secrets only.

## Verification of sources

- Gradle wrapper distribution URL is pinned **and** verified by SHA-256.
- `tools/build-libbox.sh` verifies the checked-out upstream commit against the pinned SHA before running `gomobile bind`.
- `tools/bootstrap-tools.sh` verifies the downloaded `android.jar` against its Git blob SHA-1.
- `tools/validate.py` fails CI if dependency pins disappear (including the WireGuard AAR and desugaring pins), if the manifest does not remove the AAR's own `VpnService`, if a private key/token appears in the tree, or if a binary artifact is committed.
- `app/libs/` is ignored by git. The release workflow invokes `.github/actions/build-libbox` before Gradle; PR/debug workflows compile the app without the optional AAR. The manual `build-libbox.yml` workflow uploads the source-built AAR and checksum. No third-party binary mirror is used.
