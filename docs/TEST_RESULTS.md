# Test results and verification status

Last updated: 2026-12-16. All results below are **actual** results produced in
this workspace; nothing is extrapolated from a successful compilation.

## Status vocabulary

| Status | Meaning |
| --- | --- |
| Implemented | Source code exists and implements the behaviour |
| Compiled | Kotlin/Gradle compilation succeeded |
| Unit-tested | Behaviour asserted by an automated test on a JVM |
| Integration-tested | Exercised against a real peer/server (proxy, DNS, VPN server) |
| Verified on physical hardware | Installed and used on a real Android device |

## What actually ran

### Local verification (current workspace)

Command: `tools/verify.sh` (JDK 21.0.8.2, Kotlin 2.1.21, android.jar API 35).

| Check | Result |
| --- | --- |
| `:core` Kotlin compilation | PASS — 0 errors |
| `:core` unit suite | **PASS — 64 / 64** |
| Android app type-check against Android 35 stubs | PASS — 0 errors; deprecation warnings for `android.hardware.Camera` only. WireGuard classes are represented by local type-check stubs in `tools/stubs/`; this does not exercise the real AAR. |
| Real WireGuard AAR compilation locally | NOT RUN — the sandbox verification uses local stubs; CI release builds resolve the pinned AAR |
| libbox AAR build / generated API validation | NOT VERIFIED — the v0.2.2 release and v0.2.3 branch build intentionally omit the optional AAR |
| `tools/validate.py` source/security checks | PASS — 0 errors and 0 warnings |
| Android resource/manifest validity with aapt2 | PASS — manual AAPT2 compile/link of app resources and manifest |
| Gradle `assembleDebug` / `assembleRelease` on this branch | PASS in CI for commit `14549295651f49d71c604af91da3b7fdd84d41ab` |
| APK produced locally | NO — local Gradle distribution/Android SDK are not installed in this sandbox |
| APK produced in CI | v0.2.2 universal unsigned APK was published; v0.2.3 universal APK was signed and verified, then attached to a draft release. The separate unsigned v0.2.3 artifact also passed its unsigned check; both v0.2.3 builds omit libbox |

Unit test coverage (64 tests): JSON/Base64 codecs; protocol detection and
parsing for targeted URI/document formats; Hiddify install-link recognition as
a manual subscription, Clash/Mihomo/Stash-compatible YAML block/inline proxy
imports, Shadowrocket/Surge/Loon and Quantumult X local INI entry conversion,
ShadowsocksR config-only import and refusal, WireGuard `.conf` and share-URI
conversion (including incomplete/unknown-option refusal), unsupported-type handling and routing-loss warnings;
OpenVPN multiple remotes, inline TLS materials and external-file rejection;
Hysteria/Naive/SOCKS conversion;
limited V2Ray single-outbound conversion and rejection of routing/mKCP cases;
unknown-field preservation; validation; subscriptions; engine selection and
explicit pins; split-tunnel route planning; connection lifecycle/retry; packet
checksums and DNS responses; redaction/fingerprints; sing-box config
build/merge; serialization; REALITY/XTLS gating; raw-document-only endpoint
selection; MASQUE rejection; and WireGuard engine selection. Tests do not
exercise generated libbox configuration against a real AAR or connect to a
server.

### v0.2.2 CI verification (observed)

The release commit `0f3a44fd4a51841a8a6c3377ce341f262b6142ee` passed PR
validation, debug packaging, and the unsigned release workflow. The published
v0.2.2 artifact contains the four configured ABIs and omits libbox. It was not
installed or tested on physical hardware.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `52518919601` | **PASS** | source validation, dependency resolution, core tests, Android lint/compiler and security checks |
| Debug build | `52518908936` | **PASS** | source validation, core tests, `:app:assembleDebug` and checksums |
| Universal unsigned release build | `52518919623` | **PASS** | source validation, unit tests, `:app:assembleRelease`, unsigned verification, universal APK and SHA-256 publication |

The universal release is at
<https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.2>. It is intentionally
unsigned for maintainer signing; no VPN traffic or real-peer behavior has been
validated on a physical device. The v0.2.0 debug prerelease remains at
<https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.0>.

