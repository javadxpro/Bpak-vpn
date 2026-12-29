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
  packet + DNS codecs, secret redaction and serialization. Clash/Mihomo/Stash
  YAML imports common proxy entries as separate profiles; local
  Shadowrocket/Surge/Loon `[Proxy]` and Quantumult X `[server_local]` entries
  are imported as endpoint-only profiles. Standard ShadowsocksR links and
  Shadowrocket SSR entries are preserved as config-only (no SSR engine is
  installed). Groups, routing rules, scripts, and remote resources are not
  translated or executed. Standard share links and supported JSON—not private
  app backups or account sync—are the exchange path for the listed client apps.
  Hiddify install links can be saved as manual subscriptions; their remote URL
  is never fetched automatically. See the compatibility matrix for exact limits.
- **Bundled Kotlin TUN engine**: real TCP relay with dialers for SOCKS4, SOCKS5,
  HTTP/HTTPS CONNECT, Shadowsocks AEAD, Trojan and VLESS (TCP/WebSocket/TLS),
  plus DoH/DoT/UDP/TCP DNS forwarding. No native library required.
- **WireGuard adapter in the verified v0.1.4 APK**: pinned Apache-2.0
  `com.wireguard.android:tunnel:1.0.20250531` AAR (`wireguard-go`) adapted into
  the same single `VpnService`; `.conf` profiles are selectable. It has not been
  integration-tested against a peer or on hardware (see `docs/LIMITATIONS.md`).
- **sing-box / libbox integration in progress** (GPL-3.0). The release and
  dedicated AAR workflows are configured to build it from pinned upstream
  source; PR/debug APKs omit this optional AAR so app compilation can be checked
  independently. The AAR build and Android runtime integration are not yet
  verified. The converter covers common protocol URIs, a limited single-outbound
  V2Ray JSON subset, and some OpenVPN `.ovpn` files. See
  `licenses/SOURCE_CODE.md` and `docs/PROTOCOL_MATRIX.md`; do not assume every
  protocol-table row is implemented.
- **Single `VpnService`**: Kotlin routes and DNS (plus libbox when its source-built
  AAR is present), per-app include/exclude, MTU, IPv6, LAN bypass,
  network-change monitoring, timeouts, automatic reconnect,
  foreground notification, Always-on/boot support and connection history.
- **Security**: AES-256-GCM Android Keystore vault, no backups, redacted
  user-exportable diagnostic logs, no telemetry/analytics/ads, no hardcoded
  credentials, pinned dependencies.
- **CI verification**: PR validation, debug packaging and the v0.2.1 release
  workflow passed. The release contains one unsigned universal APK for all four
  ABIs and omits the optional libbox AAR; it has not been tested on a physical
  device.

See the [protocol compatibility matrix](docs/PROTOCOL_MATRIX.md) before assuming
a protocol works. "Config only" and "Via libbox" rows are **not** implemented
connections.

## Download

The [v0.2.1 GitHub Release](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.1)
provides one universal release-variant APK for arm64-v8a, armeabi-v7a, x86, and
x86_64. It is intentionally unsigned so users can sign it with their own private
keystore before installation. This already-published release is not changed by the
new signing workflow. Future GitHub releases use the persistent keystore in the
protected `release-signing` Actions environment, and the workflow verifies that
all release variants share one certificate. See
[release signing setup](docs/RELEASE_SIGNING.md). Keep the key private and
backed up; only builds signed with the same key can update that installed package
in place. The optional GPL-3.0 libbox AAR is not included, so libbox-only
protocols are unavailable.

The [v0.2.0 debug prerelease](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.0)
contains the Quick Settings tile and omits the optional GPL-3.0 libbox AAR, so
libbox-only protocols are unavailable. Diagnostics can save redacted logs to
Documents; Android 10+ does so without broad storage permission. Secret
redaction is best-effort, so review reports before sharing. The app has not been
validated on physical Android hardware.

## Verification status

| Status | Result |
| --- | --- |
| Implemented | Yes (see feature list above) |
| Compiled | **CI release build passed** for the v0.2.1 universal unsigned APK; libbox AAR build and physical-device behavior are not verified |
| Unit-tested | **Yes** — 62/62 pure-JVM tests in this workspace |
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
| [RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) | Persistent GitHub Actions release signing, protected secrets and fingerprint verification |
| [LIMITATIONS.md](docs/LIMITATIONS.md) | Honest functional, security and verification gaps |

## Honest status

Implemented + locally type-checked + unit-tested: parsing, detection, validation,
engine selection (including the WireGuard adapter), routing, lifecycle, packet/DNS
codecs, redaction and storage. The whole Android app is type-checked
(with local stubs for native APIs). Historical CI built v0.1.4 APKs with the
WireGuard AAR; the new libbox source build and current-branch APK build have
not been run.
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
and [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md). This branch configures CI to
build a GPL-3.0 sing-box/libbox AAR, but no APK containing it has been verified
or published. See [`licenses/`](licenses/) for the license and source-build
instructions. The verified v0.1.4 APK does not include the GPL-3.0 libbox
engine; see its release assets and dependency notices for the components it
does include.
