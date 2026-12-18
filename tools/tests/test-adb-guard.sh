#!/usr/bin/env bash
# Shell-level tests for tools/lib/adb-guard.sh and the two harnesses, using a FAKE adb and a
# FAKE gradlew in a temp directory. No real device or build is touched.
# Usage: tools/tests/test-adb-guard.sh
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
LOG="$W/adb.log"
cat >"$W/adb" <<'FAKE'
#!/usr/bin/env bash
# Fake adb. Behaviour comes from FAKE_* variables. Every call is appended to $FAKE_LOG.
echo "$*" >>"$FAKE_LOG"
if [ "$1" = "devices" ]; then printf 'List of devices attached\n%b' "${FAKE_DEVICES:-}"; exit 0; fi
if [ "$1" = "-s" ]; then S="$2"; shift 2; else S=""; echo "UNTARGETED: $*" >>"$FAKE_LOG"; fi
case "$1" in
  shell)
    case "$2" in
      getprop) echo "${FAKE_QEMU:-1}";;
      am) if [ "$3" = instrument ]; then case "$*" in *"#seed"*) echo "${FAKE_SEED:-OK (1 test)}";; *) echo "${FAKE_VERIFY:-OK (1 test)}";; esac; fi;;
    esac;;
  emu) echo "${FAKE_AVD:-audit_api37}"; echo OK;;
  install|uninstall) echo Success;;
  exec-out) echo '{}';;
esac
exit 0
FAKE
chmod +x "$W/adb"
mkdir -p "$W/base/app/build/outputs/apk/debug" "$W/base/app/build/outputs/apk/androidTest/debug"
for f in debug/app-debug.apk androidTest/debug/app-debug-androidTest.apk; do echo x >"$W/base/app/build/outputs/apk/$f"; done
cat >"$W/base/gradlew" <<'G'
#!/usr/bin/env bash
echo "GRADLE $*" >>"$FAKE_LOG"
case "$*" in *install*) echo "GRADLE INSTALL TASK USED (would deploy to every device)" >>"$FAKE_LOG";; esac
[ -z "${FAKE_GRADLE_FAIL:-}" ] || exit 1
G
chmod +x "$W/base/gradlew"

PASS=0; FAIL=0
run() { # name expected(0|refuse|fail) -- env assignments...; runs the upgrade harness
  local name="$1" expect="$2"; shift 2
  : >"$LOG"
  ( env "$@" ADB="$W/adb" FAKE_LOG="$LOG" HOME="$W" "$ROOT/tools/upgrade/run.sh" "$W/base" "$W/base" "$W/out" >"$W/stdout" 2>&1 ); local rc=$?
  local ok=1
  case "$expect" in
    refuse) [ $rc -eq 2 ] && ! grep -qE "uninstall|^-s [^ ]+ install|^install|GRADLE" "$LOG" || ok=0;;
    ok) [ $rc -eq 0 ] && grep -q "UPGRADE OK" "$W/stdout" && ! grep -q "UNTARGETED\|INSTALL TASK" "$LOG" || ok=0;;
    fail) [ $rc -ne 0 ] && ! grep -q "UPGRADE OK" "$W/stdout" || ok=0;;
  esac
  if [ $ok = 1 ]; then PASS=$((PASS+1)); echo "ok   $name"; else FAIL=$((FAIL+1)); echo "FAIL $name (rc=$rc)"; sed 's/^/     | /' "$W/stdout" | tail -5; fi
}
GOOD=(DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 "FAKE_DEVICES=emulator-5554\tdevice\n")
run "no opt-in refused before any adb mutation" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 "FAKE_DEVICES=emulator-5554\tdevice\n"
run "no serial refused (ANDROID_SERIAL is not trusted)" refuse DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 ANDROID_SERIAL=emulator-5554 "FAKE_DEVICES=emulator-5554\tdevice\n"
run "no AVD name refused" refuse DF_ADB_SERIAL=emulator-5554 DF_ALLOW_DESTRUCTIVE=1 "FAKE_DEVICES=emulator-5554\tdevice\n"
run "user AVD name (not audit_) refused" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=my_phone_avd DF_ALLOW_DESTRUCTIVE=1 FAKE_AVD=my_phone_avd "FAKE_DEVICES=emulator-5554\tdevice\n"
run "absent target refused" refuse "${GOOD[@]:0:3}" "FAKE_DEVICES=emulator-5556\tdevice\n"
run "offline target refused" refuse "${GOOD[@]:0:3}" "FAKE_DEVICES=emulator-5554\toffline\n"
run "physical serial refused" refuse DF_ADB_SERIAL=R58M12345AB DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 "FAKE_DEVICES=R58M12345AB\tdevice\n"
run "emulator-looking serial that is not qemu refused" refuse "${GOOD[@]}" FAKE_QEMU=0
run "emulator reporting a different AVD refused" refuse "${GOOD[@]}" FAKE_AVD=aus_qa_api37
run "duplicate listing refused" refuse "${GOOD[@]:0:3}" "FAKE_DEVICES=emulator-5554\tdevice\nemulator-5554\tdevice\n"
run "approved target works, all adb calls targeted, no gradle install task" ok "${GOOD[@]}"
run "second device connected cannot redirect deployment" ok "${GOOD[@]:0:3}" "FAKE_DEVICES=emulator-5554\tdevice\nemulator-5556\tdevice\nR58M12345AB\tdevice\n"
if grep -E "^-s emulator-5556|^-s R58" "$LOG" >/dev/null; then FAIL=$((FAIL+1)); echo "FAIL another device was addressed"; else PASS=$((PASS+1)); echo "ok   only emulator-5554 was addressed"; fi
run "build failure stops safely" fail "${GOOD[@]}" FAKE_GRADLE_FAIL=1
run "seed reporting OK (0 tests) is a failure, not a pass" fail "${GOOD[@]}" "FAKE_SEED=OK (0 tests)"
run "failing verify is a failure" fail "${GOOD[@]}" "FAKE_VERIFY=FAILURES!!!"
# stale intermediate files must not satisfy a run: out dir is recreated
mkdir -p "$W/out"; echo "OK (1 test)" >"$W/out/seed.log"
run "stale seed.log cannot masquerade as a result" fail "${GOOD[@]}" "FAKE_SEED=Process crashed" 
# the round-trip harness uses the same guard: without opt-in it must stop before Gradle or adb mutation
: >"$LOG"; ( env ADB="$W/adb" FAKE_LOG="$LOG" DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 "FAKE_DEVICES=emulator-5554\tdevice\n" "$ROOT/tools/roundtrip/run.sh" "$W/rt" >"$W/stdout" 2>&1 ); rc=$?
if [ $rc -eq 2 ] && ! grep -qE "install|uninstall|GRADLE" "$LOG"; then PASS=$((PASS+1)); echo "ok   roundtrip harness refused without opt-in"; else FAIL=$((FAIL+1)); echo "FAIL roundtrip guard (rc=$rc)"; fi
echo "passed=$PASS failed=$FAIL"
[ $FAIL -eq 0 ]