### v0.2.3 builds (observed)

Commit `14549295651f49d71c604af91da3b7fdd84d41ab` passed PR validation,
debug build, and the dedicated unsigned universal release workflow. The
release workflow passed source/security validation and core tests, assembled
the release APK, verified it was structurally valid and had no valid signature,
and uploaded the APK, SHA-256 file, and engine-support manifest as an Actions
artifact. The artifact is available for 30 days from the run page.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `52524321108` | **PASS** | source/dependency validation, core tests, Android lint/compiler, security checks and debug assembly |
| Debug build | `52524310697` | **PASS** | source validation, unit tests, debug APK assembly and asset upload |
| Universal unsigned release build | `52524310812` | **PASS** | source/security validation, unit tests, release assembly, unsigned verification and artifact upload |

Download the unsigned artifact from
<https://github.com/javadxpro/Bpak-vpn/actions/runs/52524310812>. That artifact
is not itself a published release and does not modify v0.2.2. It has not been
installed or tested on physical hardware. The sandbox could observe the
successful upload but could not retrieve the binary from GitHub's artifact
storage endpoint; the run's **Artifacts** section is the download path.

The follow-up signing workflow built `BpakVPN-v0.2.3-universal-signed.apk`,
verified the signatures on the release APKs and confirmed a common certificate
fingerprint, then attached the universal APK, checksum, fingerprint, engine
manifest and notice to a **draft** GitHub Release. The draft has not been
published and does not imply device/peer testing.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Signed v0.2.3 draft release | `52623647754` | **PASS** | source/security validation, unit tests, signed release build, APK signature verification and draft asset upload |

Draft release: <https://github.com/javadxpro/Bpak-vpn/releases/tag/untagged-623ff6257ab6b35a174b>.

### Historical CI verification (observed)

#### v0.1.4 — previous stable release build; predates libbox

