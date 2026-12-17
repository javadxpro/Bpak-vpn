# Dependency pins

Every build input is pinned. No dependency is downloaded from an unverified
binary host, and no native engine binary is committed to this repository.

| Component | Pin | Source | Verification |
| --- | --- | --- | --- |
| Gradle | 8.13 | `services.gradle.org` | `distributionSha256Sum=20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78` |
| Android Gradle Plugin | 8.7.3 | Google Maven | pinned in `build.gradle.kts` |
| Kotlin Gradle plugin / compiler | 2.1.21 | Maven Central | pinned in `build.gradle.kts`; npm `kotlin-compiler@2.1.21` for local checks |
| JDK (CI) | 17 (Temurin) | `actions/setup-java@v4` | fixed distribution and version |
| JDK (local verification) | 21.0.8.2 | PyPI `jdk4py` wheel | wheel fetched by exact version |
| compileSdk / targetSdk | 35 | Android SDK | fixed in `app/build.gradle.kts` |
| minSdk | 23 | Android 6.0 | fixed in `app/build.gradle.kts` |
| ZXing core | 3.5.3 | Maven Central | Apache-2.0; QR decoding only |
| WireGuard tunnel AAR | `com.wireguard.android:tunnel:1.0.20250531` | Maven Central | Apache-2.0; official `wireguard-go` userspace backend; pinned in `app/build.gradle.kts` |
| AndroidX annotation (transitive) | 1.9.1 | Maven Central | Apache-2.0; runtime dependency of the WireGuard AAR |
| AndroidX collection (transitive) | 1.5.0 | Maven Central | Apache-2.0; runtime dependency of the WireGuard AAR |
| Core library desugaring | `com.android.tools:desugar_jdk_libs:2.1.5` | Google Maven | Apache-2.0; required by the AAR's Java 17 library calls on API 23+ |
| `android.useAndroidX` | `true` | `gradle.properties` | required by the AAR's AndroidX runtime dependencies |
| Android platform stubs (local type-check) | `Sable/android-platforms` `android-35/android.jar` blob `2d6652edf0fb6046a23638f3a2f2c6246c745b08` | GitHub API | Git blob SHA-1 verified in `tools/bootstrap-tools.sh` |
| aapt2 (local manifest/resource check) | npm `aaptjs3@2.0.2` | npm registry | pinned |
| sing-box / libbox (optional engine) | tag `v1.14.9`, commit `45705f2fd5aaece9b64ee55802b5ec04e658c6a0` | `SagerNet/sing-box` | built from source with `tools/build-libbox.sh`; commit verified; not bundled |
| Go toolchain (optional engine) | `1.26.0` | `actions/setup-go@v5` | version from upstream `go.mod` |
| gomobile (optional engine) | `v0.1.12` | `github.com/sagernet/gomobile` | version from upstream `go.mod` |
| libbox build tags | exact `sharedTags` from `cmd/internal/build_libbox/main.go` at `v1.14.9` | upstream source | pinned in build script/workflow |
| Android NDK (optional engine) | 28.0.13004108 | Android SDK | pinned in workflow |
| Android platform / build-tools (CI) | `platforms;android-35`, `build-tools;35.0.0` | Android SDK | pinned in `.github/actions/setup-android/action.yml` |

Gradle wrapper checksum verification is enabled. `tools/validate.py` fails the
build if any pin listed here disappears from the build scripts.

## Bundled and optional engines

`app/libs/` is empty in git. The bundled Kotlin proxy engine is self-contained.
The official WireGuard tunnel AAR is now a pinned Maven Central dependency
(`1.0.20250531`) and is bundled into every APK; its own `VpnService` is removed
from the merged manifest, and `UnifiedVpnService` extends its public service
class so the app still has exactly one `VpnService`. Its native `libwg-go.so`
is supplied by that AAR for all four split ABIs; no third-party binary mirror
is used.

The optional libbox AAR must be built from the pinned upstream commit; CI
workflow `.github/workflows/build-libbox.yml` performs that build and uploads
the AAR as an artifact. It is never downloaded from a third-party binary
mirror and is not bundled in the default build.
