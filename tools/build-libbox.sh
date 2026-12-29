#!/usr/bin/env bash
# Builds the OPTIONAL sing-box libbox.aar from pinned upstream sources.
# Uses the upstream gomobile bind shape and Android shared tags from
# cmd/internal/build_libbox/main.go at v1.14.9, plus `with_grpc` to enable the
# optional gRPC transport (which upstream's default Android tag set omits).
#
# Requires: Go 1.26.x, JDK 17, Android SDK + NDK 28.0.13004108, git.
# The resulting AAR is not committed; place it in app/libs/ and rebuild the app.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REF="${SING_BOX_REF:-v1.14.9}"
EXPECTED_COMMIT="${SING_BOX_COMMIT:-45705f2fd5aaece9b64ee55802b5ec04e658c6a0}"
GOMOBILE_VERSION="${GOMOBILE_VERSION:-v0.1.12}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/28.0.13004108}"
WORK="${LIBBOX_WORKDIR:-${ROOT}/.toolchain/libbox-src}"

# Android sharedTags from cmd/internal/build_libbox/main.go @ v1.14.9, plus
# with_grpc: the pinned core gates the gRPC V2Ray transport behind this tag.
TAGS="with_gvisor,with_quic,with_wireguard,with_utls,with_naive_outbound,with_clash_api,with_usbip,with_openvpn,with_openconnect,with_grpc,badlinkname,tfogo_checklinkname0,with_tailscale,ts_omit_logtail,ts_omit_ssh,ts_omit_drive,ts_omit_taildrop,ts_omit_webclient,ts_omit_doctor,ts_omit_capture,ts_omit_kube,ts_omit_aws,ts_omit_synology,ts_omit_bird"

if ! command -v go >/dev/null 2>&1; then echo "Go is required" >&2; exit 2; fi
if [[ ! -d "$NDK" ]]; then echo "Android NDK not found at $NDK" >&2; exit 2; fi
export ANDROID_NDK_HOME="$NDK"

echo "==> Cloning SagerNet/sing-box @ ${REF}"
if [[ ! -d "$WORK/.git" ]]; then
  git clone --filter=blob:none https://github.com/SagerNet/sing-box.git "$WORK"
fi
cd "$WORK"
git fetch --depth=1 origin "$REF"
git checkout "$REF"
ACTUAL_COMMIT="$(git rev-parse HEAD)"
echo "Upstream commit: ${ACTUAL_COMMIT}"
if [[ "$ACTUAL_COMMIT" != "$EXPECTED_COMMIT" ]]; then
  echo "ERROR: pinned commit mismatch. Expected ${EXPECTED_COMMIT}, got ${ACTUAL_COMMIT}." >&2
  echo "Update the pin in tools/build-libbox.sh, .github/workflows/build-libbox.yml and docs only after reviewing the diff." >&2
  exit 3
fi

echo "==> Installing pinned gomobile ${GOMOBILE_VERSION}"
go install "github.com/sagernet/gomobile/cmd/gomobile@${GOMOBILE_VERSION}"
"$(go env GOPATH)/bin/gomobile" init

echo "==> gomobile bind (android, API 23 — matches app minSdk)"
"$(go env GOPATH)/bin/gomobile" bind -v -o libbox.aar -target android -androidapi 23 \
  -javapkg=io.nekohasekai -libname=box -trimpath -buildvcs=false \
  -tags "$TAGS" ./experimental/libbox
sha256sum libbox.aar | tee libbox.aar.sha256
mkdir -p "$ROOT/app/libs"
cp libbox.aar "$ROOT/app/libs/libbox.aar"
echo "libbox.aar installed to app/libs/. Rebuild the APK to enable the libbox engine."
