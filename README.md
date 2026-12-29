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
- **WireGuard adapter**: pinned Apache-2.0
  `com.wireguard.android:tunnel:1.0.20250531` AAR (`wireguard-go`) adapted into
  the same single `VpnService`. It accepts `.conf` profiles and a strictly
  validated, self-contained `wireguard://` URI subset; malformed/incomplete
  links and unknown options are refused. No peer/device integration test has
  been completed (see `docs/LIMITATIONS.md`).
- **sing-box / libbox adapter in source** (GPL-3.0), not in the verified APK.
  A pinned source-build path and config converters exist, but the generated AAR,
  Android TUN hand-off, and service lifecycle have not passed runtime/device
  integration. The v0.2.3 build intentionally leaves libbox out rather than
  implying that an adapter compile proves a working VPN engine. See
  `licenses/SOURCE_CODE.md` and `docs/PROTOCOL_MATRIX.md` for the exact scope.
- **Single `VpnService`**: Kotlin proxy and WireGuard engines, per-app
  include/exclude, MTU, IPv6, LAN bypass, network-change monitoring, timeouts,
  automatic reconnect, foreground notification, Always-on/boot support and
  connection history. Optional engines are not treated as present unless a
  runtime is actually bundled.
- **Security**: AES-256-GCM Android Keystore vault, no backups, redacted
  user-exportable diagnostic logs, no telemetry/analytics/ads, no hardcoded
  credentials, pinned dependencies.
- **CI verification**: v0.2.2 is already published unsigned. CI also built
  and signature-verified `BpakVPN-v0.2.3-universal-signed.apk`, then attached it
  to a v0.2.3 **draft** release. The draft has not been published.

See the [protocol compatibility matrix](docs/PROTOCOL_MATRIX.md) before assuming
a protocol works. "Config only" and "Via libbox" rows are **not** implemented
connections.

## Download

The already-published [v0.2.2 GitHub Release](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.2)
provides an unsigned universal release-variant APK for arm64-v8a, armeabi-v7a,
x86, and x86_64. It is not modified by this task. It omits the optional GPL-3.0
libbox AAR, so libbox-only protocols are unavailable.

The [v0.2.3 draft release](https://github.com/javadxpro/Bpak-vpn/releases/tag/untagged-623ff6257ab6b35a174b)
contains `BpakVPN-v0.2.3-universal-signed.apk`, its checksum, and the signing
certificate fingerprint. It is a **draft**, not a published release; the
[signing workflow](https://github.com/javadxpro/Bpak-vpn/actions/runs/52623647754)
verified the signed release APKs before creating it. The v0.2.3 build includes
the Kotlin proxy and WireGuard engines, including the validated `wireguard://`
subset; libbox is intentionally excluded pending runtime integration. The
separate [unsigned Actions artifact](https://github.com/javadxpro/Bpak-vpn/actions/runs/52524310812)
remains available for 30 days. Future releases continue to use the protected
`release-signing` environment; see [release signing setup](docs/RELEASE_SIGNING.md).
Diagnostics can save redacted logs to Documents; secret redaction is best-effort,
so review reports before sharing. The app has not been validated on physical
Android hardware.

## Verification status

| Status | Result |
| --- | --- |
| Implemented | Yes (see feature list above) |
| Compiled | v0.2.3 signed universal APK built and signature-verified in CI; attached to a draft release. libbox AAR/runtime and physical-device behavior remain unverified |
| Unit-tested | **Yes** — 64/64 pure-JVM tests in this workspace |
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
engine selection (including the WireGuard adapter and URI converter), routing,
lifecycle, packet/DNS codecs, redaction and storage. `tools/verify.sh` passes
64/64 pure-JVM tests and type-checks all Android sources. CI built and
signature-verified the v0.2.3 APK and attached it to a draft release; no libbox
AAR is included. WireGuard backend/DNS
work is dispatched off the main thread, and the app waits for `GoBackend`
statistics to show a peer handshake before reporting `CONNECTED`.
**Not** integration-tested against a real VPN server, **not** installed on an
emulator, **not** verified on physical Android hardware; the WireGuard adapter
in particular has never been started on a device. A green build is not proof that a tunnel works. Do not treat the
kill switch or DNS/IPv6 leak behaviour as a security guarantee until the
packet-capture tests in `docs/PLAN.md` are complete.

## License

Apache-2.0 for this project's code; see [LICENSE](LICENSE), [NOTICE](NOTICE)
and [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md). The v0.2.2 release and v0.2.3
branch build omit GPL-3.0 sing-box/libbox pending runtime integration. See
[`licenses/`](licenses/) for the source-build path and license obligations
before experimenting with or redistributing an APK that includes libbox.
