#!/usr/bin/env bash
# Reproducible, pinned local verification toolchain.
# Only package hosts allow-listed for this build environment are used:
#   pypi.org / files.pythonhosted.org, registry.npmjs.org, api.github.com.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TC="${ROOT}/.toolchain"
mkdir -p "$TC"

JDK_VERSION=21.0.8.2
KOTLIN_VERSION=2.1.21
AAPTJS_VERSION=2.0.2
ANDROID_PLATFORM_BLOB=2d6652edf0fb6046a23638f3a2f2c6246c745b08  # Sable/android-platforms android-35/android.jar

echo "==> JDK ${JDK_VERSION} (Temurin, PyPI jdk4py wheel)"
if [[ ! -f "$TC/jdk/bin/java" ]]; then
  URL=$(python3 - "$JDK_VERSION" <<'PY'
import json,sys,urllib.request
v=sys.argv[1]
d=json.load(urllib.request.urlopen(f"https://pypi.org/pypi/jdk4py/{v}/json"))
print(next(u["url"] for u in d["urls"] if "manylinux" in u["filename"] and "x86_64" in u["filename"]))
PY
)
  curl -fsSL -o "$TC/jdk.whl" "$URL"
  python3 -c "import zipfile; zipfile.ZipFile('$TC/jdk.whl').extractall('$TC/jdk-extract')"
  mkdir -p "$TC/jdk"
  cp -a "$TC/jdk-extract/jdk4py/java-runtime/." "$TC/jdk/"
  chmod -R +x "$TC/jdk/bin"
fi

echo "==> Kotlin compiler ${KOTLIN_VERSION} + aapt2 ${AAPTJS_VERSION} (npm)"
npm install --prefix "$TC/npm" --no-audit --no-fund --silent \
  "kotlin-compiler@${KOTLIN_VERSION}" "aaptjs3@${AAPTJS_VERSION}" "d8-termux@1.0.0"
chmod +x "$TC/npm/node_modules/aaptjs3/bin/x64/linux/aapt2"

echo "==> android.jar (API 35) from Sable/android-platforms git blob ${ANDROID_PLATFORM_BLOB}"
if [[ ! -f "$TC/android.jar" ]]; then
  curl -fsSL -H 'Accept: application/vnd.github+json' \
    "https://api.github.com/repos/Sable/android-platforms/git/blobs/${ANDROID_PLATFORM_BLOB}" -o "$TC/blob.json"
  python3 - "$TC" "$ANDROID_PLATFORM_BLOB" <<'PY'
import base64, hashlib, json, sys
tc, expected = sys.argv[1], sys.argv[2]
d = json.load(open(f"{tc}/blob.json"))
data = base64.b64decode(d["content"])
# Git blob id verification: sha1("blob <len>\0" + content)
header = f"blob {len(data)}\0".encode()
actual = hashlib.sha1(header + data).hexdigest()
if actual != expected:
    raise SystemExit(f"android.jar verification FAILED: expected {expected}, got {actual}")
open(f"{tc}/android.jar", "wb").write(data)
print("android.jar verified:", actual, len(data), "bytes")
PY
fi
echo "Toolchain ready at $TC"
