#!/usr/bin/env bash
# Android -> web -> Android file round trip with the real importers/exporters.
# Needs a disposable emulator and node deps in web/. Synthetic data and a test-only
# passphrase. DESTRUCTIVE on the target (reinstalls the debug app and writes its database),
# so it needs the guard in tools/lib/adb-guard.sh:
#   DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1
# Usage: tools/roundtrip/run.sh [output-parent]
# [output-parent] is an EXISTING scratch directory (default: the system temp dir). A new unique
# subdirectory df-roundtrip.XXXXXX is created inside it and printed ("RESULTS: ..."); nothing is
# ever deleted or overwritten, and a source tree is refused as the parent.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
. "$ROOT/tools/lib/adb-guard.sh"
PKG=com.aus.deutschflow.debug
T=com.aus.deutschflow.roundtrip.RoundTripAndroidTest
INSTR=$PKG.test/androidx.test.runner.AndroidJUnitRunner
cd "$ROOT"
df_guard_target "$PKG" "$PKG.test"
df_make_run_dir "${1:-}" df-roundtrip
./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q
df_adb install -r app/build/outputs/apk/debug/app-debug.apk
df_adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
instr() { df_adb shell am instrument -w -e class "$T#$1" "$INSTR" >"$OUT/instr-$1.log" 2>&1 || true; df_assert_ok "$OUT/instr-$1.log" 1; }
pull() { df_adb exec-out run-as "$PKG" cat "files/roundtrip/$1" >"$OUT/$1"; [ -s "$OUT/$1" ] || { echo "missing or empty: $1 (was the phase skipped?)" >&2; exit 1; }; }
push() { df_adb shell "run-as $PKG sh -c 'mkdir -p files/roundtrip && cat > files/roundtrip/$1'" <"$OUT/$1"; }

echo "1/6 Android exports (real BackupManager)"; instr phaseExport
pull android-seed.json; pull android-seed.enc.json
echo "2/6 Web imports, edits, exports (real importLibrary / exporters)"
( cd web && ROUNDTRIP_DIR="$OUT" npx vitest run tests/roundtrip-web-step.test.ts --reporter=dot )
echo "3/6 Android imports the web files"
push web-modified.json; push web-modified.enc.json
instr phaseImport
pull android-final.json; pull android-final.enc.json
echo "4/6 Compare Android -> web -> Android"
node tools/roundtrip/compare.mjs "$OUT"

echo "5/6 Web -> Android -> web: web-origin archives"
( cd web && ROUNDTRIP_DIR="$OUT" ROUNDTRIP_PHASE=seed npx vitest run tests/roundtrip-web-origin.test.ts --reporter=dot )
push web-seed.json; push web-seed.enc.json
instr phaseWebOriginImport
pull android-after-web.json; pull android-after-web.enc.json
echo "6/6 Web verifies what Android exported"
( cd web && ROUNDTRIP_DIR="$OUT" ROUNDTRIP_PHASE=verify npx vitest run tests/roundtrip-web-origin.test.ts --reporter=dot )
