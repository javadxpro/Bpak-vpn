# Known limitations

## Functional

1. **The bundled Kotlin engine is TCP + DNS only.** It terminates TCP flows and answers DNS from the virtual TUN resolver. Non-DNS UDP (QUIC/HTTP3, VoIP, games, NTP) is dropped and counted. No UDP relay, no full congestion control, no TCP retransmission logic (the kernel stack on the device retransmits).
2. **The Kotlin engine has no REALITY, XTLS Vision, gRPC, XHTTP or QUIC transport.** Config conversion exists for some advanced VLESS/V2Ray transports, but the v0.2.2 release and v0.2.3 build omit libbox. These remain config-only. The pinned sing-box v1.14.9 does not support XHTTP; Xray is not integrated.
3. **Shadowsocks 2022 is not implemented** in the bundled engine (identity-PSK handling); standard AEAD methods (`aes-128-gcm`, `aes-256-gcm`, `chacha20-ietf-poly1305` on API 28+) are. The 2022 profile remains config-only because libbox is omitted.
4. **No verified libbox AAR/runtime is included in the current APK.** The pinned source-build path and reflection adapter exist, but neither the generated AAR nor Android TUN/service hand-off has passed runtime/device integration. VMess, Hysteria/Hysteria2, TUIC, AnyTLS, SSH, NaiveProxy, converted OpenVPN profiles, and sing-box JSON cannot connect in v0.2.2/v0.2.3. The build intentionally omits the adapter rather than treating compilation as proof of a working engine. **WireGuard is separate** and the pinned WireGuard AAR is included.
5. **No separate dedicated engines** for IKEv2/IPsec, Psiphon, DNS tunnels, MASQUE, AmneziaWG, Xray, OpenVPN 3 or Tor. Some OpenVPN/OpenConnect/Tailscale/Tor configuration can be represented in sing-box source, but no verified libbox runtime is bundled. OpenConnect/Tailscale require raw sing-box JSON; a limited set of inline-material `.ovpn` profiles converts to config only. Tor additionally needs an external executable. MASQUE and IKEv2 are absent from the pinned stable sing-box release.
6. **V2Ray/Xray and proxy-client config conversion are intentionally limited.** V2Ray/Xray JSON supports one supported outbound and a subset of transport/TLS fields; routing rules, multiple proxy outbounds, mKCP, XHTTP and unsupported features are rejected rather than silently dropped. Clash/Mihomo YAML imports common proxy entries as separate profiles (including a WireGuard-to-wg.conf conversion), but does not import proxy groups, routing rules, remote providers, YAML anchors, plugin modes, `ssr`, or unknown types. Local Shadowrocket/Surge/Loon `[Proxy]`/`[Proxies]` and Quantumult X `[server_local]` INI entries are converted to endpoint profiles only; ShadowsocksR is preserved for export but has no engine. Their groups/policies, rules, scripts, and remote resources are never executed or translated. These importers do not implement those iOS clients or guarantee runtime compatibility; warnings identify omitted semantics. Hiddify install/deep links are recognized only when they contain an HTTP(S) subscription URL; that URL is stored as a subscription and never fetched automatically.
7. **LAN bypass with IPv6 enabled** installs `::/0` without subtracting IPv6 ULA/link-local ranges. IPv4 LAN bypass uses exact CIDR subtraction.
8. **Packet loss** is not measurable from `VpnService` without an active probe stream; the dashboard shows dropped UDP packets instead.
9. **QR camera scanning** uses the deprecated `android.hardware.Camera` API; some Android 14+ devices may restrict it. Importing a QR image is supported as a fallback.
10. **WireGuard adapter specifics.** The bundled `com.wireguard.android:tunnel:1.0.20250531` AAR owns the TUN fd and UDP socket. v0.2.2 accepts full `.conf` files; v0.2.3 source adds a conservative `wireguard://` subset with valid keys, interface Address, AllowedIPs and an endpoint. Unknown query options are rejected, not discarded. v0.1.1 raised `NetworkOnMainThreadException` because `GoBackend` performs DNS resolution during `setState()`; v0.1.2 moved backend work to a dedicated executor. v0.1.3 gates `ENGINE_READY` on `Statistics` showing a non-zero handshake time and `totalTx() > 0`, and fails with `WireGuard handshake timed out` otherwise. App-level address, DNS, MTU and route/LAN-bypass settings are **ignored** for WireGuard connections; only per-app include/exclude split tunnelling is injected. The adapter suppresses the AAR's `stopSelf()` on disconnect by reflecting into a private static future; if a future AAR renames that field, disconnect may stop the coordinated service. AmneziaWG obfuscation parameters are not supported by this AAR. This engine has **not** been integration-tested on a device or controlled server.

## Security (do not over-claim)

- **Kill switch is best effort.** It keeps the TUN up with no forwarding after an engine failure. Only Android's system setting "Block connections without VPN" (Always-on VPN) provides a hard guarantee.
- **DNS leak protection is partial.** Plaintext DNS from apps is intercepted and forwarded over DoH/DoT/plain TCP/UDP through a protected socket. The resolver endpoint itself is outside the tunnel by design. No claim of anonymity is made.
- **No IPv6 leak guarantee.** IPv6 is disabled by default; enabling it installs a default v6 route but was never leak-tested.
- **No traffic integrity verification.** There is no packet-capture test proving that traffic cannot escape the tunnel during network transitions, Doze or app restart.
- Logs are redacted heuristically. Users should still avoid pasting configurations into bug reports.
- **Diagnostic export is opt-in and persists.** The app keeps up to 500 redacted log lines in memory; Diagnostics can explicitly save them with connection state to the public Documents folder. The report does not add the raw profile, but log-secret redaction is best-effort; it may include the VPN server hostname/IP. Users should review it before sharing. It is not automatically uploaded or deleted; users should remove the file when finished.

## Platform / compatibility

- `minSdk 23`, `targetSdk 35`. ARM64/ARMv7/x86/x86_64 splits are configured in Gradle. The pinned WireGuard AAR supplies `libwg-go.so` for all four ABIs. The v0.2.3 build workflow intentionally omits libbox.
- Android 14+ foreground-service `specialUse` type is declared; Play Store review may require justification.
- `QUERY_ALL_PACKAGES` is declared for split tunnelling; store distribution may require a different approach.
- Boot-time connection requires the user to enable it and depends on OEM background restrictions.
- Battery optimisation, Doze and OEM task killers can still stop the service.

## Release / CI

- Earlier GitHub Actions runs encountered an account-wide artifact-storage quota. The v0.2.2 unsigned APK build passed and was published (`52518919623`). For v0.2.3, CI verified both the unsigned artifact (`52524310812`) and the signed universal APK (`52623647754`); the signed APK is attached to a draft release, not published. Neither version includes libbox.
- The v0.2.2 universal release APK is **unsigned** for maintainer signing; follow `INSTALL.md`. The v0.2.0 debug APKs use AGP's debug key and install as a separate `.debug` package.

## Verification gap (highest priority)

No integration test against a controlled VPN/proxy server, no emulator test and no
physical-device test has been performed. A successful `assembleDebug` or a green
unit suite does **not** establish that the tunnel carries traffic. This is the
first item on the roadmap in `PLAN.md`.
