# Protocol compatibility matrix

Legend for **Status**:

- **Implemented** — a real dialer/engine path exists in this repository and is unit-tested where testable. For WireGuard this is the pinned official AAR adapter, not a hand-written dialer; it has not been integration-tested.
- **Via libbox** — a real adapter + config generation exists, but the GPL-3.0 `libbox.aar` must be built from the pinned upstream commit and installed; not integration-tested here.
- **Config only** — configs are imported, validated, preserved and exported, but no engine can carry them in this build.
- **Not implemented** — no working path; blocker documented.

**Test results** column: `unit` = covered by the local JVM suite, `type-checked` = Kotlin sources compiled against Android 35 stubs, `none` = no test executed. No entry claims physical-device verification.

| Protocol | Required engine | Android compatibility | Supported config formats | Authentication | Status | Test results |
| --- | --- | --- | --- | --- | --- | --- |
| WireGuard | bundled `com.wireguard.android:tunnel:1.0.20250531` (or optional libbox) | Yes: `GoBackend.VpnService` is subclassed by `UnifiedVpnService`; AAR service removed from merged manifest | `[Interface]` wg.conf, `wireguard://` | Curve25519 private/public key, PSK | **Implemented (bundled AAR, handshake-gated)** — uses wg.conf Address/DNS/MTU/AllowedIPs; app-level network settings ignored; `CONNECTED` requires a peer handshake | parse, validation, selection unit; engine type-checked |
| AmneziaWG | `amneziawg-go` JNI or sing-box fork | Yes, needs NDK/GPL-3.0 core | `vpn://`, wg.conf with `Jc/Jmin/…` | keys + obfuscation params | Config only (params preserved and flagged) | parse unit |
| OpenVPN | libbox `openvpn` endpoint (`with_openvpn`) or openvpn3 (AGPL) | Yes via libbox | `.ovpn` (inline CA/cert/key preserved); raw sing-box JSON endpoint for connection | user/pass, TLS certificates, tls-auth | Via libbox (raw JSON only; `.ovpn` is config-only) | parse + redaction unit |
| IKEv2/IPsec | Android `Ikev2VpnProfile` (API 30+) / strongSwan | Platform API works but owns its own VPN | `ikev2://` (generic URI) | PSK / EAP / certificates | Not implemented (no `protocol/ikev2` in pinned v1.14.9) | selection unit (unsupported) |
| VLESS (TCP/TLS) | bundled Kotlin engine | Yes | `vless://` | UUID | **Implemented** | parse, selection, config unit; engine type-checked |
| VLESS + WebSocket/TLS | bundled Kotlin engine | Yes | `vless://…type=ws` | UUID | **Implemented** (WS client framing) | parse unit; engine type-checked |
| VLESS + REALITY / XTLS Vision / XHTTP / gRPC | Xray-core or libbox | Yes with uTLS/HTTP2 stacks | `vless://…security=reality&pbk=…`, `flow=…vision` | UUID + REALITY keys | Via libbox (bundled engine refuses with an explicit error) | warnings unit |
| VMess | libbox or Xray | Yes | `vmess://` base64 JSON | UUID + alterId | Via libbox | parse, selection, config unit |
| Trojan (TLS) | bundled Kotlin engine | Yes | `trojan://` | SHA-224 password | **Implemented** | parse unit; engine type-checked |
| Trojan over WebSocket | bundled Kotlin engine | Yes | `trojan://…type=ws` | SHA-224 password | **Implemented** | parse unit; engine type-checked |
| Shadowsocks (AEAD) | bundled Kotlin engine | Yes on API 23+ (AES-GCM); ChaCha20 needs API 28+ | `ss://` SIP002 / legacy | method + password | **Implemented** (AES-GCM, ChaCha20-Poly1305 on API 28+) | parse unit; engine type-checked |
| Shadowsocks 2022 | libbox | Yes | `ss://` with `2022-blake3-*` | identity PSKs | Via libbox (bundled engine refuses explicitly) | detection unit |
| SOCKS4 | bundled Kotlin engine | Yes | `socks4://` | optional user-id | **Implemented** | detection unit; engine type-checked |
| SOCKS5 | bundled Kotlin engine | Yes | `socks5://`, `socks://` | none / user+password | **Implemented** | parse/selection unit; engine type-checked |
| HTTP proxy (CONNECT) | bundled Kotlin engine | Yes | `http://` | optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| HTTPS proxy (TLS + CONNECT) | bundled Kotlin engine | Yes | `https://` | optional Basic proxy auth | **Implemented** | parse unit; engine type-checked |
| SSH tunnel | libbox | Yes | `ssh://` | user/password/key | Via libbox | detection unit |
| NaiveProxy | libbox (`with_naive_outbound`) | Yes, pinned upstream Android tags include it | `naive+https://` | user/password | Via libbox | detection + config unit |
| Hysteria / Hysteria2 | libbox | Yes (QUIC) | `hysteria://`, `hysteria2://`, `hy2://` | password / auth string | Via libbox | detection + config unit |
| TUIC | libbox | Yes (QUIC) | `tuic://` | UUID + password | Via libbox | detection unit |
| AnyTLS | libbox | Yes | `anytls://` | password | Via libbox | detection unit |
| MASQUE | sing-box testing branch | QUIC/HTTP3 | `masque://` | TLS | Not implemented in pinned release | detection + selection unit |
| WebSocket transport | bundled Kotlin engine / libbox | Yes | `type=ws` | as parent protocol | **Implemented** (RFC 6455 client) | engine type-checked |
| gRPC / HTTP2 / XHTTP / QUIC transports | libbox or Xray | Yes with native stacks | `type=grpc`, `type=xhttp` | as parent | Via libbox | validator warning unit |
| Tailscale | sing-box `tailscale` endpoint (`with_tailscale`) | Yes with NDK + upstream tags | raw sing-box JSON endpoint only | tailnet key | Via libbox (raw JSON only) | selection unit |
| OpenConnect | sing-box `openconnect` endpoint (`with_openconnect`) | Yes via libbox | `openconnect://`; raw sing-box JSON endpoint for connection | user/password + cert | Via libbox (raw JSON only) | detection + selection unit |
| Psiphon | psiphon-tunnel-core | Yes, own network stack | `psiphon://` | embedded sponsor config | Not implemented | detection + selection unit |
| Tor | sing-box `tor` outbound (external Tor executable) / tor-android | Requires a user-supplied Tor binary and bridges | `tor://`; raw sing-box JSON with `executable_path` | bridge lines | Via libbox (raw JSON + external binary only; no bundled Tor) | selection unit |
| DNS tunneling (dnstt/VayDNS/MasterDNS) | dedicated Go engine | Possible | `dnstt://` | tunnel key | Not implemented | detection + selection unit |
| sing-box JSON | libbox | Yes | raw JSON (`outbounds[].type`, endpoints) | as document | Via libbox (verbatim + merged tun inbound) | generation/merge unit |
| V2Ray/Xray JSON | Xray-core | Yes | raw JSON (`outbounds[].protocol`) | as document | Config only (preserved, not converted) | detection unit |
| Clash YAML | dedicated converter | Yes | `proxies:` YAML | as document | Config only (detected and preserved) | detection unit |

