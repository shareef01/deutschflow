#!/usr/bin/env bash
# Shell-level tests for tools/lib/adb-guard.sh and the two harnesses (tools/upgrade/run.sh,
# tools/roundtrip/run.sh), using a FAKE adb, FAKE Gradle wrappers and FAKE npx/node in a temp
# directory. This verifies the harnesses' SAFETY LOGIC (authorisation, target re-checks, output
# directories, result assertions). It does NOT verify Android or web data integrity: the fake
# device returns canned text, so a pass here says nothing about backup/import correctness; that
# evidence comes only from running the real harnesses on a disposable emulator.
#
# Every harness run starts from an empty environment (env -i) so DF_* / ANDROID_* / TMPDIR from the
# caller's shell cannot influence a result. The only deletion is of this script's own mktemp -d
# fixture directory on exit (and of the single default-TMPDIR run directory it created itself).
# Usage: tools/tests/test-adb-guard.sh
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
W="$(mktemp -d)"
case "$W" in /tmp/tmp.*|"${TMPDIR:-/tmp}"/tmp.*) ;; *) echo "unsafe fixture dir $W" >&2; exit 1;; esac
W="$(cd -P "$W" && pwd -P)"
trap 'rm -rf -- "$W"' EXIT
STATE="$W/state"; mkdir -p "$STATE"
LOG="$W/adb.log"
PASS=0; FAIL=0; SKIP=0

# ----------------------------------------------------------------------------- fakes
cat >"$W/adb" <<'FAKE'
#!/usr/bin/env bash
# Fake adb. Device behaviour comes from FAKE_* variables plus $FAKE_STATE/swap (a "device changed
# under us" switch that fake Gradle or the Nth instrumentation call can set). Every call is logged.
echo "$*" >>"$FAKE_LOG"
kind=""; [ -f "$FAKE_STATE/swap" ] && kind="$(cat "$FAKE_STATE/swap")"
if [ "$1" = "devices" ]; then
  nd=$(( $(cat "$FAKE_STATE/devcalls" 2>/dev/null || echo 0) + 1 )); echo $nd >"$FAKE_STATE/devcalls"
  # FAKE_SWAP_AFTER_DEVICES=N: this call still answers normally; every LATER one sees the changed device
  if [ -n "${FAKE_SWAP_AFTER_DEVICES:-}" ] && [ "$FAKE_SWAP_AFTER_DEVICES" -lt "$nd" ]; then echo "${FAKE_SWAP_KIND:-gone}" >"$FAKE_STATE/swap"; kind="${FAKE_SWAP_KIND:-gone}"; fi
  case "$kind" in
    gone) printf 'List of devices attached\n';;
    offline) printf 'List of devices attached\n%b' "${FAKE_DEVICES//device/offline}";;
    *) printf 'List of devices attached\n%b' "${FAKE_DEVICES:-}";;
  esac
  exit 0
fi
if [ "$1" = "-s" ]; then shift 2; else echo "UNTARGETED: $*" >>"$FAKE_LOG"; fi
case "$1" in
  shell)
    case "$2" in
      getprop) if [ "$kind" = qemu ]; then echo 0; else echo "${FAKE_QEMU:-1}"; fi;;
      am)
        if [ "$3" = instrument ]; then
          n=$(( $(cat "$FAKE_STATE/instr" 2>/dev/null || echo 0) + 1 )); echo $n >"$FAKE_STATE/instr"
          [ "${FAKE_SWAP_ON_INSTR:-0}" = "$n" ] && echo "${FAKE_SWAP_KIND:-avd}" >"$FAKE_STATE/swap"
          case "$*" in *"#seed"*) echo "${FAKE_SEED:-OK (1 test)}";; *) echo "${FAKE_VERIFY:-OK (1 test)}";; esac
        fi;;
    esac;;
  emu) if [ "$kind" = avd ]; then echo "aus_qa_api37"; else echo "${FAKE_AVD:-audit_api37}"; fi; echo OK;;
  install) echo Success;;
  uninstall) if [ -n "${FAKE_UNINSTALL_FAIL:-}" ]; then echo "Failure [DELETE_FAILED_INTERNAL_ERROR]"; exit 1; fi; echo Success;;
  exec-out) echo '{}';;
esac
exit 0
FAKE
chmod +x "$W/adb"

