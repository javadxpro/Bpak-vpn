# Phase 1 — Repository audit

Date: 2026-12-16. Branch: `arena/fda821a2-bpak-vpn` (branched from `0584fb4a0396dce5d622d43d2079d8ff88ce5dd2` on `main`).

## Existing state (before any changes)

| Item | Finding |
| --- | --- |
| Tracked files | 1 (`README.md`) |
| `README.md` content | `# Bpak-vpn` (11 bytes) |
| Git history | Single grafted "Initial commit" |
| Source code | None |
| Build system | None (no Gradle, Maven, Bazel, CMake, package.json) |
| Android project | None (no manifest, no `app/`, no resources) |
| Dependencies | None declared |
| Tests | None |
| CI/CD | No workflows |
| Native engines / binaries | None |
| Secrets / credentials | None committed |

`du -sh .` was 117 KB, essentially all `.git`. There was **no existing implementation to reuse** and no working feature that could be preserved. Every line of code in this project was therefore written from scratch; nothing was removed or rewritten.

## Local build environment at audit time

| Tool | Available? |
| --- | --- |
| JDK / `java` | No |
| Android SDK / `ANDROID_HOME` | No |
| Gradle | No |
| Kotlin compiler | No |
| Go / gomobile | No |
| `adb` / emulator / physical device | No |
| Node / Python | Yes |
| GitHub Actions on the branch | Yes (verified with a probe workflow) |
| Network | `github.com`, `api.github.com`, `codeload.github.com`, `registry.npmjs.org`, `pypi.org`, `files.pythonhosted.org` only |

### Consequence

A real APK could not be produced **inside this sandbox**. Two independent verification paths were therefore established:

1. **Local**: a pinned toolchain (`tools/bootstrap-tools.sh`) installs Temurin JDK 21 from a PyPI wheel, Kotlin compiler 2.1.21 and aapt2 from npm, and downloads `android-35/android.jar` from a Git blob whose SHA-1 is verified. `tools/verify.sh` compiles the pure-JVM core, runs the unit suite, and type-checks every Android Kotlin source against the real Android framework stubs.
2. **CI**: GitHub Actions builds the Gradle project with JDK 17 + Android SDK and uploads debug/release APKs. See `.github/workflows/`.

Neither path is claimed to be a substitute for physical-device testing.

## Architecture and dependency selection conclusions

- A **single `VpnService`** must own the TUN fd. Android permits one active VPN; independent per-engine services would evict each other.
- Engines are integrated through one `VpnEngine` interface; engine failures are isolated and reported to the service state machine.
- The app uses **no AndroidX, no Compose and no runtime network library**, so the whole application can be type-checked locally with only `android.jar`. This also removes a large unverifiable dependency surface. The only external runtime library is the pinned Apache-2.0 ZXing core for QR decoding.
- A dependency-free Kotlin engine is bundled so the app is genuinely usable without any native library.
- `libbox.aar` is **not** published on Maven Central and **not** committed: upstream SFA consumes a locally built AAR (`libs/libbox.aar`). The optional engine therefore binds the generated Java API reflectively and is only activated when a pinned, locally built AAR is placed in `app/libs/`.
- `com.wireguard.android:tunnel` (Apache-2.0) is available on Maven Central, and Android's `Ikev2VpnProfile`/`VpnManager` exists on API 30+, but both own/manage their own VPN interface. Integrating either would violate the single-service design; they are documented as future adapters rather than silently stubbed.

## Post-audit update (v0.1.1)

The conclusions above describe the state at the initial repository inspection.
Two of them were later revised after source-level inspection of the pinned
WireGuard AAR (`com.wireguard.android:tunnel:1.0.20250531`):

- The app now enables `android.useAndroidX=true` and links the Apache-2.0
  WireGuard tunnel AAR plus its AndroidX annotation/collection transitive
  dependencies and `desugar_jdk_libs:2.1.5`. The UI itself still uses framework
  `View`s; no Compose was added. The "no AndroidX / only ZXing runtime library"
  statement applies to the original v0.1.0 design, not to v0.1.1.
- The WireGuard AAR was integrated without a second service. Its public
  `GoBackend.VpnService` is subclassed by `UnifiedVpnService`, the AAR's own
  service is removed from the merged manifest, and the backend establishes the
  TUN through that same instance. See `RESEARCH.md` (follow-up section),
  `ARCHITECTURE.md` ADR-1 and `DEPENDENCIES.md`.

At the v0.1.1 stage, `libbox.aar` remained an optional, source-built artifact
and was not bundled. Later work on this branch configures CI and a local script
to build it from pinned source, but no successful AAR build or APK containing
libbox is verified. The v0.2.0 debug APK and v0.2.1 universal release APK were CI-built without libbox. Later, v0.2.2 was published unsigned; v0.2.3 has an unsigned Actions artifact and a signed universal APK attached to a draft release. Both omit libbox (see `TEST_RESULTS.md`). No physical-device or VPN-traffic verification has been completed.
