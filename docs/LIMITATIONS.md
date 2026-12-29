# Known limitations

## Functional

1. **The bundled engine is TCP + DNS only.** It terminates TCP flows and answers DNS from the virtual TUN resolver. Non-DNS UDP (QUIC/HTTP3, VoIP, games, NTP) is dropped and counted. No UDP relay, no full congestion control, no TCP retransmission logic (the kernel stack on the device retransmits).
2. **The bundled Kotlin engine has no REALITY, XTLS Vision, gRPC, XHTTP or QUIC transport.** Some mapped REALITY/Vision/gRPC/QUIC configurations target libbox, but the current branch's libbox source build and APK packaging with that AAR have not been verified; v0.1.4, v0.2.0 debug, and v0.2.1 universal APKs do not include libbox. The pinned sing-box v1.14.9 does not support XHTTP; Xray is not integrated.
3. **Shadowsocks 2022 is not implemented** in the bundled engine (identity-PSK handling); standard AEAD methods (`aes-128-gcm`, `aes-256-gcm`, `chacha20-ietf-poly1305` on API 28+) are.
4. **No libbox AAR is checked into this repository or included in the v0.2.1 universal release.** The dedicated AAR workflow and `tools/build-libbox.sh` are configured to source-build the pinned AAR; release and debug APK workflows omit this optional dependency. No successful current-branch AAR build is recorded. Until a build is verified and packaged, VMess, Hysteria/Hysteria2, TUIC, AnyTLS, SSH, NaiveProxy, converted OpenVPN profiles and sing-box JSON cannot be used from this branch's APK. The adapter is reflection-based; its generated runtime API and device behavior are unverified. **WireGuard is separate** and its AAR is bundled in v0.2.1 as well as v0.1.4 (see item 10).
5. **No separate dedicated engines** for IKEv2/IPsec, Psiphon, DNS tunnels, MASQUE or AmneziaWG. OpenVPN, OpenConnect, Tailscale and Tor exist as endpoints in sing-box `v1.14.9`, but this branch's libbox AAR build is not verified. OpenConnect/Tailscale/Tor require raw sing-box JSON; a limited set of inline-material `.ovpn` profiles is converted to an OpenVPN endpoint, while OpenVPN share URIs and unsupported/external-file profiles are refused. Tor additionally needs a user-supplied Tor executable. MASQUE and IKEv2 are absent from the pinned stable release.
6. **V2Ray/Xray and proxy-client config conversion are intentionally limited.** V2Ray/Xray JSON supports one supported outbound and a subset of transport/TLS fields; routing rules, multiple proxy outbounds, mKCP, XHTTP and unsupported features are rejected rather than silently dropped. Clash/Mihomo YAML imports common proxy entries as separate profiles (including a WireGuard-to-wg.conf conversion), but does not import proxy groups, routing rules, remote providers, YAML anchors, plugin modes, `ssr`, or unknown types. Local Shadowrocket/Surge/Loon `[Proxy]`/`[Proxies]` and Quantumult X `[server_local]` INI entries are converted to endpoint profiles only; ShadowsocksR is preserved for export but has no engine. Their groups/policies, rules, scripts, and remote resources are never executed or translated. These importers do not implement those iOS clients or guarantee runtime compatibility; warnings identify omitted semantics. Hiddify install/deep links are recognized only when they contain an HTTP(S) subscription URL; that URL is stored as a subscription and never fetched automatically.
7. **LAN bypass with IPv6 enabled** installs `::/0` without subtracting IPv6 ULA/link-local ranges. IPv4 LAN bypass uses exact CIDR subtraction.
8. **Packet loss** is not measurable from `VpnService` without an active probe stream; the dashboard shows dropped UDP packets instead.
9. **QR camera scanning** uses the deprecated `android.hardware.Camera` API; some Android 14+ devices may restrict it. Importing a QR image is supported as a fallback.
10. **WireGuard adapter specifics.** The bundled `com.wireguard.android:tunnel:1.0.20250531` AAR owns the TUN fd and UDP socket. v0.1.1 raised `NetworkOnMainThreadException` because `GoBackend` performs DNS resolution during `setState()`; v0.1.2 moved all backend work to a dedicated executor. v0.1.2 also reported `Connected` immediately after `wgTurnOn()` even without a peer handshake ("connects but no internet"); v0.1.3 gates `ENGINE_READY` on `Statistics` showing a non-zero handshake time and `totalTx() > 0`, and fails with `WireGuard handshake timed out` otherwise. It builds the interface from the wg.conf (`Address`, `DNS`, `MTU`, peer `AllowedIPs`), so app-level address, DNS, MTU and route/LAN-bypass settings are **ignored** for WireGuard connections; only per-app include/exclude split tunnelling is injected. The adapter suppresses the AAR's `stopSelf()` on disconnect by reflecting into a private static future; if a future AAR renames that field, disconnect may stop the coordinated service (the keep rules in `app/proguard-rules.pro` protect the current version). AmneziaWG obfuscation parameters are not supported by this AAR. This engine has **not** been integration-tested on a device or controlled server.

## Security (do not over-claim)

- **Kill switch is best effort.** It keeps the TUN up with no forwarding after an engine failure. Only Android's system setting "Block connections without VPN" (Always-on VPN) provides a hard guarantee.
- **DNS leak protection is partial.** Plaintext DNS from apps is intercepted and forwarded over DoH/DoT/plain TCP/UDP through a protected socket. The resolver endpoint itself is outside the tunnel by design. No claim of anonymity is made.
- **No IPv6 leak guarantee.** IPv6 is disabled by default; enabling it installs a default v6 route but was never leak-tested.
- **No traffic integrity verification.** There is no packet-capture test proving that traffic cannot escape the tunnel during network transitions, Doze or app restart.
- Logs are redacted heuristically. Users should still avoid pasting configurations into bug reports.
- **Diagnostic export is opt-in and persists.** The app keeps up to 500 redacted log lines in memory; Diagnostics can explicitly save them with connection state to the public Documents folder. The report does not add the raw profile, but log-secret redaction is best-effort; it may include the VPN server hostname/IP. Users should review it before sharing. It is not automatically uploaded or deleted; users should remove the file when finished.

## Platform / compatibility

- `minSdk 23`, `targetSdk 35`. ARM64/ARMv7/x86/x86_64 splits are configured in Gradle. The verified v0.1.4 WireGuard AAR supplies `libwg-go.so` for all four ABIs; the current branch's libbox build and ABI packaging are not verified.
- Android 14+ foreground-service `specialUse` type is declared; Play Store review may require justification.
- `QUERY_ALL_PACKAGES` is declared for split tunnelling; store distribution may require a different approach.
- Boot-time connection requires the user to enable it and depends on OEM background restrictions.
- Battery optimisation, Doze and OEM task killers can still stop the service.

## Release / CI

- Earlier GitHub Actions runs encountered an account-wide artifact-storage quota and used GitHub Release assets as a fallback. The v0.2.1 PR, debug, and universal release workflows passed (runs `50447587464`, `50447582026`, and `50447587923`).
- The v0.1.4 release APKs and v0.2.1 universal release APK are **unsigned** for maintainer signing; follow `INSTALL.md`. The v0.2.0 debug APKs are signed with AGP's debug key and installable as-is.

## Verification gap (highest priority)

No integration test against a controlled VPN/proxy server, no emulator test and no
physical-device test has been performed. A successful `assembleDebug` or a green
unit suite does **not** establish that the tunnel carries traffic. This is the
first item on the roadmap in `PLAN.md`.
