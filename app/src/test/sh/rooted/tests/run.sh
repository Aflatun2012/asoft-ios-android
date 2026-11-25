#!/bin/sh
# run.sh <shell> [filter]
# Runs the suite. Run it WITH the shell under test and give that shell's path as the first argument:
#   /usr/bin/dash tests/run.sh /usr/bin/dash [filter]
# It copies the scripts, the tests and the tools into a fresh /tmp folder and works there, loads lib.sh and
# every lib_*.sh, loads every t_*.sh, then runs each registered test in a subshell on its own fake phone.
#
# Optional environment:
#   ASOFT_SCRIPTS  folder with the scripts and asoft_launcher.sh.in   (default: ../scripts beside tests/)
#   ASOFT_LAYER    path of layer.inc (default: $ASOFT_SCRIPTS/layer.inc; when that file does not exist the
#                  layer-identity test compares the scripts' blocks with each other only)
# The tests find the scripts only through these two (after this runner copied them).
#
# Output: one line per test "ok|FAIL|skip T-nn name", a failing test's output, then
# "passed N failed N skipped N"; exit 1 when anything failed.

if [ $# -lt 1 ]; then
  echo "usage: run.sh <shell> [filter]" >&2
  exit 3
fi
SUITE_SH=$1
FILTER=${2:-}
HERE=$(cd "$(dirname "$0")" && pwd)
SRC_SCRIPTS=${ASOFT_SCRIPTS:-$HERE/../scripts}
SRC_LAYER=${ASOFT_LAYER:-}
if [ -z "$SRC_LAYER" ]; then SRC_LAYER=$SRC_SCRIPTS/layer.inc; fi
SRC_TOOLS=$HERE/../tools

unset ASOFT_TEST_ROOT ASOFT_TEST_SH ASOFT_APP ASOFT_ACK ASOFT_NS_REENTERED ASOFT_VERIFY_IMAGE ASOFT_BOOTSCREEN
unset ASOFT_USB_REPAIR ONEIOS_RETURN_MAX

W=$(mktemp -d /tmp/asoft-suite.XXXXXX) || exit 3
cleanup() { rm -rf "$W"; }
trap cleanup EXIT
trap 'exit 130' INT TERM

mkdir -p "$W/tests" "$W/scripts" "$W/tools" "$W/work"
cp -R "$HERE/." "$W/tests/"
cp -R "$SRC_SCRIPTS/." "$W/scripts/"
if [ -d "$SRC_TOOLS" ]; then cp -R "$SRC_TOOLS/." "$W/tools/"; fi
if [ -f "$SRC_LAYER" ]; then cp "$SRC_LAYER" "$W/layer.inc"; ASOFT_LAYER=$W/layer.inc; else ASOFT_LAYER=; fi
ASOFT_SCRIPTS=$W/scripts
ASOFT_TESTS=$W/tests
ASOFT_TOOLS=$W/tools
export SUITE_SH ASOFT_SCRIPTS ASOFT_TESTS ASOFT_TOOLS ASOFT_LAYER
SUITE_W=$W
export SUITE_W

# The portable-only mode of R-9.9: needs real symbolic links and POSIX mode bits.
PORTABLE_ONLY=0
probe=$W/probe
mkdir -p "$probe"
ln -s 'mnt:[1]' "$probe/l" 2>/dev/null
if [ "$(readlink "$probe/l" 2>/dev/null)" != 'mnt:[1]' ]; then PORTABLE_ONLY=1; fi
true > "$probe/f"
chmod 0700 "$probe/f" 2>/dev/null
chmod g+w "$probe/f" 2>/dev/null
m=$(stat -c '%A' "$probe/f" 2>/dev/null)
case $m in ?????w*) ;; *) PORTABLE_ONLY=1 ;; esac
rm -rf "$probe"
export PORTABLE_ONLY

REG=$W/registry
true > "$REG"
. "$W/tests/lib.sh"
for f in "$W"/tests/lib_*.sh; do
  [ -f "$f" ] && . "$f"
done
for f in "$W"/tests/t_*.sh; do
  [ -f "$f" ] && . "$f"
done

passed=0
failed=0
skipped=0
left_out=0
n=0
while read -r id name port; do
  [ -n "$id" ] || continue
  case "$id $name" in *"$FILTER"*) ;; *) continue ;; esac
  if [ "$PORTABLE_ONLY" = 1 ] && [ "$port" != portable ]; then
    left_out=$((left_out + 1))
    continue
  fi
  n=$((n + 1))
  T=$W/phone.$n
  TW=$W/work/$n
  mkdir -p "$T" "$TW"
  SKIPF=$TW/skip
  export SKIPF
  fn=test_$(printf '%s' "$id" | tr -d '-')
  (
    new_phone
    "$fn"
  ) < /dev/null > "$TW/output" 2>&1
  rc=$?
  if [ -f "$SKIPF" ]; then
    skipped=$((skipped + 1))
    printf 'skip %s %s (%s)\n' "$id" "$name" "$(cat "$SKIPF")"
  elif [ $rc -eq 0 ]; then
    passed=$((passed + 1))
    printf 'ok %s %s\n' "$id" "$name"
    if [ -n "${ASOFT_VERBOSE:-}" ]; then sed 's/^/    /' "$TW/output"; fi
  else
    failed=$((failed + 1))
    printf 'FAIL %s %s\n' "$id" "$name"
    sed 's/^/    /' "$TW/output"
  fi
  rm -rf "$T" "$TW"
done < "$REG"

if [ "$PORTABLE_ONLY" = 1 ]; then
  echo "portable-only mode (no real symbolic links or mode bits here): left out $left_out tests that are not portable"
fi
echo "passed $passed failed $failed skipped $skipped"
[ $failed -eq 0 ]
