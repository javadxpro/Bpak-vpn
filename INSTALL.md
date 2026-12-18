# Installation and first connection

## Requirements

- Android 6.0 (API 23) or later.
- No root access.
- A user-provided VPN/proxy configuration (share link, `.ovpn`, `wg.conf`, JSON document, subscription URL or QR code).
- The verified v0.1.4 release includes the pinned WireGuard tunnel AAR and the adapter accepts `[Interface]`/`[Peer]` `.conf` profiles; device/server operation has not been integration-tested. `wireguard://` share links are preserved but cannot be connected by the current engine selector.
- The latest verified release is v0.1.4 and does not include libbox. This branch configures CI to source-build a GPL-3.0 libbox AAR, but its build and APK contents have not yet been verified. Other specialized engines remain incomplete; see the compatibility matrix.

## Install from a release

1. Download the APK matching your device ABI from [release v0.1.4](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.4) (includes WireGuard and diagnostic-log export; not libbox). The v0.2.0 code version in this branch is not yet a published release. `app-universal-debug.apk` works on all supported ABIs and is already signed with AGP's debug key; `arm64-v8a` is correct for most modern phones. The `*-release-unsigned.apk` files are optimized but unsigned.
2. Verify the download: `sha256sum -c SHA256SUMS.txt`.
3. The debug APKs are installable as-is. If you want to use an optimized release APK, sign it locally with your own key (the CI release is unsigned until `SIGNING_*` secrets are configured):
   ```
   keytool -genkeypair -v -keystore my-release.jks -alias bpak -keyalg RSA -keysize 4096 -validity 10000
   apksigner sign --ks my-release.jks --out Bpak-vpn-signed.apk app-universal-release-unsigned.apk
   ```
   Never commit your keystore or passwords.
4. Enable "Install unknown apps" for the file manager/browser you use, then install the APK:
   ```
   adb install -r Bpak-vpn-signed.apk
   ```

## Build from source

```
git clone https://github.com/javadxpro/Bpak-vpn.git
cd Bpak-vpn
./gradlew :core:verification           # 51 local pure-JVM tests (current branch)
./gradlew :app:assembleDebug           # debug APKs + universal
```

Requirements: JDK 17, Android SDK with platform 35 and build-tools, Android Gradle Plugin 8.7.3 (Gradle wrapper 8.13 with SHA-256 verification). For a no-SDK local type-check:

```
tools/bootstrap-tools.sh
tools/verify.sh
```

### Build the libbox AAR from source (configured; not yet verified)

The release and dedicated AAR workflows are configured to compile libbox from
pinned upstream source; PR/debug APK builds omit this optional AAR and can still
validate the app. No successful AAR build has been recorded for this branch. To
try it locally, install Go `1.26.0`, JDK 17, Android SDK and NDK
`28.0.13004108`, then run:

```
tools/build-libbox.sh       # verifies the pinned sing-box commit and builds app/libs/libbox.aar
./gradlew --no-daemon :app:assembleDebug
```

This links GPL-3.0 sing-box code into the APK. Read the complete license and
source/build offer in [`licenses/`](licenses/) before redistributing. The AAR is
intentionally generated during builds, not checked into Git.

The manual `Build pinned sing-box libbox AAR` workflow is configured to upload
the source-built AAR and checksum. No prebuilt binary mirror is used; the
workflow must pass before treating libbox as available in an APK.

## First connection

1. Open Bpak VPN → **Import**.
2. Paste a share link / configuration, use **Open local file**, **Scan QR code**, or enter a subscription URL.
3. Open **Configurations** and check the detected protocol, validation notes and assigned engine.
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
- **"No installed engine"** — the verified v0.1.4 release does not contain libbox. For a local source build, run `tools/build-libbox.sh` before Gradle; the newer CI bundle is not yet verified. Check `docs/PROTOCOL_MATRIX.md` for protocol and format limits.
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