mkgradle() { # dir label : a fake Gradle project whose wrapper logs, can fail, and can swap the device
  local d="$1" label="$2"
  mkdir -p "$d/app/build/outputs/apk/debug" "$d/app/build/outputs/apk/androidTest/debug"
  echo x >"$d/app/build/outputs/apk/debug/app-debug.apk"; echo x >"$d/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
  cat >"$d/gradlew" <<G
#!/usr/bin/env bash
n=\$(( \$(cat "\$FAKE_STATE/gradle" 2>/dev/null || echo 0) + 1 )); echo \$n >"\$FAKE_STATE/gradle"
echo "GRADLE $label \$*" >>"\$FAKE_LOG"
case "\$*" in *install*) echo "GRADLE INSTALL TASK USED" >>"\$FAKE_LOG";; esac
[ "\${FAKE_SWAP_ON_GRADLE:-0}" = "\$n" ] && echo "\${FAKE_SWAP_KIND:-avd}" >"\$FAKE_STATE/swap"
[ -z "\${FAKE_GRADLE_FAIL:-}" ] || exit 1
exit 0
G
  chmod +x "$d/gradlew"
}
mkgradle "$W/base" base
mkgradle "$W/cand" cand
# Round-trip fixture: a copy of tools/ with its own gradlew, web/, and fake npx/node.
mkdir -p "$W/rtroot/web"; cp -r "$ROOT/tools" "$W/rtroot/tools"; mkgradle "$W/rtroot" rt
mkdir -p "$W/fakebin"
cat >"$W/fakebin/npx" <<'N'
#!/usr/bin/env bash
echo "FAKE npx $*" >>"$FAKE_LOG"
if [ -z "${FAKE_NPX_NOOUT:-}" ] && [ -n "${ROUNDTRIP_DIR:-}" ]; then
  for f in web-modified.json web-modified.enc.json web-seed.json web-seed.enc.json; do echo '{}' >"$ROUNDTRIP_DIR/$f"; done
fi
N
printf '#!/usr/bin/env bash\necho "FAKE node $*" >>"$FAKE_LOG"\n' >"$W/fakebin/node"
chmod +x "$W/fakebin/npx" "$W/fakebin/node"