The final three workflows passed on app commit `98aec7587dd69a7445727562545a8b70344fd965`
(tag `v0.1.4`, PR #1). The MediaStore writer explicitly targets Android's
primary external volume so the Documents relative path is writable; an earlier
v0.1.4 run was superseded and the tag/assets were rebuilt after that correction. Diagnostics now has **Save redacted logs to Documents**:
Android 10+ uses `MediaStore` with `RELATIVE_PATH=Documents` and no broad storage
permission; Android 6–9 falls back to the system document picker. The report
contains the last 500 in-memory log entries, connection state, app/API version,
traffic counters and installed engines. It does not add the raw profile; secret
redaction within the logs is best-effort. Review before sharing, as the report
may include the VPN server hostname/IP. Export is user-initiated and never
uploaded by the app. The `Clear logs` action now actually clears the
in-memory ring buffer; files previously exported to Documents remain there.

At the v0.1.4 source revision, the local post-change run of `tools/verify.sh`
passed 41/41 tests and type-checked the Android 35 MediaStore/SAF code. `aapt2`
reported package `com.bpak.vpn`, versionCode `5`, versionName `0.1.4`. Those are
historical v0.1.4 results, not a build of the current branch. No physical-device
write or document-picker interaction has been run, so storage behavior remains
source/build-verified only.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `50136448392` | **PASS** | dependency/pin validation, `:core:verification` (41 tests), app lint/compile, security checks and `:app:assembleDebug` |
| Debug build | `50136435436` | **PASS** | source validation, tests, `:app:assembleDebug`, checksums and debug APK publishing |
| Release build | `50136439940` | **PASS** | source validation, tests, `:app:assembleRelease`, checksums, corrected release notes, and replacement of v0.1.4 release assets |

Release [v0.1.4](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.4)
has 13 assets (five debug APKs, five unsigned release APKs, two checksum
files and `RELEASE_NOTES.md`); target is `arena/fda821a2-bpak-vpn` and
`isPrerelease=false`.

#### v0.1.3 — handshake-gated connection state (superseded by v0.1.4)

All three workflows passed on the v0.1.3 app commit
`f274fe36042a862ed110a84ad63b59566fb805b9` (tag `v0.1.3`, PR #1). This release
fixes the user-reported "connects but no internet": v0.1.2 called `onReady`
immediately after `wgTurnOn()`, which only starts the userspace tunnel and does
not prove the WireGuard peer answered. v0.1.3 withholds `ENGINE_READY` until
`GoBackend.getStatistics()` shows a non-zero latest-handshake time and
`totalTx() > 0`; otherwise it tears down the tunnel and reports
`WireGuard handshake timed out` after `NetworkSettings.connectTimeoutMs`.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `49968525281`, then `49969368594` after the CI notes fix | **PASS** | source/dependency pins, `:core:dependencies`, `:core:verification` (41 tests), `:app:lintDebug`, `:app:compileDebugKotlin`, security checks, `:app:assembleDebug` |
| Debug build | `49968513431`, then `49969364663` | **PASS** | `tools/validate.py`, `:core:verification` + `:app:assembleDebug`, SHA-256 checksums, debug APKs published as release assets |
| Release build | `49968528172`, then `49969407336` | **PASS** | `tools/validate.py`, `:core:verification`, `:app:assembleRelease`, SHA-256 checksums, release notes, GitHub Release publish. The second run added the missing `RELEASE_NOTES.md` asset after `release.yml` was fixed to include it on creation. |

The 13 release assets are at
<https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.3>: five debug APKs,
five `*-release-unsigned.apk` files, `RELEASE_NOTES.md`, `SHA256SUMS-debug.txt`
and `SHA256SUMS.txt`. The release target is `arena/fda821a2-bpak-vpn` and the
prerelease flag is off. Its notes state that `CONNECTED` is now withheld until a
real handshake and that the adapter is still not integration-tested on hardware.

#### v0.1.2 — main-thread DNS fix (superseded by v0.1.3)

All three workflows passed on commit `66390ea3d50b6d34f5faf72cac66b011b421f716`
(tag `v0.1.2`, PR #1). This release fixes the user-reported
`WireGuard start failed: NetworkOnMainThreadException`: `GoBackend` resolves
peer hostnames with `InetAddress.getAllByName()` during `setState()`, so all
backend calls now run on a dedicated executor instead of the main thread.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `49946325327` | **PASS** | source/dependency pins, `:core:dependencies`, `:core:verification` (41 tests), `:app:lintDebug`, `:app:compileDebugKotlin`, security checks, `:app:assembleDebug` |
| Debug build | `49946317371` | **PASS** | `tools/validate.py`, `:core:verification` + `:app:assembleDebug`, SHA-256 checksums, debug APKs published as release assets |
| Release build | `49946359627` | **PASS** | `tools/validate.py`, `:core:verification`, `:app:assembleRelease`, SHA-256 checksums, release notes, GitHub Release publish |

Its 13 release assets are at
<https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.2>. This release is
superseded because it still reported `Connected` before a peer handshake,
producing the "connects but no internet" symptom when the endpoint/key/UDP path
was wrong.

#### v0.1.1 — WireGuard integration (superseded by v0.1.2 / v0.1.3 / v0.1.4)

All three workflows passed on commit `6527342d6ebdc9269fc2a0ce3822edcd1b7b8649`
(tag `v0.1.1`, PR #1). This is the first CI run that resolves and compiles the
real `com.wireguard.android:tunnel:1.0.20250531` AAR; local type-checking uses
stubs because the sandbox cannot download Maven Central artifacts.

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `49941434677` | **PASS** | source/dependency pins, `:core:dependencies`, `:core:verification` (41 tests), `:app:lintDebug`, `:app:compileDebugKotlin`, security checks, `:app:assembleDebug` |
| Debug build | `49941429270` | **PASS** | `tools/validate.py`, `:core:verification` + `:app:assembleDebug`, SHA-256 checksums, debug APKs published as release assets |
| Release build | `49941451416` | **PASS** | `tools/validate.py`, `:core:verification`, `:app:assembleRelease`, SHA-256 checksums, release notes, GitHub Release publish |

Its 13 release assets are at
<https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.1>. This release is
superseded because `WireGuardEngine.start()` still called `GoBackend.setState()`
on the main thread, producing `NetworkOnMainThreadException` on devices with
hostname endpoints.

#### v0.1.0 — initial release (superseded)

All three workflows passed on commit `4d3e83209b1892f7e26b01fea4828017f08c82fc`
(tag `v0.1.0`).

| Workflow | Run ID | Result | What ran |
| --- | --- | --- | --- |
| Pull request validation | `49762420225` | **PASS** | source/dependency pins, `:core:dependencies`, `:core:verification` (40/40), `:app:lintDebug`, `:app:compileDebugKotlin`, security checks, `:app:assembleDebug` |
| Debug build | `49762407909` | **PASS** | `tools/validate.py`, 40 unit tests, `:app:assembleDebug`, SHA-256 checksums, release assets |
| Release build | `49762554283` | **PASS** | `tools/validate.py`, 40 unit tests, `:app:assembleRelease`, SHA-256 checksums, release notes, GitHub Release publish |
| Debug build (earlier) | `49760208183`, `49758881625`, `49757986790` | PASS | earlier successful builds on the same source tree |
| Release build (earlier) | `49760209577`, `49758877408` | PASS | earlier successful release builds |
| Pull request validation (earlier) | `49761235853` | PASS | validation on the pre-docs commit |

`actions/upload-artifact@v4` failed in several v0.1.0 runs with
`Artifact storage quota has been hit`; this is an account-wide GitHub Actions
quota, not a build failure. The upload steps are `continue-on-error` and the
authoritative APKs are published as GitHub Release assets.

Release signing secrets were not configured for either tag, so the
`*-release-unsigned.apk` files are **not installable** until signed locally.
The `*-debug.apk` files are signed by AGP's auto-generated debug key and are
installable, but have not been installed or exercised on a device in this
repository.

### Not tested

| Area | Status | Why |
| --- | --- | --- |
| Real connection through a SOCKS5/HTTP/SS/Trojan/VLESS server | Not integration-tested | No controlled test server or Android emulator available in the sandbox |
| TUN TCP state machine under real browser traffic | Not integration-tested | Requires an Android device/emulator |
| DNS over HTTPS / DoT against a live resolver | Not integration-tested | Requires network access from a device |
| libbox engine start / `checkConfig` / TUN hand-off | Not integration-tested | No current-branch AAR/APK build is recorded; generated API and Android runtime behavior are unverified |
| WireGuard `GoBackend.setState(UP)` / TUN establishment / UDP socket protection / real peer handshake | Not integration-tested | Real AAR was compiled in historical CI; v0.1.3 gates `CONNECTED` on statistics but no device/peer test has been run in this repository |
| Diagnostic report writing to `/storage/emulated/0/Documents` / legacy SAF picker | Not runtime-tested | Source is type-checked and CI-built; no physical device/emulator is available here |
| Always-on VPN, boot restore, Doze, Wi-Fi↔mobile migration, process termination | Not verified | Requires physical device and long-running observation |
| ARM64 / ARMv7 / x86 APK installation | Not verified | No device/emulator |
| Kill switch effectiveness and DNS/IPv6 leak protection | **Not claimed** | Requires packet-capture tests on hardware |
| Packet loss | Not measurable from VpnService; dashboard reports dropped UDP packets instead of a fabricated percentage | By design |

## Honest summary

A compiled APK is **not** proof of VPN functionality. The current workspace
passes 64/64 pure-JVM tests and Android source type-checking (using local
WireGuard stubs). The published v0.2.2 APK omits libbox; the v0.2.3 workflow is
configured to build the same verified engine subset plus WireGuard URI support.
No APK has been installed on a device, connected to a peer, or shown to carry
traffic; neither the Kotlin proxy nor WireGuard has a device/server integration
test. A `Connected` label remains an application state backed by the engines'
startup/probe checks, not proof that all web traffic flows. No VPN data path has
been integration-tested or verified on physical Android hardware in this
repository. The final objective ("verifiably functional on a device") remains
open and is listed as the top item in `LIMITATIONS.md`.