## Engine capability summary

| Engine | Bundled? | Protocols it can actually carry in this build |
| --- | --- | --- |
| Kotlin ProxyEngine | Yes | SOCKS4/5, HTTP/HTTPS CONNECT, Shadowsocks AEAD, Trojan, VLESS (TCP/WS/TLS), direct |
| sing-box / libbox | Optional AAR | VLESS, VMess, Trojan, Shadowsocks(+2022), SOCKS, HTTP, SSH, WireGuard, Hysteria/Hysteria2, TUIC, AnyTLS, Naive, sing-box JSON; OpenVPN/OpenConnect/Tailscale/Tor endpoints via raw JSON with upstream build tags |
| WireGuard tunnel AAR | Yes | WireGuard (`[Interface]` wg.conf / `wireguard://`); UDP-only, `wireguard-go` userspace backend |
| Xray-core, OpenVPN 3, platform IKEv2, Tailscale, OpenConnect, Psiphon, Tor, DNS tunnels | No | Registry entries document capability; none are selectable |

## Actual test results (2026-12-16)

- 41 dependency-free JVM unit tests pass (`tools/verify.sh`). They cover parsing, detection, validation, engine selection (including REALITY/XTLS gating, raw-document-only endpoints and the new bundled WireGuard selection), split tunnelling, DNS/route plans, IPv4/IPv6 packet checksums, DNS messages, lifecycle/reconnect/failure recovery, subscription diffs, redaction, serialization and sing-box config generation.
- All Android Kotlin sources type-check against `android-35` stubs with zero errors.
- CI compiles debug and release APKs with the real WireGuard AAR (v0.1.4 final runs `50136448392`, `50136435436`, `50136439940`; initial runs `50134348004`, `50134335925`, `50134344801` preceded the MediaStore primary-volume correction). Release `v0.1.4` contains the APKs, SHA-256 checksums and Documents diagnostic-log export. v0.1.3 runs were `49968525281`, `49968513431`, `49968528172` plus `49969368594`, `49969364663`, `49969407336`; earlier v0.1.2 runs were `49946325327`, `49946317371`, `49946359627`; v0.1.1 runs were `49941434677`, `49941429270`, `49941451416`; v0.1.0 runs were `49762420225`, `49762407909`, `49762554283`.
- **No** controlled-server integration test, **no** emulator test, **no** physical-device test and **no** APK installation test has been completed yet. See `TEST_RESULTS.md`.
