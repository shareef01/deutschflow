#!/usr/bin/env bash
# Baseline -> candidate upgrade with learner data, no uninstall. Disposable emulator only.
# Debug builds on both sides share the SDK debug key, so `install -r` is a genuine
# in-place update. Release-signed install/upgrade with a disposable key is checked
# separately (see docs/audits/ROUND4_HANDOFF.md); this script is about the DATABASE.
# Usage: tools/upgrade/run.sh <baseline-snapshot-dir> <candidate-dir>
# Both directories must contain this UpgradeDataTest.kt under app/src/androidTest.
set -euo pipefail
BASE="$1"; CAND="$2"
ADB="${ADB:-$HOME/Android/Sdk/platform-tools/adb}"
PKG=com.aus.deutschflow.debug; RUNNER=$PKG.test/androidx.test.runner.AndroidJUnitRunner
T=com.aus.deutschflow.upgrade.UpgradeDataTest
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
"$ADB" uninstall "$PKG.test" >/dev/null 2>&1 || true; "$ADB" uninstall "$PKG" >/dev/null 2>&1 || true
(cd "$BASE" && ./gradlew --offline installDebug installDebugAndroidTest --console=plain -q)
"$ADB" shell am instrument -w -e class "$T#seed" -e upgradePhase seed "$RUNNER" | tee /dev/stderr | grep -q "^OK (1 test)"
echo "--- installing candidate over baseline (no uninstall)"
(cd "$CAND" && ./gradlew --offline assembleDebug assembleDebugAndroidTest --console=plain -q)
"$ADB" install -r "$CAND/app/build/outputs/apk/debug/app-debug.apk"
"$ADB" install -r -t "$CAND/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
"$ADB" shell am start -W -n "$PKG/com.aus.deutschflow.MainActivity" >/dev/null; sleep 4
"$ADB" shell am instrument -w -e class "$T#verify" -e upgradePhase verify "$RUNNER" | tee /dev/stderr | grep -q "^OK (1 test)"
echo "UPGRADE OK"
