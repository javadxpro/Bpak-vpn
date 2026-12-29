#!/usr/bin/env bash
# Compiles the pure-Kotlin core, runs the unit suite, and type-checks all Android
# sources against a pinned android.jar without needing Gradle or the Android SDK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TC="${ROOT}/.toolchain"
if [[ ! -f "$TC/jdk/bin/java" || ! -f "$TC/android.jar" ]]; then
  echo "Toolchain missing; run tools/bootstrap-tools.sh first" >&2
  exit 2
fi
export JAVA_HOME="$TC/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
KC="$TC/npm/node_modules/kotlin-compiler/bin/kotlinc"
STDLIB="$TC/npm/node_modules/kotlin-compiler/lib/kotlin-stdlib.jar"
OUT="$TC/out"
rm -rf "$OUT" && mkdir -p "$OUT/core" "$OUT/test" "$OUT/app"

echo "==> Compiling core (pure JVM)"
"$KC" "$ROOT/core/src/main/kotlin" -d "$OUT/core"
echo "==> Compiling unit tests"
"$KC" "$ROOT/core/src/test/kotlin" -classpath "$OUT/core" -d "$OUT/test"
echo "==> Running unit tests"
java -cp "$OUT/test:$OUT/core:$STDLIB" com.bpak.vpn.core.VerifyMainKt
echo "==> Type-checking Android application sources"
"$KC" "$ROOT/app/src/main/java" "$ROOT/tools/stubs" \
  -classpath "$TC/android.jar:$OUT/core" -d "$OUT/app"
echo "==> Source validation"
python3 "$ROOT/tools/validate.py"
echo "ALL LOCAL VERIFICATION PASSED"
