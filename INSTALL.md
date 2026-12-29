# Installation and first connection

## Requirements

- Android 6.0 (API 23) or later.
- No root access.
- A user-provided VPN/proxy configuration (share link/subscription, Clash/Mihomo/Stash YAML subset, Shadowrocket/Surge/Loon `[Proxy]` INI subset, Quantumult X `server_local`, `.ovpn`, `wg.conf`, sing-box/V2Ray JSON, file or QR code).
- The already-published v0.2.2 universal release includes the pinned WireGuard tunnel AAR and accepts `[Interface]`/`[Peer]` `.conf` profiles; device/server operation has not been integration-tested. It does not include libbox.
- The v0.2.3 branch build adds a validated subset of self-contained `wireguard://` links and passed CI as an unsigned Actions artifact, not a published release. Download it from the [successful v0.2.3 Actions run](https://github.com/javadxpro/Bpak-vpn/actions/runs/52524310812). The libbox AAR/TUN adapter remains unverified and is intentionally omitted; other specialized engines are not bundled. See the compatibility matrix.

## Install from a release

1. Download `BpakVPN-v0.2.2-universal-unsigned.apk` from the already-published [v0.2.2 release](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.2.2), or download the v0.2.3 unsigned artifact from its successful Actions run. Both are universal across arm64-v8a, armeabi-v7a, x86, and x86_64; neither includes libbox.
2. Verify the unsigned download using the `SHA256SUMS.txt` shipped with that exact asset/artifact.
3. The APK is unsigned, so sign it with your keystore before installing. Future signed GitHub releases should not be re-signed. For a new key, Android SDK Build Tools provide `keytool` and `apksigner`:
   ```
   keytool -genkeypair -v -keystore my-release.jks -alias bpak -keyalg RSA -keysize 4096 -validity 10000
   apksigner sign --ks my-release.jks --ks-key-alias bpak --out Bpak-vpn-signed.apk BpakVPN-v0.2.2-universal-unsigned.apk
   # For the Actions artifact, substitute BpakVPN-v0.2.3-universal-unsigned.apk.
   apksigner verify --verbose Bpak-vpn-signed.apk
   ```
   Keep a secure backup of your keystore; never commit it or share its passwords. Only APKs signed with the same key can update this release package in place.
4. Enable "Install unknown apps" for the file manager/browser you use, then install the signed APK:
   ```
   adb install -r Bpak-vpn-signed.apk
   ```
   The release package is `com.bpak.vpn`; debug APKs use a separate `.debug` package.

## Build from source

```
git clone https://github.com/javadxpro/Bpak-vpn.git
cd Bpak-vpn
./gradlew :core:verification           # 64 pure-JVM tests (current workspace)
./gradlew :app:assembleDebug           # debug APKs + universal
```

Requirements: JDK 17, Android SDK with platform 35 and build-tools, Android Gradle Plugin 8.7.3 (Gradle wrapper 8.13 with SHA-256 verification). For a no-SDK local type-check:

```
tools/bootstrap-tools.sh
tools/verify.sh
```

### Optional sing-box/libbox source build (not part of the verified APK)

A pinned source-build path exists for GPL-3.0 libbox, but the gomobile AAR and
reflection-based Android TUN/service hand-off have not passed runtime/device
integration. The v0.2.3 build intentionally omits libbox; do not treat a
successful Kotlin compile or AAR build as proof that the engine connects.

For research only, install Go `1.26.0`, JDK 17, Android SDK and NDK
`28.0.13004108`, then run:

```
tools/build-libbox.sh       # verifies the pinned sing-box commit and builds app/libs/libbox.aar
./gradlew --no-daemon :app:assembleDebug
```

This links GPL-3.0 sing-box code into the APK. Read the complete license and
source/build offer in [`licenses/`](licenses/) before redistributing. The AAR is
intentionally generated during builds, not checked into Git. A future release
must first pass generated-API, native-load, TUN hand-off and controlled-server
integration tests before including it as a supported engine.

## First connection

1. Open Bpak VPN → **Import**.
2. Paste a share link/configuration, open a local file, scan a QR code, or enter a subscription URL. Clash/Mihomo/Stash-compatible YAML imports a supported proxy subset. Local Shadowrocket/Surge/Loon `[Proxy]` and Quantumult X `[server_local]` entries are imported as endpoints; ShadowsocksR is preserved for export but cannot connect. A Hiddify install link with an HTTP(S) subscription URL is saved as a subscription and is not fetched until you choose **Update**. Groups, policies, rules, scripts, remote resources, and app-specific private backups/account sync are not translated or executed.
3. Open **Configurations** and check the detected protocol, validation notes and assigned engine. Import support does not guarantee that the installed APK contains the required runtime engine.
4. Optional: set **App routing**, **DNS settings**, and **Advanced network** before connecting.
5. Tap **Connect**. Android will show the VPN permission dialog once; accept it. The status stays "Starting / Handshaking" until a real handshake through the upstream server succeeds. Only then does the dashboard show **Connected**.
6. Use **Monitoring** for live speeds and **Diagnostics** for the redacted log and reachability checks. To send a log for troubleshooting, tap **Save redacted logs to Documents**. On Android 10+ it creates `/storage/emulated/0/Documents/BpakVPN-diagnostics-<timestamp>.txt` directly; Android 6–9 opens the system save dialog, where you can choose Documents. No broad storage permission is requested. Upload the `.txt` file here. The report includes up to 500 recent log entries and connection state. The raw profile is not added, and credential redaction is best-effort; review the file before sharing because it may include the VPN server hostname/IP.

## Always-on VPN / kill switch

Android Settings → Network & Internet → VPN → Bpak VPN → **Always-on VPN** and
**Block connections without VPN**. This is the only hard leak-protection setting;
the in-app kill switch is best effort.

## Uninstall / data removal

Configurations are encrypted in app-private storage with an Android Keystore key
and are excluded from backups. Uninstalling the app removes both the vault and
its key. No account, telemetry or cloud state exists.

## Troubleshooting

- **"VPN permission has not been granted"** — reopen the app and accept the system dialog; another always-on VPN may need to be disabled.
- **"No installed engine"** — the v0.2.2 release and v0.2.3 build omit libbox. Some VMess, Hysteria, SSH, OpenVPN and raw sing-box profiles therefore remain config-only. Check `docs/PROTOCOL_MATRIX.md` for protocol and format limits; the experimental source-build is not a supported workaround until runtime integration is tested.
- **WireGuard connects but app DNS/MTU/route settings seem ignored** — `GoBackend` builds the TUN from the wg.conf itself; only per-app split tunnelling is injected by the app (see `docs/LIMITATIONS.md`).
- **`WireGuard start failed: NetworkOnMainThreadException`** — fixed in v0.1.2: `GoBackend` resolves peer hostnames with `InetAddress.getAllByName()` during `setState()`, which Android forbids on the main thread. All backend calls now run on a dedicated executor.
- **وصل میشود ولی اینترنت کار نمیکند / سایتها باز نمیشوند** — در v0.1.2 اپ بلافاصله بعد از `wgTurnOn()` نوشته `Connected` میشد، حتی اگر سرور پاسخ نمیداد. v0.1.3 صبر میکند تا `GoBackend.getStatistics()` یک handshake واقعی (`latestHandshake > 0` و `tx > 0`) نشان دهد؛ در غیر این صورت بعد از تایماوت خطای `WireGuard handshake timed out` میدهد. اگر این خطا را دیدید، موارد زیر را بررسی کنید:
  - `Endpoint` سرور روی **UDP** قابل دسترس باشد (پورت معمولاً 51820؛ فایروال/ISP ممکن است UDP را ببندد).
  - `PrivateKey` بخش `[Interface]` و `PublicKey` بخش `[Peer]` با سرور همخوانی داشته باشند؛ در صورت وجود `PresharedKey` هم باید دقیق باشد.
  - `AllowedIPs = 0.0.0.0/0` (و در صورت IPv6، `::/0`) باشد؛ در غیر این صورت فقط همان subnet از تونل میرود.
  - خط `DNS = ...` وجود داشته باشد و سرور DNS داخل `AllowedIPs` قرار گیرد.
  - تنظیمات **App routing** روی حالت پیشفرض (`ALL`) باشد؛ اگر اپلیکیشنی را `exclude` کرده باشید ترافیکش از VPN رد نمیشود.
  - لاگ **Diagnostics** را نگاه کنید: عبارت `WireGuard config:` تعداد peerها، وجود default route و DNS را چاپ میکند، و `handshake confirmed` / `handshake timed out` نتیجه را مشخص میکند.
  - همچنان هیچ تست دستگاه/سرور واقعی در این مخزن انجام نشده؛ اگر همه موارد بالا درست بود، لطفاً لاگ Diagnostics و مشخصات سرور (بدون کلید خصوصی) را بفرستید.
- **Need to share logs for troubleshooting** — open **Diagnostics → Save redacted logs to Documents**, then attach the new `BpakVPN-diagnostics-*.txt` file. The raw profile is not added, and secrets are redacted heuristically; review the report before sharing because it may include the VPN server hostname/IP. Files in Documents remain there until you delete them; clearing the in-app log buffer does not delete exported files.
- **Connection times out** — check **Diagnostics → Run checks** for TCP reachability and validation errors.
- **Websites work but QUIC/video calls do not** — the bundled engine relays TCP + DNS only (see `docs/LIMITATIONS.md`).
