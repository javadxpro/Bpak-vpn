# Architecture

## Layered design

```
┌──────────────────────────────────────────────────────────────────────────┐
│ A. Application layer (app/src/main/java/com/bpak/vpn/ui)                 │
│  13 screens: Dashboard, Configurations, Editor, Import, Subscriptions,     │
│  App routing, DNS, Advanced network, Monitoring, Diagnostics, Engines,     │
│  Settings, About. Programmatic framework Views; light/dark palettes;        │
│  responsive side nav (≥600dp) / horizontal nav (<600dp).                   │
└───────────────────────────┬──────────────────────────────────────────────┘
                            │ StateBus / LogBus / Container (repositories)
┌───────────────────────────▼──────────────────────────────────────────────┐
│ B. Protocol management (core/, pure Kotlin, zero dependencies)           │
│  ProtocolDetector · ConfigParser · Validator · SubscriptionParser         │
│  EngineSelector/EngineCapabilities · RoutePlanner · SingBoxConfig        │
│  ConnectionStateMachine · ProfileSerializer · Redaction · Packet/DNS      │
└───────────────────────────┬──────────────────────────────────────────────┘
                            │ EngineRequest(profile, tunFd, plan, protect)
┌───────────────────────────▼──────────────────────────────────────────────┐
│ C. Engine layer (app/.../engine) — common VpnEngine interface            │
│  ProxyEngine (bundled, Kotlin tun2socks + dialers + DNS forwarder)       │
│  WireGuardEngine (bundled official AAR; owns TUN via GoBackend)           │
│  LibboxEngine (optional sing-box AAR, bound reflectively)                 │
│  Registry: engines register at runtime; unavailable ones are never chosen   │
└───────────────────────────┬──────────────────────────────────────────────┘
                            │ TUN fd (Kotlin/libbox) or self-managed (WireGuard)
┌───────────────────────────▼──────────────────────────────────────────────┐
│ D. Android network layer — UnifiedVpnService (single VpnService)          │
│  extends GoBackend.VpnService; AAR service removed from merged manifest    │
│  Builder: addresses, v4/v6 routes, DNS, MTU, allowed/disallowed apps     │
│  ConnectivityManager monitor · foreground notification · Always-on       │
│  connect/disconnect/reconnect · timeouts · crash recovery · stats · history│
└──────────────────────────────────────────────────────────────────────────┘
```

## Architectural decisions (ADRs)

### ADR-1 — One service, many engines
Android allows one active VPN. `UnifiedVpnService` is the only `VpnService` in the merged manifest. Kotlin and libbox engines receive the established TUN fd through `EngineRequest` and never call `Builder.establish()` themselves.

The bundled WireGuard engine is a deliberate exception: `UnifiedVpnService` extends the AAR's public `GoBackend.VpnService`, whose `onCreate()` completes the backend's static future before any connection starts. `GoBackend` therefore establishes the TUN through our service's own `Builder`; the AAR's separately declared `GoBackend$VpnService` is removed with `tools:node="remove"`. No second service exists and no second TUN is created. The engine receives `tun = null` because the AAR keeps the fd. Because `GoBackend` resolves peer hostnames on the calling thread, all of its calls run on a dedicated background executor; the main thread only receives callbacks and cached statistics. Disconnect temporarily swaps the backend's future by reflection to suppress its `stopSelf()` call, keeping the coordinated service alive.

### ADR-2 — Pure-Kotlin, dependency-free core
Everything that can be tested without Android lives in `:core` with no library dependencies (own JSON, Base64, packet codec, DNS codec, state machine). It compiles and runs on a plain JVM. This makes protocol detection, validation, engine selection, split-tunnel planning, subscription diffing and redaction unit-testable on any build host.

### ADR-3 — Framework Views, no Compose
The UI uses framework `View`s with programmatic layouts, so screens can be type-checked locally against `android.jar` and there is no Compose/R8 compiler coupling. Light/dark themes are explicit palettes rather than resource qualifiers. Since v0.1.1, `android.useAndroidX=true` is enabled **only** because the pinned WireGuard AAR requires AndroidX `annotation`/`collection` at runtime; no AndroidX UI or Compose dependency is used. `desugar_jdk_libs:2.1.5` supports the AAR's Java 17 library calls on API 23+.

