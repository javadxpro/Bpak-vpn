# Bpak VPN

A unified, multi-engine Android VPN client. One `VpnService`, one coordinated
TUN interface, and a common engine contract — not a WireGuard-only or
sing-box-only wrapper.

## What is in this repository

- **Complete Android source** (`:app`) with 13 screens: Dashboard, Configurations,
  Configuration editor, Import, Subscriptions, App routing, DNS, Advanced
  network, Monitoring, Diagnostics, Engine management, General settings, About.
- **Dependency-free pure-Kotlin core** (`:core`): JSON, Base64, configuration
  detection/parsing/validation/export, subscriptions, engine capability
  selection, split-tunnel route planning, connection state machine, IPv4/IPv6
  packet + DNS codecs, secret redaction and serialization. 41 unit tests.
- **Bundled Kotlin TUN engine**: real TCP relay with dialers for SOCKS4, SOCKS5,
  HTTP/HTTPS CONNECT, Shadowsocks AEAD, Trojan and VLESS (TCP/WebSocket/TLS),
  plus DoH/DoT/UDP/TCP DNS forwarding. No native library required.
- **Bundled official WireGuard engine**: pinned Apache-2.0
  `com.wireguard.android:tunnel:1.0.20250531` AAR (`wireguard-go`) adapted into
  the same single `VpnService`; wg.conf profiles are selectable. It has not been
  integration-tested on hardware (see `docs/LIMITATIONS.md`).
- **Optional sing-box / libbox engine** built from pinned upstream source, plus
  generated sing-box JSON configuration. `libbox.aar` is deliberately not
  bundled (see `docs/RESEARCH.md`).
- **Single `VpnService`**: Kotlin/libbox routes, DNS, per-app include/exclude, MTU, IPv6,
  LAN bypass, network-change monitoring, timeouts, automatic reconnect,
  foreground notification, Always-on/boot support and connection history.
- **Security**: AES-256-GCM Android Keystore vault, no backups, redacted
  user-exportable diagnostic logs, no telemetry/analytics/ads, no hardcoded
  credentials, pinned dependencies.
- **CI**: PR validation, debug APK + tests + checksum artifact, signed release
  with GitHub Release, and a source-built optional libbox AAR workflow.

See the [protocol compatibility matrix](docs/PROTOCOL_MATRIX.md) before assuming
a protocol works. "Config only" and "Via libbox" rows are **not** implemented
connections.

## Download

Release [v0.1.4](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.4) contains
`app-universal-debug.apk` (installable, AGP debug-signed), per-ABI debug APKs,
unsigned release APKs, and `SHA256SUMS*.txt` checksums. It adds a **Save redacted
logs to Documents** action to Diagnostics. Android 10+ writes the report to
`/storage/emulated/0/Documents/` without requesting broad storage permission;
older Android versions use the system document picker. Reports contain recent
logs and connection state, not the raw profile; credential redaction is
best-effort. Review the file before sharing: it can include the VPN server
hostname/IP. [v0.1.3](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.3)
added handshake-gated connection state; older releases are described in the
release history. To install an optimized release APK you must first sign it
locally or configure the `SIGNING_*` GitHub Secrets.

## Verification status

| Status | Result |
| --- | --- |
| Implemented | Yes (see feature list above) |
| Compiled | **Yes** — debug + release APKs built in GitHub Actions |
| Unit-tested | **Yes** — 41/41 pure-JVM tests |
| Integration-tested | **No** — no controlled VPN/proxy server test |
| Verified on physical Android hardware | **No** |

## Quick start

```
./gradlew :core:verification
./gradlew :app:assembleDebug
```

Or run `tools/bootstrap-tools.sh && tools/verify.sh` to type-check the whole
application without an Android SDK. Full instructions: [INSTALL.md](INSTALL.md).

## Documentation

| Document | Contents |
| --- | --- |
| [AUDIT.md](docs/AUDIT.md) | Original repository state and environment |
| [RESEARCH.md](docs/RESEARCH.md) | Upstream projects, licenses, VpnService and dedicated-engine research |
| [PROTOCOL_MATRIX.md](docs/PROTOCOL_MATRIX.md) | Required engine, formats, auth, status, actual tests |
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | Layers, ADRs, data flow, extension points |
| [PLAN.md](docs/PLAN.md) | Phases, milestone status, roadmap |
| [DEPENDENCIES.md](docs/DEPENDENCIES.md) | Pins, licenses, compliance |
| [TEST_RESULTS.md](docs/TEST_RESULTS.md) | What ran, what passed, what did not |
| [LIMITATIONS.md](docs/LIMITATIONS.md) | Honest functional, security and verification gaps |

## Honest status

Implemented + Compiled + Unit-tested: parsing, detection, validation, engine
selection (including the bundled WireGuard engine), routing, lifecycle,
packet/DNS codecs, redaction, storage. The whole Android app is type-checked
(with local stubs for the WireGuard AAR), and the real AAR is compiled in CI.
WireGuard backend/DNS work is dispatched off the main thread, and the app no
longer reports `CONNECTED` until `GoBackend.getStatistics()` shows a real peer
handshake.
**Not** integration-tested against a real VPN server, **not** installed on an
emulator, **not** verified on physical Android hardware; the WireGuard adapter
in particular has never been started on a device. A green build is not proof that a tunnel works. Do not treat the
kill switch or DNS/IPv6 leak behaviour as a security guarantee until the
packet-capture tests in `docs/PLAN.md` are complete.

## License

Apache-2.0 for this project's code; see [LICENSE](LICENSE), [NOTICE](NOTICE)
and [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md). Adding `libbox.aar` introduces
GPL-3.0 obligations.
