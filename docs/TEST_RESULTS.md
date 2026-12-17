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

### Local verification (this workspace)

Command: `tools/verify.sh` (JDK 21.0.8.2, Kotlin 2.1.21, android.jar API 35).

| Check | Result |
| --- | --- |
| `:core` Kotlin compilation | PASS — 0 errors |
| `:core` unit suite | **PASS — 41 / 41** |
| Android app type-check against Android 35 stubs | PASS — 0 errors (deprecation warnings for `android.hardware.Camera` only). WireGuard classes are represented by local type-check stubs in `tools/stubs/`; the real AAR is compiled only in CI. |
| Real WireGuard AAR compilation locally | NOT RUN — Maven Central artifact is not downloadable in this sandbox; verified in CI |
| `tools/validate.py` source/security checks | PASS (run as part of `verify.sh`) |
| Android resource/manifest validity | PASS — `aapt2 compile`, `aapt2 link` and `aapt2 dump badging` on the source app manifest/resources (API 35 stubs). `tools:node="remove"` is processed by AGP's manifest merger in CI, not by `aapt2`. |
| Gradle `assembleDebug` locally | NOT RUN (no Android SDK / JDK 17 / Gradle in sandbox) |
| Gradle `assembleDebug` / `assembleRelease` in CI | **PASS** (see v0.1.3 section below) |
| APK produced locally | NO |
| APK produced in CI | YES — 5 debug APKs + 5 unsigned release APKs + universal variants, attached to release `v0.1.3` (and the earlier `v0.1.2` / `v0.1.1` / `v0.1.0`) |

Unit test coverage (41 tests): JSON codec, Base64, protocol detection for 12+ URI schemes, sing-box/V2Ray/Clash/.ovpn/wg.conf detection, VLESS/VMess/SS/SIP002/OpenVPN/WireGuard parsing, unknown-field preservation on export, validation errors, base64/plain subscriptions and diffing, engine selection + explicit pin + unsupported transport warnings, include/exclude split tunnelling, IPv4/IPv6 route plans, LAN-bypass CIDR subtraction, CIDR validation, connection lifecycle, permission denial, handshake timeout, exponential-backoff reconnect, engine-crash retry exhaustion, IPv4/IPv6 TCP/UDP packet checksums, DNS response construction, secret redaction, fingerprint stability, sing-box config generation/merge, profile and settings serialization round trips, REALITY/XTLS engine gating, raw-document-only endpoint selection, MASQUE unsupported status, Hysteria/Naive config generation, and selection of the bundled WireGuard tunnel engine (including the unsupported case when it is absent).

### CI verification (observed)

#### v0.1.3 — handshake-gated connection state (current)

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

#### v0.1.1 — WireGuard integration (superseded by v0.1.2 / v0.1.3)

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
| libbox engine start / `checkConfig` / TUN hand-off | Not integration-tested | AAR is not bundled; reflection API is unverified on device |
| WireGuard `GoBackend.setState(UP)` / TUN establishment / UDP socket protection / real peer handshake | Not integration-tested | Real AAR is compiled in CI; v0.1.3 gates `CONNECTED` on statistics but no device/peer test has been run in this repository |
| Always-on VPN, boot restore, Doze, Wi-Fi↔mobile migration, process termination | Not verified | Requires physical device and long-running observation |
| ARM64 / ARMv7 / x86 APK installation | Not verified | No device/emulator |
| Kill switch effectiveness and DNS/IPv6 leak protection | **Not claimed** | Requires packet-capture tests on hardware |
| Packet loss | Not measurable from VpnService; dashboard reports dropped UDP packets instead of a fabricated percentage | By design |

## Honest summary

A compiled APK is **not** proof of VPN functionality. The pure logic of this
project is unit-tested, the whole application is type-checked (with local stubs
for the WireGuard AAR), and both debug and release APKs compile in CI. The
WireGuard adapter is now bundled and selectable, and both the v0.1.2 main-thread
DNS fix and the v0.1.3 handshake gating are verified only by source review,
local type-checking and green CI builds; it has **not** been started on a device,
connected to a peer, or shown to carry traffic. A `Connected` label remains an
application state, not proof that web traffic flows. No VPN data path
has been integration-tested or verified on physical Android hardware in this
repository. The final objective ("verifiably functional on a
device") therefore remains open and is listed as the top item in `LIMITATIONS.md`.
