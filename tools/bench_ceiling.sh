#!/usr/bin/env bash
set -euo pipefail

# Runs CeilingBenchmarkTest on a connected Android device via adb and prints per-backend results.
# Usage: tools/bench_ceiling.sh [device_serial]

ADB_ARGS=()
if [[ $# -ge 1 && -n "${1:-}" ]]; then
    ADB_ARGS=(-s "$1")
fi

if ! command -v adb >/dev/null 2>&1; then
    echo "FAIL: adb not found on PATH." >&2
    exit 1
fi

OUTPUT="$(adb "${ADB_ARGS[@]}" shell am instrument -w -e class com.protoncracker.klicker.app.CeilingBenchmarkTest com.protoncracker.klicker.test/androidx.test.runner.AndroidJUnitRunner 2>&1)" || {
    echo "$OUTPUT" >&2
    echo "FAIL: CeilingBenchmarkTest instrumentation invocation failed." >&2
    exit 1
}

echo "$OUTPUT"

if echo "$OUTPUT" | grep -qE "FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed"; then
    echo "FAIL: CeilingBenchmarkTest reported test failure." >&2
    exit 1
fi

echo "--- Parsed Ceiling Results ---"
echo "$OUTPUT" | grep -E "CEILING|Backend|CPS|taps/s|Accessibility|Shizuku|Root|SKIP" || true
