#!/usr/bin/env bash
# Shared guard for harnesses that install, uninstall or seed data on an Android target.
# Source it, then call `df_guard_target` BEFORE any mutation and use `df_adb` for every
# adb command. Fails closed. Requirements (all of them):
#   DF_ADB_SERIAL            explicit serial, e.g. emulator-5554 (ANDROID_SERIAL is NOT trusted)
#   DF_DISPOSABLE_AVD        name of the disposable AVD you intend to wipe/overwrite; must
#                            start with "audit_" and must match what the emulator reports
#   DF_ALLOW_DESTRUCTIVE=1   explicit opt-in: these scripts uninstall/replace app data
# The serial must be listed exactly once, in state "device", be an emulator (ro.kernel.qemu=1
# AND an emulator-NNNN serial AND an AVD name from the emulator console) and the AVD name
# must equal DF_DISPOSABLE_AVD. Serial naming alone is never enough. Package data on the
# target is treated as NOT disposable unless all of the above hold.
ADB="${ADB:-$HOME/Android/Sdk/platform-tools/adb}"

df_die() { echo "REFUSED: $*" >&2; exit 2; }

# Every adb call goes to the one verified target; never the default device.
df_adb() { "$ADB" -s "$DF_ADB_SERIAL" "$@"; }

df_guard_target() {
  local pkg_list="$*"
  [ "${DF_ALLOW_DESTRUCTIVE:-}" = "1" ] || df_die "set DF_ALLOW_DESTRUCTIVE=1 to confirm this script may uninstall/replace app data on the target"
  [ -n "${DF_ADB_SERIAL:-}" ] || df_die "set DF_ADB_SERIAL to the disposable emulator's serial (see: adb devices)"
  [ -n "${DF_DISPOSABLE_AVD:-}" ] || df_die "set DF_DISPOSABLE_AVD to the disposable AVD name"
  case "$DF_DISPOSABLE_AVD" in audit_*) ;; *) df_die "AVD name '$DF_DISPOSABLE_AVD' does not start with audit_ (user AVDs are never wiped)";; esac
  case "$DF_ADB_SERIAL" in emulator-[0-9]*) ;; *) df_die "serial '$DF_ADB_SERIAL' is not an emulator serial";; esac
  local listing matches state
  listing="$("$ADB" devices 2>/dev/null)" || df_die "adb devices failed"
  matches="$(printf '%s\n' "$listing" | awk -v s="$DF_ADB_SERIAL" 'NR>1 && $1==s {print $2}')"
  [ "$(printf '%s\n' "$matches" | grep -c .)" = "1" ] || df_die "serial $DF_ADB_SERIAL is absent or listed more than once"
  state="$matches"; [ "$state" = "device" ] || df_die "target state is '$state', not 'device'"
  [ "$(df_adb shell getprop ro.kernel.qemu 2>/dev/null | tr -d '\r\n')" = "1" ] || df_die "target is not an emulator (ro.kernel.qemu != 1)"
  local avd
  avd="$(df_adb emu avd name 2>/dev/null | tr -d '\r' | head -1)"
  [ -n "$avd" ] || df_die "could not read the AVD name from the emulator console"
  [ "$avd" = "$DF_DISPOSABLE_AVD" ] || df_die "target AVD is '$avd', expected '$DF_DISPOSABLE_AVD'"
  echo "TARGET OK: serial=$DF_ADB_SERIAL avd=$avd" >&2
  echo "WILL MODIFY packages on that target only: $pkg_list" >&2
}

# Instrumentation result assertion: exactly N tests, all passed. "OK (0 tests)" or a
# skipped/ignored run is a failure here, never a pass.
df_assert_ok() {
  local out="$1" n="$2" word="tests"; [ "$n" = "1" ] && word="test"
  grep -q "^OK ($n $word)$" "$out" || df_die "instrumentation did not report exactly OK ($n $word); see $out"
}

# Creates a NEW, uniquely named run directory inside an existing output parent and sets OUT.
# Nothing is ever deleted or overwritten: a harness result can only ever go into a directory this
# call just created (mktemp -d), so a caller-supplied path cannot lose files. Call it AFTER
# df_guard_target (no host mutation before the target is authorised).
# Parent rules (refused with exit 2 otherwise): must already exist, be a real directory (not a
# symlink), be writable, and not look like a source tree (a repository, Gradle project or Node
# project), so a repository or baseline/candidate directory handed over by mistake is untouched.
# With no parent given, the system temporary directory is used.
df_make_run_dir() {
  local parent="${1:-${TMPDIR:-/tmp}}" prefix="$2"
  [ -e "$parent" ] || df_die "output parent '$parent' does not exist (it is not created for you)"
  [ ! -L "$parent" ] || df_die "output parent '$parent' is a symlink"
  [ -d "$parent" ] || df_die "output parent '$parent' is not a directory"
  [ -w "$parent" ] || df_die "output parent '$parent' is not writable"
  if [ -e "$parent/.git" ] || [ -e "$parent/gradlew" ] || [ -e "$parent/settings.gradle.kts" ] || [ -e "$parent/package.json" ]; then
    df_die "output parent '$parent' looks like a source tree; pass an empty or scratch directory"
  fi
  OUT="$(mktemp -d "$parent/$prefix.XXXXXX")" || df_die "could not create a run directory in '$parent'"
  echo "RESULTS: $OUT" >&2
}
