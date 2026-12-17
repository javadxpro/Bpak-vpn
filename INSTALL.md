# Installation and first connection

## Requirements

- Android 6.0 (API 23) or later.
- No root access.
- A user-provided VPN/proxy configuration (share link, `.ovpn`, `wg.conf`, JSON document, subscription URL or QR code).
- WireGuard (`[Interface]` wg.conf / `wireguard://`) works out of the box: the pinned official tunnel AAR is downloaded from Maven Central at build time and bundled into the APK.
- For the remaining non-bundled protocols: the optional `libbox.aar` built from the pinned sing-box commit (see below).

## Install from a release

1. Download the APK matching your device ABI from [release v0.1.2](https://github.com/javadxpro/Bpak-vpn/releases/tag/v0.1.2) (includes WireGuard support and the `NetworkOnMainThreadException` fix). `app-universal-debug.apk` works on all supported ABIs and is already signed with AGP's debug key; `arm64-v8a` is correct for most modern phones. The `*-release-unsigned.apk` files are optimized but unsigned.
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
./gradlew :core:verification           # 41 unit tests, pure JVM
./gradlew :app:assembleDebug           # debug APKs + universal
```

Requirements: JDK 17, Android SDK with platform 35 and build-tools, Android Gradle Plugin 8.7.3 (Gradle wrapper 8.13 with SHA-256 verification). For a no-SDK local type-check:

```
tools/bootstrap-tools.sh
tools/verify.sh
```

### Optional: enable the sing-box / libbox engine

```
# Requires Go 1.26.0, JDK 17, Android NDK 28.0.13004108, gomobile
tools/build-libbox.sh
./gradlew :app:assembleRelease
```

Or run the `Build optional libbox engine` GitHub Actions workflow, download its `libbox.aar` artifact, place it in `app/libs/` and rebuild. Do not download a prebuilt AAR from an unverified mirror.

## First connection

1. Open Bpak VPN → **Import**.
2. Paste a share link / configuration, use **Open local file**, **Scan QR code**, or enter a subscription URL.
3. Open **Configurations** and check the detected protocol, validation notes and assigned engine.
4. Optional: set **App routing**, **DNS settings**, and **Advanced network** before connecting.
5. Tap **Connect**. Android will show the VPN permission dialog once; accept it. The status stays "Starting / Handshaking" until a real handshake through the upstream server succeeds. Only then does the dashboard show **Connected**.
6. Use **Monitoring** for live speeds and **Diagnostics** for the redacted log and reachability checks.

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
- **"No installed engine"** — the selected protocol requires the optional `libbox.aar`; see above. The bundled engines support WireGuard wg.conf, SOCKS4/5, HTTP(S), Shadowsocks AEAD, Trojan and VLESS TCP/WS/TLS.
- **WireGuard connects but app DNS/MTU/route settings seem ignored** — `GoBackend` builds the TUN from the wg.conf itself; only per-app split tunnelling is injected by the app (see `docs/LIMITATIONS.md`).
- **`WireGuard start failed: NetworkOnMainThreadException`** — this was a bug in v0.1.1: `GoBackend` resolves peer hostnames with `InetAddress.getAllByName()` during `setState()`, which Android forbids on the main thread. v0.1.2 runs all backend calls on a dedicated executor. Use v0.1.2 or newer.
- **Connection times out** — check **Diagnostics → Run checks** for TCP reachability and validation errors.
- **Websites work but QUIC/video calls do not** — the bundled engine relays TCP + DNS only (see `docs/LIMITATIONS.md`).
