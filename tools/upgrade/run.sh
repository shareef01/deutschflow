#!/usr/bin/env bash
# Baseline -> candidate upgrade with learner data, no uninstall of the app between phases.
# DESTRUCTIVE on the target: it removes any existing debug app + test package first and
# seeds a synthetic database. It refuses to run unless the guard in tools/lib/adb-guard.sh
# verifies a disposable emulator. Required environment:
#   DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1
# Usage: tools/upgrade/run.sh <baseline-snapshot-dir> <candidate-dir> [output-parent]
# [output-parent] is an EXISTING scratch directory (default: the system temp dir). The harness creates a
# new unique subdirectory df-upgrade.XXXXXX inside it for its logs and never deletes or overwrites
# anything; a source tree is refused as the parent. The run directory is printed ("RESULTS: ...").
# Both directories must contain UpgradeDataTest.kt under app/src/androidTest.
set -euo pipefail
. "$(cd "$(dirname "$0")/.." && pwd)/lib/adb-guard.sh"
BASE="${1:?baseline dir}"; CAND="${2:?candidate dir}"
PKG=com.aus.deutschflow.debug; RUNNER=$PKG.test/androidx.test.runner.AndroidJUnitRunner
T=com.aus.deutschflow.upgrade.UpgradeDataTest
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
df_guard_target "$PKG" "$PKG.test"
df_make_run_dir "${3:-}" df-upgrade   # after authorisation; always a new directory, so no stale results
df_adb uninstall "$PKG.test" >/dev/null 2>&1 || true
df_adb uninstall "$PKG" >/dev/null 2>&1 || true
# Build only; install with explicitly targeted adb (Gradle install tasks would pick every device).
(cd "$BASE" && ./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q)
APK_B="$BASE/app/build/outputs/apk/debug/app-debug.apk"; TST_B="$BASE/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
[ -s "$APK_B" ] && [ -s "$TST_B" ] || { echo "baseline APKs missing" >&2; exit 1; }
df_adb install "$APK_B"; df_adb install -t "$TST_B"
df_adb shell am instrument -w -e class "$T#seed" -e upgradePhase seed "$RUNNER" >"$OUT/seed.log" 2>&1 || true
cat "$OUT/seed.log" >&2; df_assert_ok "$OUT/seed.log" 1
echo "--- installing candidate over baseline (no uninstall)" >&2
(cd "$CAND" && ./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q)
APK_C="$CAND/app/build/outputs/apk/debug/app-debug.apk"; TST_C="$CAND/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
[ -s "$APK_C" ] && [ -s "$TST_C" ] || { echo "candidate APKs missing" >&2; exit 1; }
df_adb install -r "$APK_C"; df_adb install -r -t "$TST_C"
df_adb shell am start -W -n "$PKG/com.aus.deutschflow.MainActivity" >/dev/null; sleep 4
df_adb shell am instrument -w -e class "$T#verify" -e upgradePhase verify "$RUNNER" >"$OUT/verify.log" 2>&1 || true
cat "$OUT/verify.log" >&2; df_assert_ok "$OUT/verify.log" 1
echo "UPGRADE OK"
