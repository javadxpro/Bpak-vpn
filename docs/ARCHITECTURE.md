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
│  LibboxEngine (optional sing-box AAR, bound reflectively)                 │
│  Registry: engines register at runtime; unavailable ones are never chosen   │
└───────────────────────────┬──────────────────────────────────────────────┘
                            │ one TUN ParcelFileDescriptor
┌───────────────────────────▼──────────────────────────────────────────────┐
│ D. Android network layer — UnifiedVpnService (single VpnService)          │
│  Builder: addresses, v4/v6 routes, DNS, MTU, allowed/disallowed apps     │
│  ConnectivityManager monitor · foreground notification · Always-on       │
│  connect/disconnect/reconnect · timeouts · crash recovery · stats · history│
└──────────────────────────────────────────────────────────────────────────┘
```

## Architectural decisions (ADRs)

### ADR-1 — One service, many engines
Android allows one active VPN. `UnifiedVpnService` is the only `VpnService` in the manifest. Engines receive the established TUN fd through `EngineRequest` and never call `Builder.establish()` themselves. This avoids the "last app wins" failure of multi-app/multi-service designs.

### ADR-2 — Pure-Kotlin, dependency-free core
Everything that can be tested without Android lives in `:core` with no library dependencies (own JSON, Base64, packet codec, DNS codec, state machine). It compiles and runs on a plain JVM. This makes protocol detection, validation, engine selection, split-tunnel planning, subscription diffing and redaction unit-testable on any build host.

### ADR-3 — No AndroidX/Compose
The UI uses framework `View`s with programmatic layouts. Reason: zero runtime dependencies, no R8/Compose compiler coupling, and every source file can be type-checked locally against `android.jar`. Light/dark themes are explicit palettes rather than resource qualifiers.

### ADR-4 — Reflection binding for the optional libbox AAR
libbox is a GPL-3.0 gomobile AAR built from pinned sources, not a Maven artifact. Bundling a prebuilt binary would violate the "verified dependency sources" requirement. The adapter detects `io.nekohasekai.libbox.*` at runtime, creates dynamic proxies for `PlatformInterface` and `CommandServerHandler`, hands over the TUN fd, and reports any mismatch as an engine failure. No fake success: when the AAR is absent, the engine is marked unavailable and its protocols cannot be selected.

### ADR-5 — Never silently discard configuration fields
`VpnProfile` stores the exact imported bytes (`raw`) plus every decoded key (`fields`). `unsupportedFields` lists keys the bundled engine cannot honour, and `Validator` emits INFO/WARNING issues for them. Document formats are exported verbatim; URI formats are rebuilt from the full field map. Serialization to the encrypted vault round-trips all fields (unit-tested).

### ADR-6 — Honest connection state
`ConnectionStateMachine` only reaches `CONNECTED` on `ENGINE_READY`. The bundled engine emits that event only after a real TCP connection through the upstream proxy succeeds (handshake probe), not on a timer. Timeouts, permission denial, engine errors, network loss, and process restart have explicit transitions; exponential backoff is capped at `maxAutoRetries`.

### ADR-7 — Encrypted, non-backed-up credentials
`SecureStore` uses an AES-256-GCM key in Android Keystore, random IVs per write and atomic file replacement. Manifest sets `allowBackup=false` and excludes all app data from cloud/device transfer. `LogBus` redacts every line (UUIDs, keys, passwords, inline certificates, long base64 blobs). There is no telemetry, analytics, advertising or crash upload.

## Data flow — connect

1. UI resolves `VpnService.prepare()`; on success it calls `UnifiedVpnService.connect(profileId)`.
2. Service validates the profile (`Validator`), selects an engine (`EngineSelector` ∩ installed engines), and computes `VpnRoutePlan`.
3. `Builder` installs TUN addresses, `0.0.0.0/0` minus LAN ranges, optional `::/0`, virtual DNS addresses, MTU, and per-app include/exclude rules.
4. `EngineRequest` is handed to the engine with `protect` callbacks.
5. `ProxyEngine` reads IP packets, terminates TCP, dials the upstream protocol (SOCKS/HTTP/SS/Trojan/VLESS/WS/TLS), relays bytes and answers DNS from the virtual resolver. `LibboxEngine` hands the fd to sing-box instead.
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
3. Ensure it never creates its own `VpnService` and uses `EngineRequest.protect` for all outbound sockets.
4. Add unit tests for selection and at least one integration test before marking the protocol *implemented*.
