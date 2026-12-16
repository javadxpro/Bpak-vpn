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
| `:core` unit suite | **PASS — 40 / 40** |
| Android app type-check against Android 35 stubs | PASS — 0 errors (deprecation warnings for `android.hardware.Camera` only) |
| `tools/validate.py` source/security checks | PASS (run as part of `verify.sh`) |
| Android resource/manifest validity | PASS — `aapt2 compile`, `aapt2 link` and `aapt2 dump badging` on the full app manifest/resources (API 35 stubs) |
| Gradle `assembleDebug` locally | NOT RUN (no Android SDK / JDK 17 / Gradle in sandbox) |
| APK produced locally | NO |

Unit test coverage (40 tests): JSON codec, Base64, protocol detection for 12+ URI schemes, sing-box/V2Ray/Clash/.ovpn/wg.conf detection, VLESS/VMess/SS/SIP002/OpenVPN/WireGuard parsing, unknown-field preservation on export, validation errors, base64/plain subscriptions and diffing, engine selection + explicit pin + unsupported transport warnings, include/exclude split tunnelling, IPv4/IPv6 route plans, LAN-bypass CIDR subtraction, CIDR validation, connection lifecycle, permission denial, handshake timeout, exponential-backoff reconnect, engine-crash retry exhaustion, IPv4/IPv6 TCP/UDP packet checksums, DNS response construction, secret redaction, fingerprint stability, sing-box config generation/merge, profile and settings serialization round trips, REALITY/XTLS engine gating, raw-document-only endpoint selection, MASQUE unsupported status and Hysteria/Naive config generation.

### CI verification

GitHub Actions workflows are configured for PR validation, debug builds and signed release builds. At the time this document was written, workflow results are recorded in the repository's Actions tab; this file will be updated with concrete run IDs after they complete. **No CI result is claimed here before it has been observed.**

### Not tested

| Area | Status | Why |
| --- | --- | --- |
| Real connection through a SOCKS5/HTTP/SS/Trojan/VLESS server | Not integration-tested | No controlled test server or Android emulator available in the sandbox |
| TUN TCP state machine under real browser traffic | Not integration-tested | Requires an Android device/emulator |
| DNS over HTTPS / DoT against a live resolver | Not integration-tested | Requires network access from a device |
| libbox engine start / `checkConfig` / TUN hand-off | Not integration-tested | AAR is not bundled; reflection API is unverified on device |
| Always-on VPN, boot restore, Doze, Wi-Fi↔mobile migration, process termination | Not verified | Requires physical device and long-running observation |
| ARM64 / ARMv7 / x86 APK installation | Not verified | No device/emulator |
| Kill switch effectiveness and DNS/IPv6 leak protection | **Not claimed** | Requires packet-capture tests on hardware |
| Packet loss | Not measurable from VpnService; dashboard reports dropped UDP packets instead of a fabricated percentage | By design |

## Honest summary

A compiled APK is **not** proof of VPN functionality. The pure logic of this
project is unit-tested and the whole application is type-checked, but the VPN
data path has **not** been integration-tested or verified on physical Android
hardware in this repository. The final objective ("verifiably functional on a
device") therefore remains open and is listed as the top item in `LIMITATIONS.md`.
