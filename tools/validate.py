#!/usr/bin/env python3
"""Source-tree, dependency and security validation for Bpak VPN.

Runs in CI without any third-party Python packages.
"""
from __future__ import annotations
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SECURITY_ONLY = "--security" in sys.argv

REQUIRED_FILES = [
    "README.md", "LICENSE", "NOTICE", "INSTALL.md",
    "settings.gradle.kts", "build.gradle.kts", "app/build.gradle.kts", "core/build.gradle.kts",
    "gradle/DEPENDENCY_PINS.md", "app/src/main/AndroidManifest.xml",
    "docs/AUDIT.md", "docs/RESEARCH.md", "docs/ARCHITECTURE.md", "docs/PROTOCOL_MATRIX.md",
    "docs/DEPENDENCIES.md", "docs/TEST_RESULTS.md", "docs/LIMITATIONS.md", "docs/PLAN.md",
    "docs/RELEASE_SIGNING.md",
    ".github/workflows/pr.yml", ".github/workflows/debug.yml", ".github/workflows/release.yml",
    ".github/actions/setup-android/action.yml",
]

SECRET_PATTERNS = [
    # A BEGIN/END marker without a base64 payload is a test fixture, not a real key.
    (re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----\s*\n\s*[A-Za-z0-9+/=]{16,}"), "embedded private key"),
    (re.compile(r"\bAKIA[0-9A-Z]{16}\b"), "AWS access key"),
    (re.compile(r"\bgh[pousr]_[A-Za-z0-9]{30,}\b"), "GitHub token"),
    (re.compile(r"(?i)password\s*=\s*\"(?!\"|hunter2|pass|\$\{)[A-Za-z0-9!@#$%^&*]{12,}\""), "hardcoded password literal"),
]

PINS = {
    "build.gradle.kts": ["8.7.3", "2.1.21"],
    "app/build.gradle.kts": [
        "com.google.zxing:core:3.5.3",
        "com.wireguard.android:tunnel:1.0.20250531",
        "com.android.tools:desugar_jdk_libs:2.1.5",
        "isCoreLibraryDesugaringEnabled = true",
        "minSdk = 23",
        "targetSdk = 35",
    ],
    "gradle.properties": ["android.useAndroidX=true"],
    "gradle/wrapper/gradle-wrapper.properties": ["gradle-8.13-bin.zip", "distributionSha256Sum"],
}

errors: list[str] = []
warnings: list[str] = []

def check_security() -> None:
    for path in ROOT.rglob("*"):
        if not path.is_file():
            continue
        if any(part in {".git", "build", ".gradle", ".toolchain", "node_modules"} for part in path.parts):
            continue
        if path.suffix.lower() in {".jks", ".keystore", ".p12", ".pfx", ".pem", ".key"}:
            errors.append(f"credential file present: {path.relative_to(ROOT)}")
        if path.name.endswith((".aar", ".apk", ".so", ".dex", ".jar")) and "gradle/wrapper" not in str(path):
            errors.append(f"binary artifact checked in: {path.relative_to(ROOT)}")
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        for pattern, description in SECRET_PATTERNS:
            if pattern.search(text):
                errors.append(f"{description} in {path.relative_to(ROOT)}")
    for kt in ROOT.rglob("*.kt"):
        if any(part in {"build", ".gradle"} for part in kt.parts):
            continue
        text = kt.read_text(encoding="utf-8", errors="ignore")
        if "NotImplementedError" in text or "TODO() ->" in text:
            errors.append(f"placeholder implementation in {kt.relative_to(ROOT)}")

def check_sources() -> None:
    for rel in REQUIRED_FILES:
        if not (ROOT / rel).is_file():
            errors.append(f"missing required file: {rel}")
    for rel, needles in PINS.items():
        path = ROOT / rel
        if not path.is_file():
            errors.append(f"missing pinned build file: {rel}")
            continue
        text = path.read_text(encoding="utf-8")
        for needle in needles:
            if needle not in text:
                errors.append(f"{rel} is missing pin: {needle}")
    pins_doc = ROOT / "gradle/DEPENDENCY_PINS.md"
    if pins_doc.is_file():
        doc = pins_doc.read_text(encoding="utf-8")
        for needle in ["8.7.3", "2.1.21", "8.13", "3.5.3", "1.0.20250531", "2.1.5", "1.9.1", "1.5.0", "v1.14.9", "45705f2fd5aaece9b64ee55802b5ec04e658c6a0"]:
            if needle not in doc:
                warnings.append(f"gradle/DEPENDENCY_PINS.md does not mention {needle}")
    manifest = ROOT / "app/src/main/AndroidManifest.xml"
    if manifest.is_file():
        text = manifest.read_text(encoding="utf-8")
        if "android.permission.BIND_VPN_SERVICE" not in text:
            errors.append("VpnService permission declaration missing from manifest")
        if "android:allowBackup=\"false\"" not in text:
            errors.append("manifest must disable backups (credential vault)")
        if 'xmlns:tools="http://schemas.android.com/tools"' not in text:
            errors.append("manifest missing tools namespace for library service removal")
        if "com.wireguard.android.backend.GoBackend$VpnService" not in text or 'tools:node="remove"' not in text:
            errors.append("manifest must remove the WireGuard AAR VpnService to keep one service")
    for wf in (ROOT / ".github/workflows").glob("*.yml"):
        text = wf.read_text(encoding="utf-8")
        for line in text.splitlines():
            if line.strip().startswith("- uses:") and "@" not in line and "./" not in line:
                warnings.append(f"unpinned action in {wf.name}: {line.strip()}")

    release_workflow = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
    for required in [
        "environment: release-signing",
        "secrets.SIGNING_KEYSTORE_BASE64",
        "secrets.SIGNING_STORE_PASSWORD",
        "secrets.SIGNING_KEY_ALIAS",
        "secrets.SIGNING_KEY_PASSWORD",
        "verify --verbose --print-certs",
        "Signer #1 certificate SHA-256 digest:",
        "dist/app-universal-release.apk",
    ]:
        if required not in release_workflow:
            errors.append(f"release signing workflow is missing: {required}")
    for private_workflow in ("pr.yml", "debug.yml"):
        text = (ROOT / ".github/workflows" / private_workflow).read_text(encoding="utf-8")
        if "SIGNING_KEYSTORE_BASE64" in text or "SIGNING_KEY_PASSWORD" in text:
            errors.append(f"release signing secrets must not be exposed to {private_workflow}")

check_security()
if not SECURITY_ONLY:
    check_sources()

for warning in warnings:
    print(f"WARN  {warning}")
for error in errors:
    print(f"ERROR {error}")
print(f"\n{'Security-only' if SECURITY_ONLY else 'Full'} validation: {len(errors)} error(s), {len(warnings)} warning(s)")
sys.exit(1 if errors else 0)
