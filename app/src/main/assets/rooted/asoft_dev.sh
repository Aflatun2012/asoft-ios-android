#!/system/bin/sh
# asoft_dev.sh: tools of development builds only (specification section 13). Never staged on the phone:
# the app sends "set -- '<verb>' '<arg>' ..." as a first line followed by this text as one su -c command.
# It reads nothing from standard input, writes nothing to the stage and has no acting layer: whatever
# it starts ends with it. Answers and exit codes are those of the root script (0 ok, 2 refused, 3 usage).
umask 077
LC_ALL=C
export LC_ALL

if [ -n "${ASOFT_TEST_ROOT:-}" ]; then
  TEST=1
  TR=${ASOFT_TEST_ROOT%/}
  PATH=$TR/bin:$PATH
  # busybox ash runs its own applets before it looks at PATH: send the faked command through $TR/bin
  id() { if [ -x "$TR/bin/id" ]; then "$TR/bin/id" "$@"; else command id "$@"; fi; }
  timeout() { if [ -x "$TR/bin/timeout" ]; then "$TR/bin/timeout" "$@"; else command timeout "$@"; fi; }
else
  TEST=0
  TR=
fi
STAGE=$TR/data/adb/asoft-ios
USAGE='bootscreen <apk> <seconds>'

refuse() { printf '@@REFUSED %.500s\n' "$1"; exit 2; }
usage() { printf '@@REFUSED usage: %.480s\n' "$1"; exit 3; }

# open_session: R-2.7 rules (a) and (b), read from the stage's control folder
open_session() {
  _boot=$(cat "$TR/proc/sys/kernel/random/boot_id" 2>/dev/null)
  _cb=
  _cs=
  [ -f "$STAGE/control/boot" ] && { IFS= read -r _cb; } 2>/dev/null < "$STAGE/control/boot"
  [ -f "$STAGE/control/state" ] && { IFS= read -r _cs; } 2>/dev/null < "$STAGE/control/state"
  if [ -n "$_boot" ] && [ "$_cb" = "$_boot" ]; then
    case $_cs in starting|running|returning) return 0 ;; esac
  fi
  _xp=
  _xn=
  [ -f "$STAGE/control/xnuhost.pid" ] && { IFS= read -r _xp; } 2>/dev/null < "$STAGE/control/xnuhost.pid"
  [ -f "$STAGE/control/mntns" ] && { IFS= read -r _xn; } 2>/dev/null < "$STAGE/control/mntns"
  case $_xp in ''|*[!0-9]*) return 1 ;; esac
  [ -n "$_xn" ] && [ "$(readlink "$TR/proc/$_xp/ns/mnt" 2>/dev/null)" = "$_xn" ]
}

# valid_apk <path>: plain path of this app's apk
valid_apk() {
  case $1 in *'
'*) return 1 ;; esac
  printf '%s\n' "$1" | grep -Eq '^/data/app/[^/]+/com\.asoft\.ios[^/]*/base\.apk$' || return 1
  printf '%s\n' "$1" | grep -Eq '^[A-Za-z0-9._/=~+-]+$' || return 1
  case $1 in *..*) return 1 ;; esac
  [ ${#1} -le 300 ]
}

verb_bootscreen() {
  [ $# -eq 2 ] || usage "$USAGE"
  valid_apk "$1" || usage "$USAGE"
  printf '%s\n' "$2" | grep -Eq '^[1-6][0-9]$' && [ "$2" -ge 10 ] && [ "$2" -le 60 ] || usage "$USAGE"
  _apk=$TR$1
  if [ ! -f "$_apk" ] || [ -L "$_apk" ]; then refuse "the apk is not a regular file"; fi
  if open_session; then refuse "a session is open; the boot screen draws over the panel and never runs during a session"; fi
  _ap=$TR/system/bin/app_process
  [ -x "$_ap" ] || refuse "app_process is not executable"
  _to=
  if command -v timeout > /dev/null 2>&1; then _to="timeout $(($2 + 15))"; fi
  # the program's lines become rows; its exit status is not an error. The control bytes go to tr as bytes, in ranges of
  # literal bytes (R-1.6.22: Android's tr makes no range of two octal escapes); NUL cannot be in a variable and goes alone
  _ctl=$(printf '\001-\010\013-\037\177')
  CLASSPATH=$_apk $_to "$_ap" /system/bin com.asoft.ios.RootedBootScreen "$_apk" "$STAGE" "$2" alone 2>&1 < /dev/null \
    | tr -d '\0' | tr -d "$_ctl" | cut -b 1-400 | awk 'NR <= 4000 { print "| " $0 }'
  printf '@@OK bootscreen\n'
  exit 0
}

if [ $TEST = 1 ]; then
  if [ "$(id -u)" = 0 ]; then
    printf '@@REFUSED ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)\n'
    exit 3
  fi
elif [ "$(id -u)" != 0 ]; then
  refuse "not root"
fi

VERB=${1:-}
if [ $# -gt 0 ]; then shift; fi
case $VERB in
  bootscreen) verb_bootscreen "$@" ;;
  *) usage "$USAGE" ;;
esac
exit 3
