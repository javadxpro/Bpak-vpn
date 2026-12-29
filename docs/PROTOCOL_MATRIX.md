# Protocol compatibility matrix

Status reflects source and build evidence available on 2026-12-16. The already-
published v0.2.2 universal APK is unsigned and includes the Kotlin proxy and
WireGuard engines but omits libbox. The v0.2.3 workflow built the same engine
set plus the validated `wireguard://` URI subset. Its signed universal APK is
attached to a draft release (not published), and an unsigned Actions artifact
also remains available. Neither APK has been validated on a physical device.

## Status legend

- **Implemented in APK** — the packaged engine has a connection path and the
  relevant pure-JVM logic is tested. This is not a claim of success against a
  real server or on a device.
- **Config only in APK** — imported/converted/validated, but the APK does not
  contain a verified runtime that can connect it.
- **Not implemented** — no usable connection path exists; see the blocker.

The **Test results** column describes local parsing/conversion/selection tests
or Android type-checking. No row claims integration testing on a device.

| Protocol | Required engine | Supported config formats / limitations | Authentication | Status | Test results |
| --- | --- | --- | --- | --- | --- |
| WireGuard | Pinned `com.wireguard.android:tunnel:1.0.20250531` AAR | v0.2.2 accepts `[Interface]`/`[Peer]` `.conf`; v0.2.3 adds a self-contained `wireguard://` subset requiring keys, Address, AllowedIPs and endpoint. Unknown query fields are refused. | Curve25519 keys, optional PSK | **Implemented**; handshake-gated status, no device test. Uses config Address/DNS/MTU/AllowedIPs; app-level network settings are ignored. | `.conf` and URI parse/validation/selection/conversion unit-tested; Kotlin adapter type-checked; no device/peer test |
| AmneziaWG | Dedicated `amneziawg-go` JNI or compatible core | `vpn://`; wg.conf with `Jc`/`Jmin`/etc. is preserved but not mapped to an engine | WireGuard keys plus obfuscation parameters | Config only | parse unit |
| OpenVPN | Optional sing-box `openvpn-client` endpoint; no verified OpenVPN 3/libbox runtime in the APK | Limited `.ovpn` conversion and raw sing-box JSON config can be generated; external file references/unsupported directives are rejected. Share URIs are not self-contained. | user/password and supported inline CA/cert/key/tls-auth/tls-crypt material | **Config only in APK**; converter tests do not make OpenVPN connectable without a verified runtime | parser, conversion, multiple remotes, inline TLS-auth and refusal cases unit-tested |
| IKEv2/IPsec | Android `Ikev2VpnProfile` (API 30+) or strongSwan | `ikev2://` is detected; no adapter | PSK / EAP / certificates | Not implemented; platform-managed VPN conflicts with the single-`VpnService` design | selection unit (unsupported) |
| VLESS (TCP/TLS) | Bundled Kotlin engine; optional libbox converter | `vless://` | UUID | **Implemented** by Kotlin TCP engine for its supported subset | parse, selection, config unit; engine type-checked |
| VLESS + WebSocket/TLS | Bundled Kotlin engine; optional libbox converter | `vless://…type=ws`; Kotlin WS path has supported framing/header subset | UUID | **Implemented** by Kotlin engine for its supported subset | parse unit; engine type-checked |
| VLESS + REALITY / XTLS Vision / gRPC | Optional libbox; not bundled in the verified APK. Xray is not integrated. | Share URI or supported single-outbound V2Ray JSON maps fields, but no installed runtime handles these transports | UUID, REALITY public key/short ID, optional flow | **Config only in APK** | REALITY/Vision conversion and engine-gating tests; no runtime/integration test |
| VLESS + XHTTP | Xray-core (not integrated) | `type=xhttp` is recognized but refused; pinned sing-box v1.14.9 does not provide this transport | UUID | **Not implemented** in this build | Selector contains an explicit refusal; no dedicated XHTTP test in the current suite |
| VMess | Optional libbox; not bundled in the verified APK | `vmess://` base64 JSON and a limited outbound conversion | UUID + alterId | **Config only in APK** | parse, selection and config tests |
| Trojan (TLS) | Bundled Kotlin engine | `trojan://` | Password | **Implemented** for the bundled TCP/TLS subset | parse unit; engine type-checked |
| Trojan over WebSocket | Bundled Kotlin engine | `trojan://…type=ws` | Password | **Implemented** for the bundled WS subset | parse unit; engine type-checked |
| Shadowsocks (AEAD) | Bundled Kotlin engine | SIP002 `ss://` / supported legacy form; AES-GCM and API-28+ ChaCha20-Poly1305 | Method + password | **Implemented** for supported AEAD methods | parse unit; engine type-checked |
| Shadowsocks 2022 | Optional libbox; not bundled in the verified APK | `ss://` with `2022-blake3-*`; not supported by Kotlin engine | Identity PSKs | **Config only in APK** | detection unit; no runtime test |
| ShadowsocksR | None in this build | `ssr://` URI and Shadowrocket `[Proxy]` entries are parsed and round-trip preserved; protocol/cipher/obfs parameters are retained | Password + protocol-specific parameters | **Config only; connection is refused because no SSR engine is registered** | URI parsing, subscription import, INI conversion, round-trip, and unsupported selection unit-tested |
| SOCKS4 | Bundled Kotlin engine | `socks4://` | Optional user ID | **Implemented** | detection and config unit; engine type-checked |
| SOCKS5 | Bundled Kotlin engine | `socks5://`, `socks://` | None or user/password | **Implemented** | parse/selection unit; engine type-checked |
| HTTP proxy (CONNECT) | Bundled Kotlin engine | `http://` | Optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| HTTPS proxy (TLS + CONNECT) | Bundled Kotlin engine | `https://` | Optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| SSH tunnel | Optional libbox; not bundled in the verified APK | `ssh://` fields are converted, but key handling has no verified Android engine | User/password/key | **Config only in APK** | detection unit; no runtime test |
| NaiveProxy | libbox (`with_naive_outbound`) | `naive+https://` / supported `naive+http://` URI fields | User/password | **Via libbox (build unverified)** | detection + config unit |
| Hysteria / Hysteria2 | libbox (`with_quic`) | `hysteria://`, `hysteria2://`, `hy2://`; mapped auth, TLS, bandwidth and supported Hysteria2 options | Password / auth string | **Via libbox (build unverified)** | detection + config unit |
| TUIC | libbox (`with_quic`) | `tuic://` | UUID + password | **Via libbox (build unverified)** | detection unit |
| AnyTLS | Optional libbox; not bundled in the verified APK | `anytls://` | Password | **Config only in APK** | detection + config unit |
| MASQUE | sing-box testing branch; not pinned stable v1.14.9 | `masque://` detected; no converter/engine | TLS | Not implemented in pinned release | detection + selection unit |
| WebSocket transport | Bundled Kotlin engine / libbox | `type=ws`; Kotlin implementation is limited to supported parent protocols | As parent protocol | **Implemented** for supported Kotlin protocols | engine type-checked |
| gRPC / HTTP/2 / HTTPUpgrade / QUIC transports | libbox; gRPC needs project-specific `with_grpc` in addition to upstream Android shared tags | Supported converter mappings where present; XHTTP is deliberately excluded | As parent protocol | **Via libbox (build unverified)**; actual AAR build and runtime remain unverified | Converter/validator code is locally type-checked; no dedicated transport unit or integration tests |
| Tailscale | Optional libbox; not bundled in the verified APK | Raw sing-box JSON config only; no `tailscale://` converter | Tailnet key | **Config only in APK** | selection unit; no runtime test |
| OpenConnect | sing-box `openconnect` endpoint (`with_openconnect`) | Raw sing-box JSON only; import/share URI is not converted to an endpoint | User/password + certificate | **Via libbox (build unverified; raw JSON only)** | detection + selection unit |
| Psiphon | Dedicated `psiphon-tunnel-core` | `psiphon://` detected; no engine | Sponsor configuration | Not implemented | detection + selection unit |
| Tor | sing-box Tor outbound plus a user-supplied Tor executable | Raw sing-box JSON with `executable_path`; no bundled Tor binary | Bridge lines | **Via libbox (build unverified; raw JSON + external binary only)** | selection unit; no runtime test |
| DNS tunneling (dnstt/VayDNS/MasterDNS) | Dedicated Go engine | URI formats may be detected; no engine | Tunnel key | Not implemented | detection + selection unit |
| sing-box JSON | Optional libbox; not bundled in the verified APK | Raw JSON is preserved and the app can merge a TUN inbound, but no runtime validates/starts it in the shipped build | As document | **Config only in APK** | generation/merge unit |
| V2Ray/Xray JSON | Limited single-outbound converter to libbox | A subset of single-outbound VLESS/VMess/Trojan/Shadowsocks/SOCKS/HTTP and supported TCP/WS/gRPC/HTTP/HTTPUpgrade/QUIC settings; multi-outbound routing and unsupported transports/settings are rejected, not silently dropped | As document | **Via libbox (limited converter; build unverified)** | VLESS REALITY/Vision and WS conversion tested; routing/mKCP rejection tested |
| Clash/Mihomo/Stash-compatible YAML | Importer converts individual entries; current APK connects only protocols handled by Kotlin or WireGuard | Safe, dependency-free parser imports common `vless`, `vmess`, `trojan`, `ss`, `socks5`, `http`, Hysteria, TUIC, AnyTLS, Naive, SSH, and WireGuard entries. WireGuard entries become `.conf`. Groups/rules/providers, YAML anchors, plugin modes, SSR, and unknown types are not translated; warnings are surfaced. | **Import/conversion implemented**; connectability is per-engine. libbox-only nodes are config-only in the current APK. | YAML block/inline parsing, WS/TLS mapping, import/export round-trip, unsupported-type warning, WireGuard conversion and engine selection unit-tested |
| Shadowrocket/Surge/Loon Proxy INI | Depends on imported endpoint protocol; no policy/group execution | Local `[Proxy]` and `[Proxies]` entries for supported URI-convertible protocols become individual endpoint profiles. Supported SSR entries are retained as config-only. Groups, policies, rules, scripts, remote resources, and unsupported options are omitted and warned. | **Implemented for local endpoint subset only**; this is format conversion, not a Shadowrocket/Surge/Loon runtime. | VLESS WebSocket/TLS, Shadowsocks and SSR entries, option quoting, group-loss warnings, and SSR no-engine refusal unit-tested |
| Quantumult X INI | Depends on imported endpoint protocol; no policy/group execution | Local `[server_local]` entries for supported protocols become individual endpoint profiles. Policy groups, filter rules, rewrite/mitm scripts, and remote resources are not interpreted. | **Implemented for local endpoint subset only**; this is format conversion, not a Quantumult X runtime. | VLESS WebSocket and Trojan import plus subscription splitting unit-tested |

