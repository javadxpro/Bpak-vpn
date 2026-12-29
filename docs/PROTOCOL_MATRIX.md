# Protocol compatibility matrix

Status reflects the source and build evidence available on 2026-12-16. The
v0.2.1 universal release-variant APK is CI-built and unsigned for maintainer
signing; it includes the WireGuard AAR and omits optional libbox. It has not been
validated on physical hardware. The v0.2.0 debug prerelease is also available.

## Status legend

- **Implemented** — a connection path exists in this repository and its relevant
  pure-JVM logic is unit-tested where testable. It is not a claim of a successful
  real-server or device connection.
- **Via libbox (build unverified)** — parsing/config generation and engine
  selection exist for the stated scope; this branch configures CI and a local
  script to build the GPL-3.0 AAR from pinned source, but no successful current-
  branch AAR/APK build is recorded. It is not yet available in a verified APK,
  and the Android runtime integration has not been tested.
- **Config only** — imported, validated, preserved and exported, but there is no
  connection path for it in the verified release/build.
- **Not implemented** — there is no usable connection path; see the blocker.

The **Test results** column describes local parsing/conversion/selection tests
or Android type-checking. No row claims integration testing on a device.

| Protocol | Required engine | Supported config formats / limitations | Authentication | Status | Test results |
| --- | --- | --- | --- | --- | --- |
| WireGuard | Pinned `com.wireguard.android:tunnel:1.0.20250531` AAR | `[Interface]`/`[Peer]` `.conf`; `wireguard://` links parse but are not accepted by the engine selector | Curve25519 keys, optional PSK | **Implemented in v0.2.1 universal release and v0.2.0 debug APKs** (CI-built with the pinned AAR, handshake-gated status); no device test. Uses wg.conf Address/DNS/MTU/AllowedIPs; app-level network settings are ignored. | parse, validation, selection unit; Kotlin adapter type-checked; no device/peer test |
| AmneziaWG | Dedicated `amneziawg-go` JNI or compatible core | `vpn://`; wg.conf with `Jc`/`Jmin`/etc. is preserved but not mapped to an engine | WireGuard keys plus obfuscation parameters | Config only | parse unit |
| OpenVPN | sing-box `openvpn-client` endpoint in libbox (`with_openvpn`) | Limited `.ovpn` conversion when remotes and supported inline materials are present; external file references and unsupported directives are rejected. Raw sing-box JSON endpoint is also accepted. OpenVPN share URIs are not self-contained. | user/password and supported inline CA/cert/key/tls-auth/tls-crypt material | **Via libbox (build unverified)**; not raw-JSON-only, but `.ovpn` support is a deliberately limited subset | parser, conversion, multiple remotes, inline TLS-auth and refusal cases unit-tested |
| IKEv2/IPsec | Android `Ikev2VpnProfile` (API 30+) or strongSwan | `ikev2://` is detected; no adapter | PSK / EAP / certificates | Not implemented; platform-managed VPN conflicts with the single-`VpnService` design | selection unit (unsupported) |
| VLESS (TCP/TLS) | Bundled Kotlin engine; optional libbox converter | `vless://` | UUID | **Implemented** by Kotlin TCP engine for its supported subset | parse, selection, config unit; engine type-checked |
| VLESS + WebSocket/TLS | Bundled Kotlin engine; optional libbox converter | `vless://…type=ws`; Kotlin WS path has supported framing/header subset | UUID | **Implemented** by Kotlin engine for its supported subset | parse unit; engine type-checked |
| VLESS + REALITY / XTLS Vision / gRPC | libbox (gRPC requires the project build's added `with_grpc` tag); Xray is not integrated | Share URI or supported single-outbound V2Ray JSON; actual gRPC AAR/runtime remains unverified | UUID, REALITY public key/short ID, optional flow | **Via libbox (build unverified)** for mapped fields/transports; no connection has been verified | REALITY/Vision conversion and engine-gating tests; no gRPC integration test |
| VLESS + XHTTP | Xray-core (not integrated) | `type=xhttp` is recognized but refused; pinned sing-box v1.14.9 does not provide this transport | UUID | **Not implemented** in this build | Selector contains an explicit refusal; no dedicated XHTTP test in the current suite |
| VMess | libbox | `vmess://` base64 JSON; generated outbound is limited to parsed fields | UUID + alterId | **Via libbox (build unverified)** | parse, selection and config tests |
| Trojan (TLS) | Bundled Kotlin engine | `trojan://` | Password | **Implemented** for the bundled TCP/TLS subset | parse unit; engine type-checked |
| Trojan over WebSocket | Bundled Kotlin engine | `trojan://…type=ws` | Password | **Implemented** for the bundled WS subset | parse unit; engine type-checked |
| Shadowsocks (AEAD) | Bundled Kotlin engine | SIP002 `ss://` / supported legacy form; AES-GCM and API-28+ ChaCha20-Poly1305 | Method + password | **Implemented** for supported AEAD methods | parse unit; engine type-checked |
| Shadowsocks 2022 | libbox | `ss://` with `2022-blake3-*`; not supported by Kotlin engine | Identity PSKs | **Via libbox (build unverified)** | detection unit; no runtime test |
| ShadowsocksR | None in this build | `ssr://` URI and Shadowrocket `[Proxy]` entries are parsed and round-trip preserved; protocol/cipher/obfs parameters are retained | Password + protocol-specific parameters | **Config only; connection is refused because no SSR engine is registered** | URI parsing, subscription import, INI conversion, round-trip, and unsupported selection unit-tested |
| SOCKS4 | Bundled Kotlin engine | `socks4://` | Optional user ID | **Implemented** | detection and config unit; engine type-checked |
| SOCKS5 | Bundled Kotlin engine | `socks5://`, `socks://` | None or user/password | **Implemented** | parse/selection unit; engine type-checked |
| HTTP proxy (CONNECT) | Bundled Kotlin engine | `http://` | Optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| HTTPS proxy (TLS + CONNECT) | Bundled Kotlin engine | `https://` | Optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| SSH tunnel | libbox | `ssh://`; supported URI fields are converted; key handling is not integration-tested | User/password/key | **Via libbox (build unverified)** | detection unit; no runtime test |
| NaiveProxy | libbox (`with_naive_outbound`) | `naive+https://` / supported `naive+http://` URI fields | User/password | **Via libbox (build unverified)** | detection + config unit |
| Hysteria / Hysteria2 | libbox (`with_quic`) | `hysteria://`, `hysteria2://`, `hy2://`; mapped auth, TLS, bandwidth and supported Hysteria2 options | Password / auth string | **Via libbox (build unverified)** | detection + config unit |
| TUIC | libbox (`with_quic`) | `tuic://` | UUID + password | **Via libbox (build unverified)** | detection unit |
| AnyTLS | libbox | `anytls://` | Password | **Via libbox (build unverified)** | detection + config unit |
| MASQUE | sing-box testing branch; not pinned stable v1.14.9 | `masque://` detected; no converter/engine | TLS | Not implemented in pinned release | detection + selection unit |
| WebSocket transport | Bundled Kotlin engine / libbox | `type=ws`; Kotlin implementation is limited to supported parent protocols | As parent protocol | **Implemented** for supported Kotlin protocols | engine type-checked |
| gRPC / HTTP/2 / HTTPUpgrade / QUIC transports | libbox; gRPC needs project-specific `with_grpc` in addition to upstream Android shared tags | Supported converter mappings where present; XHTTP is deliberately excluded | As parent protocol | **Via libbox (build unverified)**; actual AAR build and runtime remain unverified | Converter/validator code is locally type-checked; no dedicated transport unit or integration tests |
| Tailscale | sing-box `tailscale` endpoint (`with_tailscale`) | Raw sing-box JSON endpoint only; not a `tailscale://` share-URI converter | Tailnet key | **Via libbox (build unverified; raw JSON only)** | selection unit; no runtime test |
| OpenConnect | sing-box `openconnect` endpoint (`with_openconnect`) | Raw sing-box JSON only; import/share URI is not converted to an endpoint | User/password + certificate | **Via libbox (build unverified; raw JSON only)** | detection + selection unit |
| Psiphon | Dedicated `psiphon-tunnel-core` | `psiphon://` detected; no engine | Sponsor configuration | Not implemented | detection + selection unit |
| Tor | sing-box Tor outbound plus a user-supplied Tor executable | Raw sing-box JSON with `executable_path`; no bundled Tor binary | Bridge lines | **Via libbox (build unverified; raw JSON + external binary only)** | selection unit; no runtime test |
| DNS tunneling (dnstt/VayDNS/MasterDNS) | Dedicated Go engine | URI formats may be detected; no engine | Tunnel key | Not implemented | detection + selection unit |
| sing-box JSON | libbox | Raw JSON, including supported outbounds/endpoints; app merges the TUN inbound and related options | As document | **Via libbox (build unverified)** | generation/merge unit |
| V2Ray/Xray JSON | Limited single-outbound converter to libbox | A subset of single-outbound VLESS/VMess/Trojan/Shadowsocks/SOCKS/HTTP and supported TCP/WS/gRPC/HTTP/HTTPUpgrade/QUIC settings; multi-outbound routing and unsupported transports/settings are rejected, not silently dropped | As document | **Via libbox (limited converter; build unverified)** | VLESS REALITY/Vision and WS conversion tested; routing/mKCP rejection tested |
| Clash/Mihomo/Stash-compatible YAML | Bundled Kotlin engine for supported TCP/WS nodes; libbox for its supported transports when present | Safe, dependency-free parser imports common `vless`, `vmess`, `trojan`, `ss`, `socks5`, `http`, `hysteria`, `hysteria2`, `tuic`, `anytls`, `naive`, `ssh`, and `wireguard` proxy entries as individual profiles. WireGuard entries are converted to `.conf`. This is a shared YAML subset, not a full Stash runtime/parser. Proxy groups/rules, remote providers, YAML anchors, plugin modes, `ssr`, and unknown types are not translated; warnings are surfaced. | **Implemented for supported proxy-entry subset**; each profile still needs an available engine. libbox-only nodes remain unavailable in APKs that omit the AAR. | YAML block/inline parsing, WS/TLS mapping, import/export round-trip, unsupported-type warning, WireGuard conversion and engine selection unit-tested |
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

| Engine | In verified v0.1.4 release? | Intended connection scope (conditional on configured libbox build) |
| --- | --- | --- |
| Kotlin ProxyEngine | Yes | SOCKS4/5, HTTP/HTTPS CONNECT, Shadowsocks AEAD, Trojan, VLESS (TCP/WS/TLS), direct; TCP + DNS only |
| sing-box / libbox | **No**; CI/source-build integration is configured in this branch but not verified | Parsed/generated subset of VLESS, VMess, Trojan, Shadowsocks(+2022), SOCKS, HTTP, SSH, Hysteria/Hysteria2, TUIC, AnyTLS, Naive and V2Ray JSON; OpenVPN `.ovpn` subset and OpenConnect/Tailscale/Tor endpoints as described above |
| WireGuard tunnel AAR | Yes, in v0.1.4 | WireGuard `.conf` through `GoBackend`; share URI is not selectable; UDP-only userspace backend |
| Separate Xray-core, OpenVPN 3, platform IKEv2, AmneziaWG, Psiphon, Tor binary, DNS-tunnel clients | No | Dedicated adapters are not integrated; some endpoint support is conditional on libbox as above |

## Actual test and build evidence (2026-12-16)

- The latest local `tools/verify.sh` run passed **62/62** dependency-free JVM
  tests, Android Kotlin type-checking, and source validation with zero errors or
  warnings. The only compiler warnings observed were deprecations for
  `android.hardware.Camera`.
- The tests cover parsing/detection, Clash/Mihomo/Stash-compatible block and
  inline YAML entries, Proxy INI and Quantumult X imports, ShadowsocksR
  config-only round-tripping and engine refusal, routing/provider-loss warnings,
  WireGuard YAML conversion, OpenVPN multiple
  remotes and inline TLS material, supported OpenVPN/V2Ray/Hysteria/Naive
  conversion, unsupported-feature rejection, engine selection, subscriptions,
  routing, DNS/packet codecs, connection state, redaction and serialization.
- The verified v0.1.4 CI runs built APKs with the real WireGuard AAR. No CI run
  has yet validated this branch's new libbox AAR build or APK packaging. The
  build script adds `with_grpc` because the pinned upstream source gates gRPC
  behind that tag; no actual AAR has been produced in this workspace.
- No controlled-server integration test, emulator test, physical-device test,
  or current-branch APK installation test has been completed. See
  `TEST_RESULTS.md` and `LIMITATIONS.md`.
