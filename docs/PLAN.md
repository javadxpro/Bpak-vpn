# Implementation plan and milestone status

| Phase | Milestone | Status | Evidence |
| --- | --- | --- | --- |
| 1 | Repository inspection & upstream research | Done | `AUDIT.md`, `RESEARCH.md` |
| 1 | Protocol compatibility matrix | Done | `PROTOCOL_MATRIX.md` |
| 2 | Architecture & dependency selection | Done | `ARCHITECTURE.md`, `DEPENDENCIES.md`, `gradle/DEPENDENCY_PINS.md` |
| 3 | Gradle project, `:core` module, single `VpnService` | Done | `build.gradle.kts`, `UnifiedVpnService.kt` |
| 3 | TUN builder, routing, DNS, split tunnelling, MTU, IPv6 | Done | `RoutePlanner.kt`, `UnifiedVpnService.buildTun()` |
| 3 | Connection state machine, timeouts, reconnect, crash recovery | Done | `ConnectionStateMachine.kt`, 4 unit tests |
| 4 | Primary engine: Kotlin TUN relay + TCP state machine | Done | `ProxyEngine.kt`, `Packet.kt` |
| 4 | Primary engine dialers: SOCKS4/5, HTTP(S) CONNECT, SS AEAD, Trojan, VLESS (TCP/WS/TLS) | Done | `engine/dial/Dialers.kt` |
| 4 | DNS forwarding (DoH/DoT/UDP/TCP) | Done | `DnsResolver.kt` |
| 5 | libbox engine adapter + sing-box config builder | Config conversion and reflection adapter remain in source; optional AAR/TUN hand-off is not runtime-verified and is intentionally excluded from v0.2.3 | `LibboxEngine.kt`, `SingBoxConfig.kt`, `tools/build-libbox.sh` |
| 5 | Dedicated WireGuard/Xray/IKEv2/Psiphon/DNS-tunnel engines; OpenVPN/OpenConnect/Tailscale/Tor libbox endpoints | **Partially done** — WireGuard tunnel engine is bundled and now accepts `.conf` plus a validated share-URI subset; other dedicated engines are skipped pending a verified Android runtime | `WireGuardEngine.kt`, `WireGuardShareUri.kt`, `PROTOCOL_MATRIX.md`, `LIMITATIONS.md` |
| 6 | Unified configuration management (file/clipboard/QR/URL/subscription/manual, groups, edit, duplicate, export, history) | Done | `ConfigParser.kt`, `Repository.kt`, `Screens.kt`, `QrScannerActivity.kt` |
| 7 | Split tunnelling + network controls | Done | `AppRoutingScreen`, `RoutePlanner`, service builder |
| 8 | Monitoring, diagnostics, 13 screens, live log and Documents export | Done in v0.1.4 (user-initiated, redacted report; Android 10+ MediaStore, older versions SAF) | `Screens2.kt`, `MainActivity.kt`, `Widgets.kt` |
| 8 | Security: Keystore vault, redaction, no telemetry, no backups | Done; exported diagnostics are explicit, do not add the raw profile, use best-effort secret redaction, and may include server hostname/IP | `SecureStore.kt`, `Redaction.kt`, manifest |
| 9 | Automated unit tests | 64 passing in latest local verification | `VerifyMain.kt`, `TEST_RESULTS.md` |
| 9 | Instrumented / controlled-server integration tests | **Not done** | highest priority next milestone |
| 10 | GitHub Actions PR / debug / release | v0.2.3 PR validation, debug, unsigned universal APK and signed draft workflows passed (runs `52623656195`, `52623647624`, `52623647790`, `52623647754`). | `.github/workflows/`, `.github/actions/build-libbox/` |
| 10 | Release APK, SHA-256, release notes, GitHub Release | v0.2.2 universal release APK remains published unsigned. A signed v0.2.3 universal APK and checksums are attached to a **draft**, not published, release. Both versions omit optional libbox; no physical-device verification. | `release.yml`, `build-signed-draft-v0.2.3.yml`, release `v0.2.2` |

## Next milestones (in priority order)

1. **Integration harness**: run a controlled SOCKS5/HTTP/Shadowsocks/Trojan/VLESS server and an Android emulator, assert that HTTP traffic traverses the TUN, verify DNS answers and record real throughput. Mark protocols `integration-tested` only after this.
2. **Physical-device matrix**: ARM64 + ARMv7, API 23/29/35, Wi-Fi→mobile migration, Doze, always-on VPN, boot restore, process termination, VPN permission lifecycle.
3. **Keep libbox out of release builds until runtime integration is proven**: build the pinned AAR for research, validate generated API/native loading and TUN hand-off on an emulator/device, then test selected protocols against controlled servers before changing the support matrix.
4. **UDP relay** for the bundled engine (SOCKS5 UDP ASSOCIATE + protocol-specific UDP) to support QUIC.
5. **Dedicated engines** for the remaining families, each behind `VpnEngine` with its own capability declaration.
6. **Security testing**: packet capture for DNS/IPv6/kill-switch leak claims, certificate validation tests, redaction fuzzing.
7. **Performance**: flow-table limits, thread-pool tuning, buffer reuse, battery measurement.
