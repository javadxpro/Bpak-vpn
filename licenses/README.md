# Third-party licenses and corresponding-source build information

- Bpak VPN's original source code: Apache License 2.0 (`../LICENSE`).
- The WireGuard tunnel library and ZXing: Apache-2.0; see `../NOTICE` and
  `../docs/DEPENDENCIES.md`.
- This branch configures CI to build `libbox.aar` from pinned
  SagerNet/sing-box `v1.14.9` source. The latest verified public release is
  v0.1.4 and does not include libbox; the current-branch AAR build and APK
  packaging have not yet been verified. The upstream core is GPL-3.0. The
  complete GPL text is in [`GPL-3.0.txt`](GPL-3.0.txt); upstream's own license
  notice is in `SAGER.NET-SING-BOX-GPL-3.0.txt`.
- [`SOURCE_CODE.md`](SOURCE_CODE.md) records the upstream pin and intended
  build steps. Any release that actually distributes the AAR must be matched
  to the exact application source/build commit used to produce it.

No AGPL OpenVPN 3, Psiphon, Xray, or other reference implementation is copied
or bundled by this branch. See `../docs/DEPENDENCIES.md` for the full matrix.