## Client-app import scope

Imports are content-based, not integrations with the source apps. V2RayNG,
NekoBox, Hiddify, v2rayTun, V2Box and FoXray can be used as sources when they
export one of the supported standard share URIs, V2Ray/sing-box JSON documents,
or subscription bodies. Stash is covered only by the shared Clash-compatible
YAML subset. Shadowrocket/Surge/Loon and Quantumult X are covered only by their
local endpoint sections described above. Private app databases, account sync,
app-specific encrypted backups and remote scripts/policy resources are not imported. Hiddify `install-config`/`add-profile`/`import` links with an HTTP(S) `url` are recognized and saved as subscriptions; they are never fetched automatically.
The supported import of a configuration does not imply that a compatible
runtime is bundled or that the source app's behavior is reproduced.

## Engine capability summary

| Engine | In v0.2.3 branch build? | Actual packaged connection scope |
| --- | --- | --- |
| Kotlin ProxyEngine | Yes | SOCKS4/5, HTTP/HTTPS CONNECT, Shadowsocks AEAD, Trojan, VLESS (TCP/WS/TLS), direct TCP and DNS; no general UDP relay |
| WireGuard tunnel AAR | Yes | `.conf` and validated `wireguard://` URI subset through `GoBackend`; UDP-only userspace backend |
| sing-box / libbox | **No** | Source adapter/converters remain in source, but no AAR/TUN hand-off is included until runtime integration is verified |
| Separate Xray-core, OpenVPN 3, platform IKEv2, AmneziaWG, Psiphon, Tor binary, DNS-tunnel clients | No | No verified dedicated Android adapters are bundled |

