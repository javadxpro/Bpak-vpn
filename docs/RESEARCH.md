# Phase 1 — Upstream research and licensing

Research was performed against the upstream GitHub repositories (README, build
files, option/protocol source trees and license metadata) on 2026-12-16.
Statements below are about the upstream projects, not claims about this app.

| Project | License (SPDX from GitHub API) | Architecture / build | Android VpnService compatibility | Reuse decision |
| --- | --- | --- | --- | --- |
| [SagerNet/sing-box](https://github.com/SagerNet/sing-box) | `NOASSERTION` in API; repository `LICENSE` is GPL-3.0 | Go core; `experimental/libbox` is the gomobile binding; SFA client consumes `libs/libbox.aar` built with `gomobile bind -javapkg=io.nekohasekai -libname=box` | **Yes.** `PlatformInterface.OpenTun(TunOptions)` returns a TUN fd owned by the app's `VpnService`; `Libbox.checkConfig`, `Libbox.newCommandServer`, `CommandServer.startOrReloadService` are the entry points | Optional engine, reflection adapter; AAR built from pinned `v1.14.9` by `tools/build-libbox.sh` |
| [WireGuard/wireguard-android](https://github.com/WireGuard/wireguard-android) | Apache-2.0 | Kotlin/Java app; `com.wireguard.android:tunnel` AAR on Maven Central (`1.0.20250531` pinned, later tags available); userspace `wireguard-go` backend | Yes: `GoBackend.VpnService` is a public non-final `VpnService` subclass | Initially deferred; **integrated in v0.1.1** by extending that public class from `UnifiedVpnService` and removing the AAR service from the merged manifest (see follow-up below) |
| [OpenVPN/openvpn3](https://github.com/OpenVPN/openvpn3) | `NOASSERTION` (OpenVPN 3 Core is AGPL-3.0 with commercial licensing) | C++ class library, `client/ovpncli.hpp`; needs NDK/C++ build and a TUN adapter | Technically possible; AGPL-3.0 obligations and substantial native build | Not integrated; blocker documented |
| [XTLS/Xray-core](https://github.com/XTLS/Xray-core) | MPL-2.0 | Go core; Android clients use gomobile/`libv2ray` style bindings or process execution | Possible via gomobile, but no verified pinned Android artifact | Not integrated; capability registry entry only |
| [amnezia-vpn/amneziawg-android](https://github.com/amnezia-vpn/amneziawg-android) | Apache-2.0 (app); `amneziawg-go` is GPL-3.0 | Fork of wireguard-android with `awg-go` JNI | Yes, via own VpnService | Not integrated; AmneziaWG configs are imported and preserved |
| [CluvexStudio/ZedSecure](https://github.com/CluvexStudio/ZedSecure) | AGPL-3.0 | Multi-engine: Xray, sing-box, Psiphon, Tor, DNS tunnels, OpenConnect, platform IKEv2, SSH; cores built in a separate pinned `ZedSecure-Cores` repo | Yes | Architecture reference only; AGPL-3.0 code not copied |
| [Leadaxe/LxBox](https://github.com/Leadaxe/LxBox) | GPL-3.0 | Flutter client on `sing-box-lx` fork (adds AmneziaWG 2.0, MASQUE, Tailscale endpoint, XHTTP) | Yes | Architecture reference only; no code copied |
| [hiddify/hiddify-app](https://github.com/hiddify/hiddify-app) | GPL-3.0 | Flutter + `hiddify-core` (`libcore` gomobile AAR built with `gomobile bind` from a sing-box fork) | Yes | Build-script reference (`Makefile` gomobile invocation); no code copied |

## VpnService compatibility findings

- Android allows **one** active VPN connection. Starting a second `VpnService` revokes the first. Every engine must therefore consume the TUN fd created by a single service. The WireGuard AAR is the one exception to "engine receives an fd": its backend establishes the TUN through the same service's `Builder`, so the fd stays inside the AAR. See `ARCHITECTURE.md` ADR-1.
- `VpnService.Builder` provides `addAddress`, `addRoute`, `addDnsServer`, `addAllowedApplication`, `addDisallowedApplication`, `setMtu`, `setMetered`. There is **no exclude-route API**: LAN bypass must be implemented by subtracting CIDRs from `0.0.0.0/0` (implemented and unit-tested in `RoutePlanner.routesExcluding`).
- Outbound sockets must be `VpnService.protect()`-ed, otherwise the app's own proxy traffic re-enters the TUN and loops.
- Android has no public API for a hard kill switch; the system setting "Block connections without VPN" (Always-on VPN) is the only robust mechanism. Our best-effort variant keeps the TUN up but stops forwarding.
- `Ikev2VpnProfile`/`VpnManager` (API 30+) is a *platform-managed* VPN profile, not a `VpnService` fd, so it cannot be combined with our unified TUN service.
- Android 14+ requires a foreground-service type for long-running VPN services; `specialUse` with the declared subtype is used.

## Dedicated-engine investigation for the remaining families

The pinned stable tag `v1.14.9` (commit `45705f2fd5aaece9b64ee55802b5ec04e658c6a0`)
was inspected through the GitHub tree/contents API. Its `protocol/` and `option/`
trees contain `openvpn`, `openconnect`, `tailscale`, `tor`, `naive`, `anytls`,
`hysteria`, `hysteria2`, `tuic`, `wireguard`, `ssh`, `shadowsocks`, `vless`,
`vmess` and `trojan`. It does **not** contain `masque` or `ikev2` (those exist
only on the upstream `testing` branch). The official Android libbox build uses
`cmd/internal/build_libbox/main.go`, whose `sharedTags` are:

```
with_gvisor,with_quic,with_wireguard,with_utls,with_naive_outbound,with_clash_api,
with_usbip,with_openvpn,with_openconnect,badlinkname,tfogo_checklinkname0,
with_tailscale,ts_omit_logtail,ts_omit_ssh,ts_omit_drive,ts_omit_taildrop,
ts_omit_webclient,ts_omit_doctor,ts_omit_capture,ts_omit_kube,ts_omit_aws,
ts_omit_synology,ts_omit_bird
```

The upstream Android `sharedTags` list above omits `with_grpc`, while the pinned `transport/v2ray/grpc.go` source is guarded by that build tag. This repository's `tools/build-libbox.sh` therefore adds project-specific `with_grpc` to the upstream list. The script and CI wiring are configured, but an AAR build using these tags has not yet been verified.

`go.mod` at that tag requires Go `1.26.0` and `github.com/sagernet/gomobile v0.1.12`.

| Family | Viable engine | Android feasibility | Status / blocker in this build |
| --- | --- | --- | --- |
| IKEv2/IPsec | Android `Ikev2VpnProfile` (API 30+) or strongSwan | Platform API works but owns a platform-managed VPN; strongSwan needs NDK | Not implemented. No `protocol/ikev2` in `v1.14.9`; platform API conflicts with the single `VpnService`. |
| Tailscale | sing-box `tailscale` endpoint (`with_tailscale` + `ts_omit_*` tags) | gomobile + NDK; project build config includes the upstream Android tags | Raw sing-box JSON endpoint only; CI is configured to build the AAR, but that build/runtime is not verified. Not integrated as a share-URI protocol. |
| OpenConnect | sing-box `openconnect` endpoint (`with_openconnect` tag) | Intended via libbox | Raw sing-box JSON endpoint only; no URI converter. The configured AAR build/runtime is not verified. |
| OpenVPN | sing-box `openvpn` endpoint (`with_openvpn` tag) or openvpn3 (AGPL) | Intended via libbox; C++ alternative needs NDK | A limited `.ovpn` subset is converted to an endpoint; raw sing-box JSON is also accepted. External files/unsupported directives are rejected; openvpn3 is not integrated. The AAR build/runtime is not verified. |
| Tor | sing-box `tor` outbound / `tor-android` | `protocol/tor/outbound.go` requires an external Tor `executable_path`; bridges/geoip assets needed | Raw JSON only **and** an external Tor executable must be supplied by the user. No bundled Tor binary, so no anonymity claim is made; libbox build/runtime is unverified. |
| NaiveProxy | sing-box `naive` outbound (`with_naive_outbound` tag) | Included in configured Android tags | `SingBoxConfig` generates a `naive` outbound from supported URI fields; actual AAR/runtime is unverified. |
| Hysteria / Hysteria2 / TUIC / AnyTLS | sing-box QUIC-based outbounds | Included in configured Android tags where required | Generated outbounds for supported fields; actual AAR/runtime is unverified. |
| MASQUE | sing-box `masque` endpoint | QUIC/HTTP3, `testing` branch only | Not implemented; absent from the pinned stable release. |
| Psiphon | `Psiphon-Labs/psiphon-tunnel-core` (Go) | gomobile; own network stack | Not implemented; no verified pinned Android artifact. |
| DNS tunneling | dnstt / VayDNS / MasterDNS / slipstream | Go library + gomobile | Not implemented; no pinned artifact or test server. |
| AmneziaWG | `amneziawg-go` JNI | Possible via NDK | Config imported/preserved; GPL-3.0 native build not integrated. |
| Shadowsocks 2022 | sing-box | Included in configured libbox source | Kotlin engine implements standard AEAD only; 2022 identity-PSK handling depends on the unverified libbox AAR. |

## What was verified vs. assumed

Verified from upstream source/build files: libbox gomobile entry points (`Libbox.setup`, `checkConfig`, `NewCommandServer`, `CommandServer.StartOrReloadService`, `PlatformInterface.OpenTun`), SFA's `libs/libbox.aar` dependency, hiddify-core's `gomobile bind` command, the WireGuard tunnel Maven coordinates and `1.0.20250531` API (`GoBackend`, `GoBackend.VpnService`, `Backend`, `Tunnel`, `Config`, `Interface`, `Statistics`, `SharedLibraryLoader`, CMake/ABI build, AAR manifest), the `v1.14.9` protocol/option trees, the official `cmd/internal/build_libbox/main.go` command and tags, and the pinned tag's commit SHA / `go.mod`.

Not assumed from READMEs alone: protocol support claims in `PROTOCOL_MATRIX.md` are based on the sing-box `protocol/` and `option/` source trees of the pinned release, and on the concrete dialers implemented in this repository. Any protocol not exercised by a dialer or an installed engine is marked **Not implemented**.


## Follow-up — WireGuard single-service integration (v0.1.1)

The initial research concluded that the WireGuard AAR could not be used
without a second `VpnService`. Inspection of tag `1.0.20250531` corrected that:

- `com.wireguard.android.backend.GoBackend.VpnService` is a **public static
  non-final** subclass of `android.net.VpnService`. `UnifiedVpnService` now
  extends it. Its `onCreate()` completes `GoBackend`'s private static
  `GhettoCompletableFuture<VpnService>` before any connection starts, so
  `GoBackend.setStateInternal()` reuses our service and its `Builder` instead
  of starting the library service.
- The AAR manifest declares `GoBackend$VpnService`; the app manifest removes it
  with `tools:node="remove"`, leaving exactly one `VpnService` in the APK.
- `GoBackend.setState(..., DOWN, ...)` calls `stopSelf()` on the completed
  future. The adapter temporarily swaps in an incomplete future by reflection
  so disconnect/reconnect does not destroy the coordinated service.
  `app/proguard-rules.pro` keeps the reflected field/method names.
- The AAR uses `androidx.annotation:1.9.1` and `androidx.collection:1.5.0`,
  requires `android.useAndroidX=true`, and uses Java 17 library APIs; the app
  enables `coreLibraryDesugaring` with `desugar_jdk_libs:2.1.5`.
- `GoBackend` builds the TUN from the parsed wg.conf (`Address`, `DNS`, `MTU`,
  peer `AllowedIPs`). App-level address/DNS/MTU/route settings are therefore
  **not** applied to WireGuard connections; only per-app include/exclude split
  tunnelling is injected by rebuilding the immutable `Config`.
- `InetEndpoint.getResolved()` calls `InetAddress.getAllByName(host)` during
  `GoBackend.setStateInternal()` and its own Javadoc says it must not run on the
  main thread. v0.1.1 called `setState()` from `onStartCommand()` and produced
  `NetworkOnMainThreadException`. v0.1.2 dispatches all `GoBackend` calls
  (`setState`, `getStatistics`) to a dedicated single-thread executor and
  returns cached statistics to the main thread.
- `GoBackend.setStateInternal()` returns `UP` as soon as `wgTurnOn()` starts the
  userspace tunnel; it does **not** wait for a WireGuard handshake. v0.1.2
  therefore showed `Connected` even when the peer never answered (reported as
  "connects but no internet"). `Statistics.PeerStats.latestHandshakeEpochMillis`
  (actually a monotonic uptime value in the upstream implementation) and
  `Statistics.totalTx()` are used by v0.1.3 to gate `ENGINE_READY`; the connect
  timeout now produces an explicit handshake-timeout error. This is still
  source-level reasoning, not a device test.

These are source-level and build-level findings, not evidence of VPN traffic.
No emulator, physical-device, controlled-server or traffic test has been run.