### ADR-4 — Reflection binding for the configured libbox AAR
libbox is a GPL-3.0 gomobile AAR intended to be built from pinned sources, not a Maven artifact. The current branch configures a source-build workflow and script; the v0.2.0 debug APK was CI-built without this optional AAR, and no successful libbox-containing APK or generated runtime API check has been recorded. The adapter detects `io.nekohasekai.libbox.*` at runtime, creates dynamic proxies for `PlatformInterface` and `CommandServerHandler`, hands over the TUN fd, and reports any mismatch as an engine failure. No fake success: when the AAR is absent, the engine is marked unavailable and its protocols cannot be selected.

### ADR-5 — Never silently discard configuration fields
`VpnProfile` stores the exact imported bytes (`raw`) plus every decoded key (`fields`). `unsupportedFields` lists keys the bundled engine cannot honour, and `Validator` emits INFO/WARNING issues for them. Document formats are exported verbatim; URI formats are rebuilt from the full field map. Serialization to the encrypted vault round-trips all fields (unit-tested).

### ADR-6 — Honest connection state
`ConnectionStateMachine` only reaches `CONNECTED` on `ENGINE_READY`. The bundled Kotlin engine emits that event only after a real TCP connection through the upstream proxy succeeds (handshake probe), not on a timer. The WireGuard engine similarly withholds `onReady` until `GoBackend.getStatistics()` reports a non-zero latest-handshake time and transmitted bytes; `wgTurnOn()` alone is not enough. If no handshake appears within `NetworkSettings.connectTimeoutMs`, the tunnel is torn down and an explicit `WireGuard handshake timed out` failure is reported instead of a fake "Connected" label. Timeouts, permission denial, engine errors, network loss, and process restart have explicit transitions; exponential backoff is capped at `maxAutoRetries`.

### ADR-7 — Encrypted, non-backed-up credentials
`SecureStore` uses an AES-256-GCM key in Android Keystore, random IVs per write and atomic file replacement. Manifest sets `allowBackup=false` and excludes all app data from cloud/device transfer. `LogBus` redacts every line (UUIDs, keys, passwords, inline certificates, long base64 blobs) and keeps a 500-line in-memory ring. Diagnostics can export a report to the user's Documents folder only after an explicit tap; it includes state and recent logs but does not append the raw profile. Secret redaction inside log lines is best-effort, and the report may include the server hostname/IP. The report is a normal user-visible file and is not automatically removed or uploaded. There is no telemetry, analytics, advertising or crash upload.

## Data flow — connect

1. UI resolves `VpnService.prepare()`; on success it calls `UnifiedVpnService.connect(profileId)`.
2. Service validates the profile (`Validator`), selects an engine (`EngineSelector` ∩ installed engines), and computes `VpnRoutePlan`.
3. For Kotlin/libbox engines, `Builder` installs TUN addresses, `0.0.0.0/0` minus LAN ranges, optional `::/0`, virtual DNS addresses, MTU, and per-app include/exclude rules. For WireGuard, `GoBackend` builds the TUN from the wg.conf instead; only per-app include/exclude rules are injected.
4. `EngineRequest` is handed to the engine with `protect` callbacks and a nullable `tun`.
5. `ProxyEngine` reads IP packets, terminates TCP, dials the upstream protocol (SOCKS/HTTP/SS/Trojan/VLESS/WS/TLS), relays bytes and answers DNS from the virtual resolver. `LibboxEngine` hands the fd to sing-box instead. `WireGuardEngine` parses the raw wg.conf, rebuilds the immutable `Config` with split-tunnel rules, and calls `GoBackend.setState(UP)`; the AAR owns the TUN fd and UDP socket.
6. `EngineCallback.onReady` → state `CONNECTED` → `StateBus` → UI/notification/monitoring.
7. Every second the service samples `EngineStats` for speeds/totals; history is recorded on teardown.

## Failure isolation

- All packet handling is wrapped per packet; malformed packets are counted and dropped.
- Engine start failures, native crashes and handshakes timeouts go to `handleEngineFailure`, not to an uncaught exception.
- Kill switch (best effort) keeps the TUN up without forwarding after an unrecoverable engine failure.
- `BpakApp` installs a redacting uncaught-exception handler.

## Extension: adding an engine

1. Implement `VpnEngine` (`start`, `stop`, `stats`, `isAvailable`) in `app/.../engine/`.
2. Register it in `EngineRegistry` and add an `EngineCapability` in `:core` with the exact protocol/transport set it can carry.
3. Ensure it never creates its own `VpnService` and uses `EngineRequest.protect` for all outbound sockets. If an upstream library must own the TUN (as WireGuard's `GoBackend` does), subclass its public service from `UnifiedVpnService`, remove the library service from the merged manifest, and document that `EngineRequest.tun` is null for that engine.
4. Add unit tests for selection and at least one integration test before marking the protocol *implemented*.