## Actual test and build evidence (2026-12-16)

- The latest local `tools/verify.sh` run passed **64/64** dependency-free JVM
  tests, Android Kotlin type-checking, and source validation with zero
  validation errors or warnings. Compiler warnings remain for the deprecated
  `android.hardware.Camera` QR scanner API.
- Added tests cover complete WireGuard share-URI conversion, correct engine
  selection, and refusal of incomplete/unknown query options, alongside the
  existing parser, config-conversion, routing, DNS/packet, lifecycle, redaction
  and serialization tests.
- The v0.2.3 unsigned workflow passed on commit `14549295651f49d71c604af91da3b7fdd84d41ab`
  (run `52524310812`): the release variant assembled, the unsigned check passed,
  and an Actions artifact containing the APK, checksum and `ENGINE-SUPPORT.txt`
  was uploaded.
- The signed v0.2.3 draft workflow passed on commit `0ba68779a2dba0b215c52f2924af0498034b0032`
  (run `52623647754`): CI signed and verified the release APKs with one
  certificate, then attached the universal APK, checksum and support manifest
  to a draft release. Both runs are build/signature evidence only, not
  connection/device tests.
- No controlled-server, emulator, physical-device or VPN traffic integration
  test has been completed. See `TEST_RESULTS.md` and `LIMITATIONS.md`.