# ----------------------------------------------------------------------------- harness runner
DEV='FAKE_DEVICES=emulator-5554\tdevice\n'
GOOD=(DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 "$DEV")
RC=0; RESULTS=""
# h WHICH PARENT-ARG CWD [VAR=value ...]   (PARENT-ARG "-" means: pass no argument)
h() {
  local which="$1" parent="$2" cwd="$3"; shift 3
  : >"$LOG"; rm -f "$STATE"/*
  local args=()
  if [ "$which" = upgrade ]; then args=("$W/base" "$W/cand"); fi
  [ "$parent" = "-" ] || args+=("$parent")
  local script="$ROOT/tools/upgrade/run.sh"; [ "$which" = roundtrip ] && script="$W/rtroot/tools/roundtrip/run.sh"
  ( cd "$cwd" && env -i PATH="$W/fakebin:/usr/bin:/bin" HOME="$W" ADB="$W/adb" FAKE_LOG="$LOG" FAKE_STATE="$STATE" "$@" "$script" "${args[@]}" >"$W/stdout" 2>&1 ); RC=$?
  RESULTS="$(sed -n 's/^RESULTS: //p' "$W/stdout" | head -1)"
}
mutated()  { grep -qE "^-s [^ ]+ (install|uninstall)( |$)|^-s [^ ]+ shell (am (instrument|start)|run-as)|^-s [^ ]+ exec-out|GRADLE|FAKE npx|FAKE node" "$LOG"; }
# snap DIR [ex]: fingerprint of names, types, link targets, modes and file content hashes under DIR.
# With "ex", top-level df-* run directories (created by the harness under test) are left out.
# A failure to take the snapshot yields "SNAPFAIL" (never a plausible hash), and same() refuses it.
snap() {
  [ -d "$1" ] || { echo SNAPFAIL; return 1; }
  local prune=(); [ "${2:-}" = ex ] && prune=(-path './df-*' -prune -o)
  local out
  out="$( cd "$1" && { find . "${prune[@]}" -printf '%p|%y|%l|%m\n' | LC_ALL=C sort; find . "${prune[@]}" -type f -print0 | LC_ALL=C sort -z | xargs -0 -r sha256sum; } )" || { echo SNAPFAIL; return 1; }
  [ -n "$out" ] || { echo SNAPFAIL; return 1; }
  printf '%s\n' "$out" | sha256sum | cut -c1-64
}
# same BEFORE AFTER: true only for two real, equal fingerprints.
same() { [ -n "$1" ] && [ "$1" != SNAPFAIL ] && [ "$2" != SNAPFAIL ] && [ "$1" = "$2" ]; }
ok()   { PASS=$((PASS+1)); echo "ok   $1"; }
bad()  { FAIL=$((FAIL+1)); echo "FAIL $1"; sed 's/^/     | /' "$W/stdout" | tail -4; }
skip() { SKIP=$((SKIP+1)); echo "SKIP $1 ($2)"; }
mksentinel() { rm -rf -- "$1"; mkdir -p "$1/sub"; echo "keep me" >"$1/precious.txt"; echo deep >"$1/sub/deep.txt"; }
run_dirs() { find "$1" -mindepth 1 -maxdepth 1 -type d -name 'df-*' | wc -l | tr -d ' '; }

# ----------------------------------------------------------------------------- A. authorisation (upgrade harness)
authcase() { # name expect(refuse|ok|fail) env...
  local name="$1" expect="$2"; shift 2
  mksentinel "$W/parentA"; local before; before="$(snap "$W/parentA")"
  h upgrade "$W/parentA" "$W" "$@"
  local good=1
  case "$expect" in
    refuse) [ $RC -eq 2 ] && ! mutated && same "$before" "$(snap "$W/parentA")" && [ "$(run_dirs "$W/parentA")" = 0 ] || good=0;;
    ok) [ $RC -eq 0 ] && grep -q "UPGRADE OK" "$W/stdout" && ! grep -qE "UNTARGETED|INSTALL TASK" "$LOG" || good=0;;
    fail) [ $RC -ne 0 ] && ! grep -q "UPGRADE OK" "$W/stdout" || good=0;;
  esac
  [ $good = 1 ] && ok "$name" || bad "$name (rc=$RC)"
}
authcase "no opt-in refused (exit 2) with no mutation and no run directory" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 "$DEV"
authcase "no serial refused (ANDROID_SERIAL is not trusted)" refuse DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 ANDROID_SERIAL=emulator-5554 "$DEV"
authcase "no AVD name refused" refuse DF_ADB_SERIAL=emulator-5554 DF_ALLOW_DESTRUCTIVE=1 "$DEV"
authcase "user AVD name (not audit_) refused" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=my_phone_avd DF_ALLOW_DESTRUCTIVE=1 FAKE_AVD=my_phone_avd "$DEV"
authcase "absent target refused" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 'FAKE_DEVICES=emulator-5556\tdevice\n'
authcase "offline target refused" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 'FAKE_DEVICES=emulator-5554\toffline\n'
authcase "physical serial refused" refuse DF_ADB_SERIAL=R58M12345AB DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 'FAKE_DEVICES=R58M12345AB\tdevice\n'
authcase "emulator-looking serial that is not qemu refused" refuse "${GOOD[@]}" FAKE_QEMU=0
authcase "emulator reporting a different AVD refused" refuse "${GOOD[@]}" FAKE_AVD=aus_qa_api37
authcase "duplicate listing refused" refuse DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 'FAKE_DEVICES=emulator-5554\tdevice\nemulator-5554\tdevice\n'
authcase "approved target works; every adb call targeted; no Gradle install task" ok "${GOOD[@]}"
authcase "approved target with two other devices attached: still ok" ok DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 'FAKE_DEVICES=emulator-5554\tdevice\nemulator-5556\tdevice\nR58M12345AB\tdevice\n'
if grep -qE "^-s (emulator-5556|R58)" "$LOG"; then bad "another device was addressed"; else ok "only emulator-5554 was addressed"; fi
authcase "Gradle failure stops the run" fail "${GOOD[@]}" FAKE_GRADLE_FAIL=1
authcase "seed reporting OK (0 tests) is a failure, not a pass" fail "${GOOD[@]}" "FAKE_SEED=OK (0 tests)"
authcase "failing verify is a failure" fail "${GOOD[@]}" "FAKE_VERIFY=FAILURES!!!"
# Inherited environment must not authorise: run from a shell that HAS the opt-in exported.
mksentinel "$W/parentA"; : >"$LOG"; rm -f "$STATE"/*
( cd "$W" && DF_ADB_SERIAL=emulator-5554 DF_DISPOSABLE_AVD=audit_api37 DF_ALLOW_DESTRUCTIVE=1 env -i PATH="$W/fakebin:/usr/bin:/bin" HOME="$W" ADB="$W/adb" FAKE_LOG="$LOG" FAKE_STATE="$STATE" "$DEV" "$ROOT/tools/upgrade/run.sh" "$W/base" "$W/cand" "$W/parentA" >"$W/stdout" 2>&1 ); RC=$?
[ $RC -eq 2 ] && ! mutated && ok "fixture isolation: opt-in exported in the caller's shell does not leak into a run (env -i)" || bad "env isolation (rc=$RC)"

# ----------------------------------------------------------------------------- B. output-parent policy (both harnesses)
refuse_parent() { # which name parent [cwd]
  local which="$1" name="$2" parent="$3" cwd="${4:-$W}"
  h "$which" "$parent" "$cwd" "${GOOD[@]}"
  if [ $RC -eq 2 ] && ! mutated && [ -z "$RESULTS" ]; then ok "$which: $name -> exit 2, no adb mutation, no Gradle, no downstream step"; else bad "$which: $name (rc=$RC)"; fi
}
for which in upgrade roundtrip; do
  mksentinel "$W/real"; ln -sfn "$W/real" "$W/link"
  before="$(snap "$W/real")"
  refuse_parent $which "direct symlink as parent" "$W/link"
  refuse_parent $which "symlink with a trailing slash" "$W/link/"
  refuse_parent $which "symlink with several trailing slashes" "$W/link//"
  [ "$(snap "$W/real")" = "$before" ] && ok "$which: symlink target untouched by the refusals" || bad "$which: symlink target changed"
  ln -sfn "$W/nowhere" "$W/dangling"; refuse_parent $which "dangling symlink" "$W/dangling"
  [ ! -e "$W/nowhere" ] && ok "$which: dangling target not created" || bad "$which: dangling target created"
  refuse_parent $which "missing directory" "$W/does not exist"; [ ! -e "$W/does not exist" ] && ok "$which: missing parent not created" || bad "$which: missing parent created"
  echo x >"$W/regular"; refuse_parent $which "regular file" "$W/regular"; [ "$(cat "$W/regular")" = x ] && ok "$which: regular file untouched" || bad "$which: file changed"
  # source-tree markers: contents and structure preserved
  for marker in .git gradlew settings.gradle.kts package.json; do
    mkdir -p "$W/tree-$marker/src"; echo code >"$W/tree-$marker/src/a.kt"; mkdir -p "$W/tree-$marker/$marker.d" 2>/dev/null; rmdir "$W/tree-$marker/$marker.d"
    [ "$marker" = .git ] && mkdir -p "$W/tree-$marker/.git" || echo m >"$W/tree-$marker/$marker"
    b="$(snap "$W/tree-$marker")"; refuse_parent $which "source tree marker $marker" "$W/tree-$marker"
    [ "$(snap "$W/tree-$marker")" = "$b" ] && ok "$which: tree with $marker preserved (names, modes, content hashes)" || bad "$which: tree with $marker changed"
  done
  b="$(snap "$W/base")"; refuse_parent $which "baseline directory as parent" "$W/base"; [ "$(snap "$W/base")" = "$b" ] && ok "$which: baseline fixture unchanged" || bad "$which: baseline changed"
  b="$(snap "$W/cand")"; refuse_parent $which "candidate directory as parent" "$W/cand"; [ "$(snap "$W/cand")" = "$b" ] && ok "$which: candidate fixture unchanged" || bad "$which: candidate changed"
  # non-writable parent: meaningful only for a non-root user on a filesystem that enforces it
  mkdir -p "$W/ro"; chmod 555 "$W/ro"
  if [ "$(id -u)" = 0 ] || [ -w "$W/ro" ]; then skip "$which: non-writable parent" "running as root or the filesystem ignores modes; NOT counted as a pass"
  else refuse_parent $which "non-writable directory" "$W/ro"; [ "$(find "$W/ro" -mindepth 1 | wc -l | tr -d ' ')" = 0 ] && ok "$which: non-writable parent left empty" || bad "$which: non-writable parent changed"; fi
  chmod 755 "$W/ro"
done
# upgrade-only: a baseline or candidate that is not a Gradle project must stop BEFORE any uninstall
mkdir -p "$W/notgradle"; h upgrade "$W/parentA" "$W" "${GOOD[@]}"   # warm fixtures
: >"$LOG"; ( cd "$W" && env -i PATH="$W/fakebin:/usr/bin:/bin" HOME="$W" ADB="$W/adb" FAKE_LOG="$LOG" FAKE_STATE="$STATE" "${GOOD[@]}" "$ROOT/tools/upgrade/run.sh" "$W/notgradle" "$W/cand" "$W/parentA" >"$W/stdout" 2>&1 ); RC=$?
[ $RC -eq 2 ] && ! mutated && ok "upgrade: baseline that is not a Gradle project refused before any uninstall" || bad "upgrade: non-gradle baseline (rc=$RC)"

# ----------------------------------------------------------------------------- C. successful runs: new unique results directories, expected files
for which in upgrade roundtrip; do
  mksentinel "$W/parentB"; b="$(snap "$W/parentB")"
  b="$(snap "$W/parentB" ex)"
  h $which "$W/parentB" "$W" "${GOOD[@]}"; first="$RESULTS"; rc1=$RC
  f1="$(snap "$first")"                       # the first run's results, fingerprinted before the second run
  h $which "$W/parentB" "$W" "${GOOD[@]}"; second="$RESULTS"; rc2=$RC
  same "$f1" "$(snap "$first")" && ok "$which: the first run's results are byte-for-byte unchanged by the second run (names, modes, content hashes)" || bad "$which: first results changed by the second run"
  same "$b" "$(snap "$W/parentB" ex)" && ok "$which: pre-existing parent contents unchanged apart from the new run directories" || bad "$which: parent contents changed"
  if [ $rc1 -eq 0 ] && [ $rc2 -eq 0 ] && [ -n "$first" ] && [ -n "$second" ] && [ "$first" != "$second" ] && [ -d "$first" ] && [ -d "$second" ]; then ok "$which: two runs succeed with distinct results directories"; else bad "$which: repeated runs (rc $rc1/$rc2, '$first' '$second')"; fi
  case "$first" in "$W/parentB/df-"*) ok "$which: RESULTS is an absolute path inside the parent";; *) bad "$which: RESULTS '$first'";; esac
  [ "$(cat "$W/parentB/precious.txt")" = "keep me" ] && [ "$(cat "$W/parentB/sub/deep.txt")" = deep ] && ok "$which: pre-existing parent files preserved after two runs" || bad "$which: parent files lost"
  [ "$(run_dirs "$W/parentB")" = 2 ] && ok "$which: exactly two new directories, previous results kept" || bad "$which: results dir count $(run_dirs "$W/parentB")"
  # positive control: the mutation detector really fires on a successful run (so "no mutation" above means something)
  mutated && ok "$which: positive control: the mutation detector fires on an approved run" || bad "$which: mutation detector is blind"
  if [ $which = upgrade ]; then
    [ -s "$first/seed.log" ] && [ -s "$first/verify.log" ] && ok "upgrade: seed.log and verify.log appear in the new directory" || bad "upgrade: result files missing"
  else
    missing=""; for f in instr-phaseExport.log instr-phaseImport.log instr-phaseWebOriginImport.log android-seed.json android-seed.enc.json web-modified.json web-modified.enc.json android-final.json android-final.enc.json web-seed.json web-seed.enc.json android-after-web.json android-after-web.enc.json; do [ -s "$first/$f" ] || missing="$missing $f"; done
    [ -z "$missing" ] && ok "roundtrip: every expected log and archive appears in the new directory" || bad "roundtrip: missing$missing"
  fi
  # separate baseline and candidate: each was built exactly once, in its own project
  if [ $which = upgrade ]; then
    [ "$(grep -c '^GRADLE base ' "$LOG")" = 1 ] && [ "$(grep -c '^GRADLE cand ' "$LOG")" = 1 ] && ok "upgrade: baseline and candidate fixtures each built once, separately" || bad "upgrade: build accounting"
    # ordering: baseline build before the first install; candidate build before 'install -r'
    awk '/^GRADLE base/{b=NR} /^GRADLE cand/{c=NR} /^-s emulator-5554 install -r /{if(!r)r=NR} /^-s emulator-5554 install /{if(!i)i=NR} END{exit !(b<i && c<r)}' "$LOG" && ok "upgrade: each install happens after the corresponding build" || bad "upgrade: install/build order"
  fi
done

# ----------------------------------------------------------------------------- D. stale artifacts cannot give a false pass
mksentinel "$W/stale"; echo "OK (1 test)" >"$W/stale/seed.log"; echo "OK (1 test)" >"$W/stale/verify.log"; sb="$(snap "$W/stale" ex)"
h upgrade "$W/stale" "$W" "${GOOD[@]}" "FAKE_SEED=Process crashed"
[ $RC -ne 0 ] && ! grep -q "UPGRADE OK" "$W/stdout" && same "$sb" "$(snap "$W/stale" ex)" && ok "upgrade: stale OK logs in the parent cannot produce a pass (and are left untouched)" || bad "upgrade: stale logs (rc=$RC)"
mksentinel "$W/stale2"; for f in android-seed.json android-seed.enc.json web-modified.json web-modified.enc.json android-final.json android-final.enc.json web-seed.json web-seed.enc.json android-after-web.json android-after-web.enc.json instr-phaseExport.log; do echo '{}' >"$W/stale2/$f"; done
echo "OK (1 test)" >"$W/stale2/instr-phaseExport.log"; b="$(snap "$W/stale2" ex)"
h roundtrip "$W/stale2" "$W" "${GOOD[@]}" FAKE_NPX_NOOUT=1
[ $RC -ne 0 ] && ok "roundtrip: pre-existing artifacts cannot stand in for files the web step never produced (run fails)" || bad "roundtrip: stale artifacts gave a pass"
same "$b" "$(snap "$W/stale2" ex)" && [ -n "$RESULTS" ] && [ ! -e "$RESULTS/web-modified.json" ] && ok "roundtrip: stale artifacts left untouched; the new directory lacks the web files (nothing was copied from the stale ones)" || bad "roundtrip: results dir content"
h roundtrip "$W/stale2" "$W" "${GOOD[@]}" "FAKE_VERIFY=Process crashed"
[ $RC -ne 0 ] && ok "roundtrip: a crashed instrumentation phase fails the run despite stale OK logs" || bad "roundtrip: crash passed"

# ----------------------------------------------------------------------------- E. target identity changes mid-run fail closed
identity() { # name which env... ; expects exit 2 and NO mutating adb call after the swap point
  local name="$1" which="$2"; shift 2
  mksentinel "$W/parentC"; h "$which" "$W/parentC" "$W" "${GOOD[@]}" "$@"
  # the swap marker is written by the fake; everything after the line that triggered it must not mutate
  local swapline
  swapline="$(grep -n "SWAPPED" "$LOG" | head -1 | cut -d: -f1)"
  if [ $RC -eq 2 ] && [ -f "$STATE/swap" ] && grep -q "REFUSED" "$W/stdout"; then ok "$name"; else bad "$name (rc=$RC, swap=$(cat "$STATE/swap" 2>/dev/null))"; fi
  : "$swapline"
}
after_swap_mutations() { # count mutating adb verbs logged after the first call made once the swap file exists: approximated by log position
  awk -v n="$1" 'NR>n && /^-s [^ ]+ (install|uninstall)( |$)|^-s [^ ]+ shell (am (instrument|start)|run-as)|^-s [^ ]+ exec-out/' "$LOG" | wc -l | tr -d ' '
}
for kind in avd gone offline qemu; do
  identity "upgrade: device becomes '$kind' during the baseline build -> refused" upgrade FAKE_SWAP_ON_GRADLE=1 FAKE_SWAP_KIND=$kind
  g="$(grep -n '^GRADLE base' "$LOG" | cut -d: -f1)"
  [ "$(after_swap_mutations "$g")" = 0 ] && ok "upgrade: no install/instrument/launch after the swap ($kind, baseline build)" || bad "upgrade: mutation after swap ($kind)"
  identity "upgrade: device becomes '$kind' during the candidate build -> refused before 'install -r'" upgrade FAKE_SWAP_ON_GRADLE=2 FAKE_SWAP_KIND=$kind
  g="$(grep -n '^GRADLE cand' "$LOG" | cut -d: -f1)"
  [ "$(after_swap_mutations "$g")" = 0 ] && [ -s "$RESULTS/seed.log" ] && ok "upgrade: nothing mutated after the candidate-build swap ($kind); seed phase had completed" || bad "upgrade: mutation after candidate swap ($kind)"
  identity "roundtrip: device becomes '$kind' during the build -> refused before the first install" roundtrip FAKE_SWAP_ON_GRADLE=1 FAKE_SWAP_KIND=$kind
  g="$(grep -n '^GRADLE rt' "$LOG" | cut -d: -f1)"
  [ "$(after_swap_mutations "$g")" = 0 ] && ok "roundtrip: no install/instrument/app-data transfer after the swap ($kind)" || bad "roundtrip: mutation after swap ($kind)"
  identity "roundtrip: device becomes '$kind' after the first instrumentation -> next data transfer refused" roundtrip FAKE_SWAP_ON_INSTR=1 FAKE_SWAP_KIND=$kind
  i="$(grep -n 'instrument' "$LOG" | head -1 | cut -d: -f1)"
  [ "$(after_swap_mutations "$i")" = 0 ] && ok "roundtrip: no app-data read/write after the swap ($kind, mid-run)" || bad "roundtrip: mutation after mid-run swap ($kind)"
done

# ----------------------------------------------------------------------------- E2. a refused re-check is never swallowed by the tolerant uninstall (|| true)
# Upgrade: devices call 1 = authorisation, call 2 = check before uninstalling the test package,
# call 3 = check before uninstalling the app, call 4 = check before the baseline install.
for n in 1 2; do
  mksentinel "$W/parentU"; h upgrade "$W/parentU" "$W" "${GOOD[@]}" FAKE_SWAP_AFTER_DEVICES=$n FAKE_SWAP_KIND=gone
  want=$((n-1)); got="$(grep -c '^-s emulator-5554 uninstall ' "$LOG")"
  if [ $RC -eq 2 ] && grep -q "REFUSED" "$W/stdout" && [ "$got" = "$want" ] && ! grep -qE '^GRADLE|^-s [^ ]+ install ' "$LOG"; then ok "upgrade: target lost before uninstall #$((n)) -> exit 2 (not swallowed by '|| true'), $want uninstall(s) done, no build or install"; else bad "upgrade: tolerant uninstall swallowed a refusal (n=$n rc=$RC uninstalls=$got)"; fi
done
# n=3: both uninstalls done, the baseline build ran, the refusal comes before the first install
mksentinel "$W/parentU"; h upgrade "$W/parentU" "$W" "${GOOD[@]}" FAKE_SWAP_AFTER_DEVICES=3 FAKE_SWAP_KIND=gone
[ $RC -eq 2 ] && [ "$(grep -c '^-s emulator-5554 uninstall ' "$LOG")" = 2 ] && ! grep -qE '^-s [^ ]+ install ' "$LOG" && ok "upgrade: target lost after the uninstalls -> refused before the baseline install" || bad "upgrade: install after target loss (rc=$RC)"
# an ORDINARY uninstall failure is still tolerated
mksentinel "$W/parentU"; h upgrade "$W/parentU" "$W" "${GOOD[@]}" FAKE_UNINSTALL_FAIL=1
[ $RC -eq 0 ] && grep -q "UPGRADE OK" "$W/stdout" && ok "upgrade: an ordinary uninstall failure (app not installed) is tolerated" || bad "upgrade: ordinary uninstall failure not tolerated (rc=$RC)"
# Instrumentation phases: loss of the target right before the seed run
h upgrade "$W/parentU" "$W" "${GOOD[@]}" FAKE_SWAP_AFTER_DEVICES=5 FAKE_SWAP_KIND=avd
[ $RC -eq 2 ] && ! grep -q 'instrument' "$LOG" && ok "upgrade: target changes right before the seed instrumentation -> refused, instrumentation not started" || bad "upgrade: seed instrumentation after target loss (rc=$RC)"

# ----------------------------------------------------------------------------- E3. input preflight happens before the first destructive step (validates inputs; does not promise a successful build)
pre() { # name base cand
  mksentinel "$W/parentU"; : >"$LOG"; rm -f "$STATE"/*
  local pb fb fc; pb="$(snap "$W/parentU")"; fb="$(snap "$W/base")"; fc="$(snap "$W/cand")"
  ( cd "$W" && env -i PATH="$W/fakebin:/usr/bin:/bin" HOME="$W" ADB="$W/adb" FAKE_LOG="$LOG" FAKE_STATE="$STATE" "${GOOD[@]}" "$ROOT/tools/upgrade/run.sh" "$2" "$3" "$W/parentU" >"$W/stdout" 2>&1 ); RC=$?
  RESULTS="$(sed -n 's/^RESULTS: //p' "$W/stdout" | head -1)"
  if [ $RC -eq 2 ] && ! grep -qE 'uninstall|install |instrument|^GRADLE' "$LOG" && [ -z "$RESULTS" ] && [ "$(run_dirs "$W/parentU")" = 0 ] \
     && same "$pb" "$(snap "$W/parentU")" && same "$fb" "$(snap "$W/base")" && same "$fc" "$(snap "$W/cand")"; then
    ok "upgrade preflight: $1 -> exit 2; no uninstall/install/instrument/Gradle; no results directory; parent and fixtures unchanged"
  else bad "upgrade preflight: $1 (rc=$RC, results='$RESULTS')"; fi
}
mkdir -p "$W/nowrapper" "$W/noexec"; : >"$W/noexec/gradlew"; chmod 644 "$W/noexec/gradlew"
pre "baseline directory missing" "$W/nope" "$W/cand"
pre "candidate directory missing" "$W/base" "$W/nope"
pre "baseline without gradlew" "$W/nowrapper" "$W/cand"
pre "candidate without gradlew" "$W/base" "$W/nowrapper"
mkdir -p "$W/dirwrapper/gradlew" "$W/dirwrapper2/gradlew"; chmod 755 "$W/dirwrapper/gradlew" "$W/dirwrapper2/gradlew"
pre "baseline whose gradlew is an executable DIRECTORY" "$W/dirwrapper" "$W/cand"
pre "candidate whose gradlew is an executable DIRECTORY" "$W/base" "$W/dirwrapper2"
pre "baseline gradlew not executable" "$W/noexec" "$W/cand"
pre "candidate gradlew not executable" "$W/base" "$W/noexec"

# ----------------------------------------------------------------------------- E4. negative controls for the preservation assertions themselves
nc() { # name: the assertion must FAIL (same() false) when a sentinel is damaged
  local name="$1"; shift
  mksentinel "$W/nc"; local b a; b="$(snap "$W/nc")"; "$@"; a="$(snap "$W/nc")"
  if same "$b" "$a"; then bad "negative control: $name was NOT detected"; else ok "negative control: $name is detected by the snapshot comparison"; fi
}
nc "modified sentinel content" sh -c 'echo changed >"$1/precious.txt"' _ "$W/nc"
nc "deleted sentinel" rm -f "$W/nc/precious.txt"
nc "deleted nested sentinel" rm -f "$W/nc/sub/deep.txt"
nc "changed permission" chmod 600 "$W/nc/precious.txt"
nc "emptied directory" sh -c 'rm -rf "$1/sub"' _ "$W/nc"
nc "added file" touch "$W/nc/extra"
mksentinel "$W/nc"; mkdir "$W/nc/df-prev"; echo orig >"$W/nc/df-prev/a.log"; fb2="$(snap "$W/nc/df-prev")"; echo overwritten >"$W/nc/df-prev/a.log"
same "$fb2" "$(snap "$W/nc/df-prev")" && bad "negative control: overwritten previous artifact NOT detected" || ok "negative control: overwriting a previous results artifact is detected"
same "$(snap "$W/does-not-exist")" "$(snap "$W/does-not-exist")" && bad "negative control: a failed snapshot passed as equal" || ok "negative control: a failed snapshot (missing directory) can never count as preservation"

# ----------------------------------------------------------------------------- F. relative paths, spaces, aliases, default temp dir
mkdir -p "$W/cwd/rel dir/out dir"
for which in upgrade roundtrip; do
  h $which "rel dir/out dir" "$W/cwd" "${GOOD[@]}"
  case "$RESULTS" in "$W/cwd/rel dir/out dir/df-"*) [ $RC -eq 0 ] && [ -d "$RESULTS" ] && ok "$which: relative parent with spaces, run from outside the repo, resolves against the caller's cwd; RESULTS is absolute";; *) bad "$which: relative parent (rc=$RC, results='$RESULTS')";; esac
  if [ $which = roundtrip ]; then [ -s "$RESULTS/android-final.json" ] && ok "roundtrip: artifacts written to the intended directory after the script changed directory" || bad "roundtrip: artifacts not in $RESULTS"; fi
  h $which "$W/cwd/rel dir/../rel dir/./out dir" "$W" "${GOOD[@]}"
  [ $RC -eq 0 ] && ok "$which: '.' and '..' components accepted and resolved" || bad "$which: dot components (rc=$RC)"
  mkdir -p "$W/realanc/sub"; ln -sfn "$W/realanc" "$W/anc"
  h $which "$W/anc/sub" "$W" "${GOOD[@]}"
  case "$RESULTS" in "$W/realanc/sub/df-"*) [ $RC -eq 0 ] && ok "$which: symlinked ANCESTOR accepted (documented); results under the physical path";; *) bad "$which: symlinked ancestor (rc=$RC, '$RESULTS')";; esac
  mkdir -p "$W/tmpdef"; h $which - "$W" "${GOOD[@]}" TMPDIR="$W/tmpdef"
  case "$RESULTS" in "$W/tmpdef/df-"*) [ $RC -eq 0 ] && ok "$which: no argument uses \$TMPDIR";; *) bad "$which: TMPDIR default (rc=$RC, '$RESULTS')";; esac
  ln -sfn "$W/tmpdef" "$W/tmplink"; h $which - "$W" "${GOOD[@]}" TMPDIR="$W/tmplink"
  [ $RC -eq 0 ] && ok "$which: default \$TMPDIR that is itself a symlink (system alias) is accepted" || bad "$which: symlinked TMPDIR (rc=$RC)"
  h $which - "$W" "${GOOD[@]}"   # TMPDIR unset: /tmp
  case "$RESULTS" in /tmp/df-*|"$(readlink -f /tmp)"/df-*) [ $RC -eq 0 ] && ok "$which: with TMPDIR unset the default is /tmp"; rm -rf -- "$RESULTS";; *) bad "$which: /tmp default (rc=$RC, '$RESULTS')";; esac
done

echo "passed=$PASS failed=$FAIL skipped=$SKIP"
[ $FAIL -eq 0 ]
