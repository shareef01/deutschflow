#!/usr/bin/env bash
# Android -> web -> Android file round trip with the real importers/exporters.
# Needs a booted emulator/device on adb and node deps in web/. Synthetic data and a
# test-only passphrase; the debug app's private directory is the only thing touched.
# Usage: tools/roundtrip/run.sh [output-dir]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${1:-$(mktemp -d)}"; mkdir -p "$OUT"
ADB="${ADB:-$HOME/Android/Sdk/platform-tools/adb}"
PKG=com.aus.deutschflow.debug
T=com.aus.deutschflow.roundtrip.RoundTripAndroidTest
INSTR=$PKG.test/androidx.test.runner.AndroidJUnitRunner
cd "$ROOT"
./gradlew --offline installDebug installDebugAndroidTest --console=plain -q
instr() { "$ADB" shell am instrument -w -e class "$T#$1" "$INSTR" | tee "$OUT/instr-$1.log" | grep -q "^OK (" ; }
pull() { "$ADB" exec-out run-as "$PKG" cat "files/roundtrip/$1" >"$OUT/$1"; }
push() { "$ADB" shell "run-as $PKG sh -c 'mkdir -p files/roundtrip && cat > files/roundtrip/$1'" <"$OUT/$1"; }

echo "1/4 Android exports (real BackupManager)"; instr phaseExport
pull android-seed.json; pull android-seed.enc.json
echo "2/4 Web imports, edits, exports (real importLibrary / exporters)"
( cd web && ROUNDTRIP_DIR="$OUT" npx vitest run tests/roundtrip-web-step.test.ts --reporter=dot )
echo "3/4 Android imports the web files"
push web-modified.json; push web-modified.enc.json
instr phaseImport
pull android-final.json; pull android-final.enc.json
echo "4/4 Compare"
node tools/roundtrip/compare.mjs "$OUT"
