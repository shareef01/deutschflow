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

mkdir -p "$W/outparent"
PASS=0; FAIL=0
run() { # name expected(0|refuse|fail) -- env assignments...; runs the upgrade harness
  local name="$1" expect="$2"; shift 2
  : >"$LOG"
  ( env "$@" ADB="$W/adb" FAKE_LOG="$LOG" HOME="$W" "$ROOT/tools/upgrade/run.sh" "$W/base" "$W/base" "$W/outparent" >"$W/stdout" 2>&1 ); local rc=$?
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
# stale intermediate files must not satisfy a run: every run writes into a NEW directory
echo "OK (1 test)" >"$W/outparent/seed.log"
run "stale seed.log in the output parent cannot masquerade as a result" fail "${GOOD[@]}" "FAKE_SEED=Process crashed"

# ---------------- IR-006: host filesystem safety (output directories) ----------------
ok()  { PASS=$((PASS+1)); echo "ok   $1"; }
bad() { FAIL=$((FAIL+1)); echo "FAIL $1"; }
sentinel_ok() { [ "$(cat "$1/precious.txt" 2>/dev/null)" = "keep me" ] && [ "$(cat "$1/sub/deep.txt" 2>/dev/null)" = "deep" ]; }
mksentinel() { rm -rf "$1"; mkdir -p "$1/sub"; echo "keep me" >"$1/precious.txt"; echo deep >"$1/sub/deep.txt"; }
mutated() { grep -qE "(^| )(uninstall|install)( |$)|GRADLE" "$LOG"; }

# Fake repository root for the round-trip harness: a copy of tools/, a fake gradlew, a fake web/, fake npx/node.
mkdir -p "$W/rtroot/web" "$W/fakebin"
cp -r "$ROOT/tools" "$W/rtroot/tools"
cp "$W/base/gradlew" "$W/rtroot/gradlew"
mkdir -p "$W/rtroot/app/build/outputs/apk/debug" "$W/rtroot/app/build/outputs/apk/androidTest/debug"
echo x >"$W/rtroot/app/build/outputs/apk/debug/app-debug.apk"; echo x >"$W/rtroot/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
printf '#!/usr/bin/env bash\necho "FAKE npx $*" >>"$FAKE_LOG"\nfor f in web-modified.json web-modified.enc.json web-seed.json web-seed.enc.json; do [ -z "${ROUNDTRIP_DIR:-}" ] || echo "{}" >"$ROUNDTRIP_DIR/$f"; done\n' >"$W/fakebin/npx"; cp "$W/fakebin/npx" "$W/fakebin/node"; chmod +x "$W/fakebin/npx" "$W/fakebin/node"
runner() { # which, parent, env...  -> runs a harness, rc in $RC
  local which="$1" parent="$2"; shift 2; : >"$LOG"
  if [ "$which" = upgrade ]; then
    ( env "$@" ADB="$W/adb" FAKE_LOG="$LOG" HOME="$W" "$ROOT/tools/upgrade/run.sh" "$W/base" "$W/base" "$parent" >"$W/stdout" 2>&1 ); RC=$?
  else
    ( cd "$W/rtroot" && env "$@" PATH="$W/fakebin:$PATH" ADB="$W/adb" FAKE_LOG="$LOG" HOME="$W" "$W/rtroot/tools/roundtrip/run.sh" "$parent" >"$W/stdout" 2>&1 ); RC=$?
  fi
}
GOODENV=(DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 "FAKE_DEVICES=emulator-5554\tdevice\n")
for which in upgrade roundtrip; do
  mksentinel "$W/precious"
  runner $which "$W/precious" DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 "FAKE_DEVICES=emulator-5554\tdevice\n"
  if [ $RC -eq 2 ] && sentinel_ok "$W/precious" && ! mutated; then ok "$which: no opt-in refuses, existing output sentinel preserved, no adb/build mutation"; else bad "$which: no opt-in (rc=$RC)"; fi

  mksentinel "$W/precious"
  runner $which "$W/precious" "${GOODENV[@]}" FAKE_AVD=aus_qa_api37
  if [ $RC -eq 2 ] && sentinel_ok "$W/precious" && ! mutated; then ok "$which: refused target preserves existing output"; else bad "$which: refused target (rc=$RC)"; fi

  mksentinel "$W/precious"
  runner $which "$W/precious" "${GOODENV[@]}"
  n=$(find "$W/precious" -mindepth 1 -maxdepth 1 -type d -name 'df-*' | wc -l)
  if [ $RC -ne 0 ]; then sed "s/^/     | /" "$W/stdout" | tail -4; fi; if [ $RC -eq 0 ] && sentinel_ok "$W/precious" && [ "$n" = 1 ]; then ok "$which: approved target keeps existing files and writes one new run directory"; else bad "$which: approved target (rc=$RC, run dirs=$n)"; fi

  # a source tree, or the repository, handed over as the output location is refused and untouched
  for tree in "$W/base" "$W/rtroot"; do
    before=$(find "$tree" -type f | sort | xargs sha256sum | sha256sum)
    runner $which "$tree" "${GOODENV[@]}"
    after=$(find "$tree" -type f | sort | xargs sha256sum | sha256sum)
    if [ $RC -ne 0 ] && [ "$before" = "$after" ]; then ok "$which: source tree as output refused, nothing erased or added ($(basename "$tree"))"; else bad "$which: source tree as output (rc=$RC)"; fi
  done

  mksentinel "$W/real"; ln -sfn "$W/real" "$W/linkparent"
  runner $which "$W/linkparent" "${GOODENV[@]}"
  if [ $RC -ne 0 ] && sentinel_ok "$W/real"; then ok "$which: symlinked output parent refused"; else bad "$which: symlink parent (rc=$RC)"; fi
  runner $which "$W/does-not-exist" "${GOODENV[@]}"
  if [ $RC -ne 0 ] && [ ! -e "$W/does-not-exist" ]; then ok "$which: missing output parent refused and not created"; else bad "$which: missing parent (rc=$RC)"; fi
  printf 'x' >"$W/afile"; runner $which "$W/afile" "${GOODENV[@]}"
  if [ $RC -ne 0 ] && [ "$(cat "$W/afile")" = x ]; then ok "$which: a file as output parent refused"; else bad "$which: file parent (rc=$RC)"; fi

  # two runs never share or overwrite a directory
  mksentinel "$W/two"; runner $which "$W/two" "${GOODENV[@]}"; runner $which "$W/two" "${GOODENV[@]}"
  n=$(find "$W/two" -mindepth 1 -maxdepth 1 -type d -name 'df-*' | wc -l)
  if [ "$n" = 2 ] && sentinel_ok "$W/two"; then ok "$which: repeated runs get separate directories, previous results kept"; else bad "$which: repeated runs ($n dirs)"; fi
done
# stale logs: a pre-existing seed.log anywhere under the parent cannot satisfy the upgrade harness
mksentinel "$W/stale"; echo "OK (1 test)" >"$W/stale/seed.log"; echo "OK (1 test)" >"$W/stale/verify.log"
runner upgrade "$W/stale" "${GOODENV[@]}" "FAKE_SEED=Process crashed"
if [ $RC -ne 0 ] && ! grep -q "UPGRADE OK" "$W/stdout"; then ok "upgrade: stale seed/verify logs cannot produce a false pass"; else bad "upgrade: stale logs (rc=$RC)"; fi
echo "passed=$PASS failed=$FAIL"
[ $FAIL -eq 0 ]
