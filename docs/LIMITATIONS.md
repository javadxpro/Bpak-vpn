# Known limitations

## Functional

1. **The bundled engine is TCP + DNS only.** It terminates TCP flows and answers DNS from the virtual TUN resolver. Non-DNS UDP (QUIC/HTTP3, VoIP, games, NTP) is dropped and counted. No UDP relay, no full congestion control, no TCP retransmission logic (the kernel stack on the device retransmits).
2. **No REALITY, XTLS Vision, gRPC, XHTTP or QUIC in the bundled engine.** Those profiles are refused with an explicit diagnostic rather than silently misconnected; they require libbox or Xray.
3. **Shadowsocks 2022 is not implemented** in the bundled engine (identity-PSK handling); standard AEAD methods (`aes-128-gcm`, `aes-256-gcm`, `chacha20-ietf-poly1305` on API 28+) are.
4. **libbox.aar is not bundled.** Build it from the pinned upstream commit (`tools/build-libbox.sh` / CI workflow). Until then, VMess, Hysteria/Hysteria2, TUIC, AnyTLS, SSH, NaiveProxy, OpenVPN endpoints and sing-box JSON cannot be connected. The adapter is reflection-based and has not been integration-tested. **WireGuard no longer depends on libbox**: the official AAR is bundled (see item 10).
5. **No separate dedicated engines** for IKEv2/IPsec, Psiphon, DNS tunnels, MASQUE or AmneziaWG; configs are imported/preserved for some of these, but no connection is possible. OpenVPN, OpenConnect, Tailscale and Tor exist as **endpoints inside sing-box `v1.14.9`**, but only through a raw sing-box JSON document in the optional libbox AAR; there is no share-URI converter. Tor additionally requires an external Tor executable supplied by the user. MASQUE and IKEv2 are absent from the pinned stable release.
6. **V2Ray/Xray JSON and Clash YAML** are detected and preserved but not converted to a usable configuration.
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

- `minSdk 23`, `targetSdk 35`. ARM64/ARMv7/x86/x86_64 splits are produced by Gradle. The bundled WireGuard AAR supplies `libwg-go.so` for all four ABIs; optional native engines (e.g. libbox) still require matching ABI libraries.
- Android 14+ foreground-service `specialUse` type is declared; Play Store review may require justification.
- `QUERY_ALL_PACKAGES` is declared for split tunnelling; store distribution may require a different approach.
- Boot-time connection requires the user to enable it and depends on OEM background restrictions.
- Battery optimisation, Doze and OEM task killers can still stop the service.

## Release / CI

- GitHub Actions artifact upload is currently blocked by an account-wide storage quota; APKs are published as GitHub Release assets instead.
- Release APKs in `v0.1.4` (and `v0.1.3` / `v0.1.2` / `v0.1.1` / `v0.1.0`) are **unsigned** because `SIGNING_*` GitHub Secrets were not configured. Sign them locally (see `INSTALL.md`) or configure the secrets. Debug APKs are signed with AGP's debug key and are installable.

## Verification gap (highest priority)

No integration test against a controlled VPN/proxy server, no emulator test and no
physical-device test has been performed. A successful `assembleDebug` or a green
unit suite does **not** establish that the tunnel carries traffic. This is the
first item on the roadmap in `PLAN.md`.
