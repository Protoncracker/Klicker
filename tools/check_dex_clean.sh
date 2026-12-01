#!/usr/bin/env bash
set -euo pipefail

# Inspects classes*.dex inside the assembled release APK (or an explicitly supplied APK path)
# and fails if any advertising or Google Play Services Ads class prefix is present.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if command -v python3 >/dev/null 2>&1 && python3 -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python3"
elif command -v python >/dev/null 2>&1 && python -c "import sys" >/dev/null 2>&1; then
    PYTHON_BIN="python"
else
    echo "ERROR: python3 or python is required to run check_dex_clean.sh" >&2
    exit 1
fi

if [[ $# -ge 1 ]]; then
    APK_PATH="$1"
else
    FOSS_DIR="$REPO_ROOT/app/build/outputs/apk/release"
    if [[ ! -d "$FOSS_DIR" ]]; then
        echo "FAIL: release APK directory not found ($FOSS_DIR). Run ./gradlew :app:assembleRelease first." >&2
        exit 1
    fi
    APK_PATH="$(find "$FOSS_DIR" -maxdepth 1 -type f -name '*.apk' | head -n 1 || true)"
    if [[ -z "$APK_PATH" ]]; then
        echo "FAIL: No release APK found in $FOSS_DIR. Run ./gradlew :app:assembleRelease first." >&2
        exit 1
    fi
fi

if [[ ! -f "$APK_PATH" ]]; then
    echo "FAIL: APK not found at $APK_PATH" >&2
    exit 1
fi

"$PYTHON_BIN" - "$APK_PATH" <<'PY'
import sys
import zipfile

apk_path = sys.argv[1]

forbidden_markers = [
    b"com/google/android/gms/ads",
    b"com/google/ads",
    b"Lcom/google/android/gms/ads/",
    b"Lcom/google/ads/",
]

hits = []
dex_count = 0

with zipfile.ZipFile(apk_path, "r") as zf:
    for name in sorted(zf.namelist()):
        if name.startswith("classes") and name.endswith(".dex"):
            dex_count += 1
            data = zf.read(name)
            for marker in forbidden_markers:
                if marker in data:
                    hits.append((name, marker.decode("ascii", errors="replace")))

if dex_count == 0:
    print(f"FAIL: No classes*.dex entries found inside {apk_path}", file=sys.stderr)
    sys.exit(1)

if hits:
    print(f"FAIL: Forbidden advertising classes found in {apk_path}:", file=sys.stderr)
    for dex_name, marker in hits:
        print(f"  {dex_name}: matched '{marker}'", file=sys.stderr)
    sys.exit(1)

print(f"OK: {apk_path} ({dex_count} dex file(s)) contains zero forbidden ad/Play Services classes.")
PY

if command -v apkanalyzer >/dev/null 2>&1; then
    if apkanalyzer dex packages "$APK_PATH" | grep -qE 'com\.google\.(android\.gms\.ads|ads)\b'; then
        echo "FAIL: apkanalyzer detected forbidden ad classes in $APK_PATH" >&2
        exit 1
    fi
elif command -v dexdump >/dev/null 2>&1; then
    TMP_DEX_DIR="$(mktemp -d)"
    trap 'rm -rf "$TMP_DEX_DIR"' EXIT
    unzip -q -o "$APK_PATH" 'classes*.dex' -d "$TMP_DEX_DIR"
    for dex_file in "$TMP_DEX_DIR"/classes*.dex; do
        if dexdump -f "$dex_file" | grep -qE 'Lcom/google/(android/gms/ads|ads)/'; then
            echo "FAIL: dexdump detected forbidden ad classes in $dex_file" >&2
            exit 1
        fi
    done
fi
