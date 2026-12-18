#!/usr/bin/env bash
# Baseline -> candidate upgrade with learner data, no uninstall of the app between phases.
# DESTRUCTIVE on the target: it removes any existing debug app + test package first and
# seeds a synthetic database. It refuses to run unless the guard in tools/lib/adb-guard.sh
# verifies a disposable emulator. Required environment:
#   DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1
# Usage: tools/upgrade/run.sh <baseline-snapshot-dir> <candidate-dir> [output-parent]
#   Relative paths mean relative to the directory you run the script from; they are made absolute
#   before anything else happens. [output-parent] is an EXISTING scratch directory (default: the
#   system temp dir; see df_make_run_dir in tools/lib/adb-guard.sh for the full policy). A new
#   unique subdirectory df-upgrade.XXXXXX is created inside it for seed.log and verify.log and its
#   absolute path is printed ("RESULTS: ..."). The harness never deletes or empties anything on the
#   host. It DOES (by design) uninstall/replace the debug app on the authorised emulator and lets
#   Gradle write its normal build outputs inside the baseline and candidate directories.
#   The authorised target is re-checked before every uninstall, install, launch and instrumentation.
# Both directories must contain UpgradeDataTest.kt under app/src/androidTest.
set -euo pipefail
. "$(cd "$(dirname "$0")/.." && pwd)/lib/adb-guard.sh"
BASE="$(df_abs_arg "${1:?baseline dir}")"; CAND="$(df_abs_arg "${2:?candidate dir}")"; PARENT="$(df_abs_arg "${3:-}")"
PKG=com.aus.deutschflow.debug; RUNNER=$PKG.test/androidx.test.runner.AndroidJUnitRunner
T=com.aus.deutschflow.upgrade.UpgradeDataTest
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
df_guard_target "$PKG" "$PKG.test"
# Input preflight (read-only): refuse before any results directory is created or the device is touched.
# It validates the inputs only; it does not promise that the builds will succeed.
for d in "$BASE" "$CAND"; do [ -d "$d" ] && [ -f "$d/gradlew" ] && [ -x "$d/gradlew" ] || df_die "'$d' is not a Gradle project directory (no executable gradlew file); nothing was changed"; done
df_make_run_dir "$PARENT" df-upgrade   # after authorisation; always a new directory, so no stale results
df_check_target; df_adb uninstall "$PKG.test" >/dev/null 2>&1 || true   # check outside the redirect: a refusal stays visible
df_check_target; df_adb uninstall "$PKG" >/dev/null 2>&1 || true
# Build only; install with explicitly targeted adb (Gradle install tasks would pick every device).
(cd "$BASE" && ./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q)
APK_B="$BASE/app/build/outputs/apk/debug/app-debug.apk"; TST_B="$BASE/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
[ -s "$APK_B" ] && [ -s "$TST_B" ] || { echo "baseline APKs missing" >&2; exit 1; }
df_mutate install "$APK_B"; df_mutate install -t "$TST_B"
df_check_target; df_adb shell am instrument -w -e class "$T#seed" -e upgradePhase seed "$RUNNER" >"$OUT/seed.log" 2>&1 || true
cat "$OUT/seed.log" >&2; df_assert_ok "$OUT/seed.log" 1
echo "--- installing candidate over baseline (no uninstall)" >&2
(cd "$CAND" && ./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q)
APK_C="$CAND/app/build/outputs/apk/debug/app-debug.apk"; TST_C="$CAND/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
[ -s "$APK_C" ] && [ -s "$TST_C" ] || { echo "candidate APKs missing" >&2; exit 1; }
df_mutate install -r "$APK_C"; df_mutate install -r -t "$TST_C"
df_check_target; df_adb shell am start -W -n "$PKG/com.aus.deutschflow.MainActivity" >/dev/null; sleep 4
df_check_target; df_adb shell am instrument -w -e class "$T#verify" -e upgradePhase verify "$RUNNER" >"$OUT/verify.log" 2>&1 || true
cat "$OUT/verify.log" >&2; df_assert_ok "$OUT/verify.log" 1
echo "UPGRADE OK"
