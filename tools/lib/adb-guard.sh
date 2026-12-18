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

# Silent, fail-closed re-check of everything the guard requires. Safe to call repeatedly.
# Exits 2 (REFUSED) when the authorised target no longer satisfies the guard.
df_check_target() {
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
}

df_guard_target() {
  local pkg_list="$*"
  df_check_target
  echo "TARGET OK: serial=$DF_ADB_SERIAL avd=$DF_DISPOSABLE_AVD" >&2
  echo "WILL MODIFY packages on that target only: $pkg_list" >&2
}

# Every install, uninstall, instrumentation run, app launch and app-data read/write goes through
# this (or an explicit df_check_target on the line before it when the call redirects its output, so that a refusal message is not swallowed): the guard is re-run immediately before the adb call, so a target that disconnected,
# restarted as a different AVD, or stopped being an emulator after authorisation (for example
# during a long Gradle build) stops the harness BEFORE the next change. This is practical
# accident prevention: the serial and AVD name are a label, not a cryptographic identity, and a
# change between the re-check and the adb call (milliseconds) is not excluded.
df_mutate() {
  df_check_target
  df_adb "$@"
}

# Makes a path absolute against the CURRENT directory without touching the filesystem. Call it
# before any `cd`, so a relative argument always means "relative to where the user ran the script".
df_abs_arg() {
  case "$1" in
    "") ;;
    /*) printf '%s' "$1";;
    *) printf '%s/%s' "$PWD" "$1";;
  esac
}
DF_TMP_DEFAULT="$(df_abs_arg "${TMPDIR:-/tmp}")"   # resolved when this file is sourced, before any cd

# Instrumentation result assertion: exactly N tests, all passed. "OK (0 tests)" or a
# skipped/ignored run is a failure here, never a pass.
df_assert_ok() {
  local out="$1" n="$2" word="tests"; [ "$n" = "1" ] && word="test"
  grep -q "^OK ($n $word)$" "$out" || df_die "instrumentation did not report exactly OK ($n $word); see $out"
}

# Creates a NEW, uniquely named run directory inside an existing output parent and sets OUT
# (an absolute, physical path, also printed as "RESULTS: <path>"). Call it AFTER df_guard_target.
#
# Argument: an ABSOLUTE path (use df_abs_arg first) or empty for the default (the system temporary
# directory, $TMPDIR or /tmp as resolved when this file was sourced).
# The parent is NEVER created, emptied, deleted or reused as a results directory; only mktemp -d
# (which refuses to reuse an existing name) creates the new subdirectory inside it. Refused (exit 2):
#   - missing path or dangling symlink; not a directory; not writable (note: root can write anywhere);
#   - an explicitly supplied path whose final component, after removing trailing slashes, is a
#     symlink (so `link` and `link/` are treated alike). Symlinks in ANCESTOR components are
#     accepted and resolved (legitimate system aliases such as /tmp -> /private/tmp, or a symlinked
#     home directory); the run directory is created under the resolved physical path. The default
#     system temp dir is exempt from the final-component rule for the same reason;
#   - a path that looks like a source tree (.git, gradlew, settings.gradle.kts or package.json
#     directly inside it). This is a heuristic against passing a repository or baseline/candidate
#     directory by mistake, not a guarantee: other directories are accepted, and they are only ever
#     added to (a new subdirectory), never emptied.
# Threat model: accidental misuse. A hostile process that swaps the parent for a symlink between
# the checks and mktemp can redirect the new empty directory; that is not defended against.
df_make_run_dir() {
  local arg="$1" prefix="$2" parent trimmed physical explicit=1
  if [ -z "$arg" ]; then explicit=0; parent="$DF_TMP_DEFAULT"; else parent="$arg"; fi
  [ -e "$parent" ] || df_die "output parent '$parent' does not exist or is a dangling symlink (it is not created for you)"
  if [ "$explicit" = 1 ]; then
    trimmed="$parent"
    while [ "$trimmed" != "/" ] && [ "${trimmed%/}" != "$trimmed" ]; do trimmed="${trimmed%/}"; done
    [ ! -L "$trimmed" ] || df_die "output parent '$parent' is a symlink"
  fi
  [ -d "$parent" ] || df_die "output parent '$parent' is not a directory"
  physical="$(cd -P -- "$parent" 2>/dev/null && pwd -P)" || df_die "cannot resolve output parent '$parent'"
  [ -w "$physical" ] || df_die "output parent '$physical' is not writable"
  if [ -e "$physical/.git" ] || [ -e "$physical/gradlew" ] || [ -e "$physical/settings.gradle.kts" ] || [ -e "$physical/package.json" ]; then
    df_die "output parent '$physical' looks like a source tree; pass an empty or scratch directory"
  fi
  OUT="$(mktemp -d "$physical/$prefix.XXXXXX")" || df_die "could not create a run directory in '$physical'"
  echo "RESULTS: $OUT" >&2
}
