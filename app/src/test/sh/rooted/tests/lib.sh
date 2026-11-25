#!/bin/sh
# lib.sh: the core of the test suite (see tests/README.md for every function).
# Loaded by run.sh in the shell under test; POSIX sh only. Variables starting with _ are private to this file.

SH=${SUITE_SH:-/bin/sh}
SCRIPTS=${ASOFT_SCRIPTS:-}
TESTS=${ASOFT_TESTS:-}
TOOLS=${ASOFT_TOOLS:-}
EOL='
'
RUN_IN=/dev/null
RUN_ENV=
OUT=
ERR=
RC=0

# ---- registering, failing, skipping -----------------------------------------------------------------------

# reg <T-nn> <name> [portable]: register the test function test_Tnn (name is for the report)
reg() {
  printf '%s %s %s\n' "$1" "$2" "${3:--}" >> "$REG"
}

# fail <message...>: the test fails (output of a failing test is shown by the runner)
fail() {
  printf 'FAILED: %s\n' "$*"
  exit 1
}

# skip <reason>: the test is skipped (counted as skipped)
skip() {
  printf '%s' "$*" > "$SKIPF"
  exit 0
}

# note <text>: a line in the output of a failing test
note() {
  printf '  note: %s\n' "$*"
}

# ---- assertions -------------------------------------------------------------------------------------------

assert_eq() { # expected actual [message]
  [ "$1" = "$2" ] || fail "${3:-assert_eq}: expected [$1] but got [$2]"
}
assert_ne() { # unexpected actual [message]
  [ "$1" != "$2" ] || fail "${3:-assert_ne}: got the unwanted value [$2]"
}
assert_contains() { # haystack needle [message]
  case $1 in *"$2"*) ;; *) fail "${3:-assert_contains}: [$2] is not in [$1]" ;; esac
}
assert_not_contains() { # haystack needle [message]
  case $1 in *"$2"*) fail "${3:-assert_not_contains}: [$2] is in [$1]" ;; esac
}
assert_match() { # ERE text [message]  (egrep on one line)
  printf '%s\n' "$2" | grep -Eq -- "$1" || fail "${3:-assert_match}: [$2] does not match /$1/"
}
assert_rc() { # expected [message]: checks RC of the last run_*
  [ "$RC" = "$1" ] || fail "${2:-exit code}: expected $1 but got $RC (stdout: $OUT) (stderr: $ERR)"
}
assert_file() { # path [message]
  [ -f "$1" ] || fail "${2:-assert_file}: no file $1"
}
assert_nofile() { # path [message]: nothing at all at the path (not even a link)
  { [ ! -e "$1" ] && [ ! -L "$1" ]; } || fail "${2:-assert_nofile}: $1 exists"
}
assert_dir() { # path [message]
  [ -d "$1" ] || fail "${2:-assert_dir}: no folder $1"
}
assert_file_eq() { # path expected [message]: the file's text (trailing LFs ignored) equals
  [ -f "$1" ] || fail "${3:-assert_file_eq}: no file $1"
  _a=$(cat "$1")
  [ "$_a" = "$2" ] || fail "${3:-assert_file_eq}: $1 holds [$_a], expected [$2]"
}
assert_mode() { # path octal-mode (e.g. 700)
  _a=$(stat -c %a "$1" 2>/dev/null)
  [ "$_a" = "$2" ] || fail "mode of $1 is [$_a], expected [$2]"
}
assert_grep() { # file ERE [message]: some line of the file matches
  grep -Eq -- "$2" "$1" 2>/dev/null || fail "${3:-assert_grep}: no line of $1 matches /$2/"
}
assert_no_grep() { # file ERE [message]
  if grep -Eq -- "$2" "$1" 2>/dev/null; then fail "${3:-assert_no_grep}: a line of $1 matches /$2/"; fi
}
# assert_out_contains / assert_err_contains: look into OUT / ERR of the last run
assert_out_contains() { assert_contains "$OUT" "$1" "stdout"; }
assert_err_contains() { assert_contains "$ERR" "$1" "stderr"; }

# ---- the trace ----------------------------------------------------------------------------------------------

# trace_body: the trace without the sequence number and time ("KIND detail" per line)
trace_body() {
  sed 's/^[0-9]* [0-9]* //' "$TD/trace"
}
# trace_has <ERE>: some trace line (KIND detail) matches
trace_has() {
  trace_body | grep -Eq -- "$1"
}
# trace_count <ERE>: how many trace lines match
trace_count() {
  trace_body | grep -Ec -- "$1"
}
# trace_line <ERE> [n]: the n-th (default first) matching trace line, whole, with its number and time
trace_line() {
  grep -E -- "^[0-9]+ [0-9]+ $1" "$TD/trace" | sed -n "${2:-1}p"
}
# assert_trace_order <ERE>...: the patterns match trace lines (KIND detail, number and time cut off) in this order
# (other lines may lie between; each pattern is used on a line after the one the previous pattern used)
assert_trace_order() {
  printf '%s\n' "$@" > "$TW/trace.pats"
  _r=$(trace_body | awk -v pf="$TW/trace.pats" '
    BEGIN { n = 0; while ((getline l < pf) > 0) P[++n] = l; i = 1 }
    i <= n && $0 ~ P[i] { i++ }
    END { if (i > n) print "ok"; else print "missing " i ": " P[i] }')
  [ "$_r" = ok ] || fail "trace order: $_r${EOL}--- trace ---${EOL}$(cat "$TD/trace")"
}
# assert_no_trace <ERE>: no trace line (KIND detail) matches
assert_no_trace() {
  if trace_has "$1"; then fail "unexpected trace line matching /$1/:${EOL}$(trace_body | grep -E -- "$1")"; fi
}
# assert_trace_count <ERE> <n>
assert_trace_count() {
  _a=$(trace_count "$1")
  [ "$_a" = "$2" ] || fail "trace lines matching /$1/: $_a, expected $2${EOL}$(cat "$TD/trace")"
}
# assert_trace_empty: the trace has no line
assert_trace_empty() {
  [ ! -s "$TD/trace" ] || fail "the trace is not empty:${EOL}$(cat "$TD/trace")"
}
# trace_ms <n>: the virtual time (ms) of the n-th trace line
trace_ms() {
  sed -n "${1}p" "$TD/trace" | cut -d' ' -f2
}

# ---- snapshots of the fake phone ----------------------------------------------------------------------------

# snap <name>: remember the whole fake root (names, types, modes, sizes, link targets, contents)
snap() {
  _snap_text > "$TW/snap.$1"
}
_snap_text() {
  (
    cd "$T" || exit 1
    find . -printf '%p %y %m %s %l\n' | grep -v '/[.]asoft/stub_' | LC_ALL=C sort
    find . -type f -exec sha256sum {} + | grep -v '/[.]asoft/stub_' | LC_ALL=C sort
  )
}
# assert_snap_same <name>: nothing in the fake root changed since snap <name>
assert_snap_same() {
  _snap_text > "$TW/snap.now"
  if ! cmp -s "$TW/snap.$1" "$TW/snap.now"; then
    fail "the fake phone changed:${EOL}$(diff "$TW/snap.$1" "$TW/snap.now" | head -20)"
  fi
}

# ---- hashes and sizes ---------------------------------------------------------------------------------------

sha_of() { # file
  _a=$(sha256sum "$1")
  printf '%s' "${_a%% *}"
}
size_of() { # file
  _a=$(wc -c < "$1")
  printf '%s' "${_a##* }"
}

# ---- building the fake phone ----------------------------------------------------------------------------------

# write_fake <name>: the standard input becomes the executable $T/bin/<name>
write_fake() {
  cat > "$T/bin/$1"
  chmod 755 "$T/bin/$1"
}

# new_phone: the skeleton of the fake phone in $T (made by the runner): folders, fake commands, empty trace.
# Sets T TD STAGE APP IMG DATA TW SH (APP: the fake app's folder, IMG its image set, DATA its Data store). Nothing of the phone's content yet: see good_phone.
new_phone() {
  [ -n "${T:-}" ] || T=$(mktemp -d "${TMPDIR:-/tmp}/asoft-phone.XXXXXX")
  TD=$T/.asoft
  STAGE=$T/data/adb/asoft-ios
  APP=$T/data/data/com.asoft.ios.dev
  IMG=$APP/files/hosted27/image
  DATA=$APP/files/hosted27/run/data
  [ -n "${TW:-}" ] || { TW=$(mktemp -d "${TMPDIR:-/tmp}/asoft-work.XXXXXX"); SKIPF=$TW/skip; }
  SCRIPTS=${ASOFT_SCRIPTS:-$SCRIPTS}
  RUN_IN=/dev/null
  RUN_ENV=
  mkdir -p "$T/bin" "$T/proc/1/ns" "$T/proc/self/ns" "$T/proc/sys/kernel/random" "$T/sys/power" \
    "$T/sys/fs/cgroup" "$T/sys/class/power_supply/battery" "$T/sys/class/power_supply/usb" "$T/sys/class/backlight" \
    "$T/dev" "$T/system/bin" "$T/vendor/etc/vintf" "$T/config" "$T/data/local/tmp" "$T/data/adb/ksu/bin" \
    "$TD/prop" "$TD/pids" "$TD/getevent/dev" "$TD/getevent/lq" "$TD/services" "$TD/settings"
  chmod 700 "$T/data/adb"          # the stage's parent is root's (R-2.3): the invoking user's, mode 0700
  true > "$TD/trace"
  _write_fakes
}

_write_fakes() {
  write_fake getprop <<'EOF'
#!/bin/sh
P=$ASOFT_TEST_ROOT/.asoft/prop
if [ $# -ge 1 ]; then
  if [ -f "$P/$1" ]; then cat "$P/$1"; elif [ $# -ge 2 ]; then echo "$2"; else echo; fi
else
  for f in $(ls "$P" | LC_ALL=C sort); do printf '[%s]: [%s]\n' "$f" "$(cat "$P/$f")"; done
fi
EOF
  write_fake pidof <<'EOF'
#!/bin/sh
P=$ASOFT_TEST_ROOT/.asoft/pids
out=
for n in "$@"; do
  if [ -s "$P/$n" ]; then out="$out $(tr '\n' ' ' < "$P/$n")"; fi
done
out=$(echo $out)
[ -n "$out" ] && echo "$out"
[ -n "$out" ]
EOF
  write_fake getenforce <<'EOF'
#!/bin/sh
F=$ASOFT_TEST_ROOT/.asoft/enforce
if [ -f "$F" ]; then cat "$F"; else echo Enforcing; fi
EOF
  write_fake settings <<'EOF'
#!/bin/sh
F=$ASOFT_TEST_ROOT/.asoft/settings/$3
if [ -f "$F" ]; then cat "$F"; else echo null; fi
EOF
  write_fake service <<'EOF'
#!/bin/sh
if [ -e "$ASOFT_TEST_ROOT/.asoft/services/$2" ]; then echo "Service $2: found"; else echo "Service $2: not found"; fi
EOF
  write_fake lshal <<'EOF'
#!/bin/sh
F=$ASOFT_TEST_ROOT/.asoft/lshal
[ -f "$F" ] && cat "$F"
exit 0
EOF
  write_fake am <<'EOF'
#!/bin/sh
F=$ASOFT_TEST_ROOT/.asoft/am
if [ -f "$F" ]; then cat "$F"; else echo RUNNING_UNLOCKED; fi
EOF
  write_fake ps <<'EOF'
#!/bin/sh
echo "PID NAME"
for d in "$ASOFT_TEST_ROOT"/proc/[0-9]*; do
  [ -f "$d/comm" ] && echo "${d##*/} $(cat "$d/comm")"
done
exit 0
EOF
  write_fake stat <<'EOF'
#!/bin/sh
# "stat -f ... <anything>/data" answers from the statfs fixture; everything else is the real stat
case " $* " in
  *" -f "*)
    for last; do :; done
    case $last in
      */data) if [ -f "$ASOFT_TEST_ROOT/.asoft/statfs" ]; then cat "$ASOFT_TEST_ROOT/.asoft/statfs"; exit 0; fi ;;
    esac ;;
esac
# %C (the SELinux context) comes from the store_context fixture (default: an app data context)
case " $* " in
  *%C*)
    ctx=u:object_r:app_data_file:s0:c35,c258,c512,c768
    if [ -f "$ASOFT_TEST_ROOT/.asoft/store_context" ]; then ctx=$(cat "$ASOFT_TEST_ROOT/.asoft/store_context"); fi
    n=$#
    while [ $n -gt 0 ]; do
      a=$1
      shift
      case $a in *%C*) a=$(printf '%s' "$a" | sed "s|%C|$ctx|g") ;; esac
      set -- "$@" "$a"
      n=$((n - 1))
    done ;;
esac
for s in /usr/bin/stat /bin/stat; do
  [ -x "$s" ] && exec "$s" "$@"
done
exit 127
EOF
  write_fake getevent <<'EOF'
#!/bin/sh
# getevent -lq <dev>: the lines of the stream fixture; getevent -pl [<dev>...]: the key lists of the devices,
# a key held now (virtual clock inside a window of .asoft/getevent/hold) gets a * after its name
D=$ASOFT_TEST_ROOT/.asoft/getevent
flat() { printf '%s' "$1" | tr '/' '_'; }
case $1 in
  -lq)
    [ -f "$D/lq/$(flat "$2")" ] && cat "$D/lq/$(flat "$2")"
    exit 0 ;;
  -pl)
    shift
    now=1700000000000
    [ -f "$ASOFT_TEST_ROOT/.asoft/clock_ms" ] && now=$(cat "$ASOFT_TEST_ROOT/.asoft/clock_ms")
    if [ $# -eq 0 ]; then
      set --
      for f in $(ls "$D/dev" | LC_ALL=C sort); do set -- "$@" "$(head -n 1 "$D/dev/$f")"; done
    fi
    i=0
    for dev in "$@"; do
      i=$((i + 1))
      f=$D/dev/$(flat "$dev")
      [ -f "$f" ] || continue
      echo "add device $i: $dev"
      echo '  name:     "gpio_keys"'
      echo '  events:'
      line="    KEY (0001):"
      for k in $(sed -n 2p "$f"); do
        star=
        if [ -f "$D/hold" ]; then
          star=$(awk -v n="$now" -v k="$k" '$3 == k && n + 0 >= $1 + 0 && n + 0 < $2 + 0 { print "*"; exit }' "$D/hold")
        fi
        line="$line $k$star "
      done
      echo "$line"
    done
    exit 0 ;;
esac
exit 1
EOF
}

# fake_uid <n>: a stand-in `id` that prints n (to simulate uid 0 or an ordinary user)
fake_uid() {
  write_fake id <<EOF
#!/bin/sh
echo $1
EOF
}

# ---- processes, properties and small fixtures ------------------------------------------------------------------

# add_proc <pid> <comm> [cmdline [ns-link-text]]: $T/proc/<pid>/{comm,cmdline,stat,ns/mnt,oom_score_adj,fd/}
# and the pid in .asoft/pids/<comm> (what pidof prints). ns defaults to mnt:[4026531841] (init's).
add_proc() {
  _d=$T/proc/$1
  mkdir -p "$_d/ns" "$_d/fd"
  printf '%s\n' "$2" > "$_d/comm"
  printf '%s' "${3:-$2}" > "$_d/cmdline"
  printf '%s (%s) S 1 %s 0 0 0\n' "$1" "$2" "$1" > "$_d/stat"
  printf '%s\n' 0 > "$_d/oom_score_adj"
  rm -f "$_d/ns/mnt"
  ln -s "${4:-mnt:[4026531841]}" "$_d/ns/mnt"
  printf '%s\n' "$1" >> "$TD/pids/$2"
}
# rm_proc <pid> <comm>: the process is gone
rm_proc() {
  rm -rf "$T/proc/$1"
  if [ -f "$TD/pids/$2" ]; then
    grep -vxF -- "$1" "$TD/pids/$2" > "$TD/pids/$2.new"
    cat "$TD/pids/$2.new" > "$TD/pids/$2"
    rm -f "$TD/pids/$2.new"
  fi
}
# set_pids <name> <pid>...: what pidof prints for the name (no arguments: none)
set_pids() {
  _n=$1
  shift
  true > "$TD/pids/$_n"
  for _p in "$@"; do printf '%s\n' "$_p" >> "$TD/pids/$_n"; done
}
# set_prop <name> <value> / del_prop <name> / get_prop <name>
set_prop() { printf '%s\n' "$2" > "$TD/prop/$1"; }
del_prop() { rm -f "$TD/prop/$1"; }
get_prop() { cat "$TD/prop/$1" 2>/dev/null; }
# put_file <path> [content]: make a file (and its folders); content defaults to empty, a trailing LF is added
put_file() {
  mkdir -p "$(dirname "$1")"
  if [ $# -ge 2 ]; then printf '%s\n' "$2" > "$1"; else true > "$1"; fi
}
# put_link <target> <linkpath>
put_link() {
  mkdir -p "$(dirname "$2")"
  rm -f "$2"
  ln -s "$1" "$2"
}
# set_clock <ms>: seed the virtual clock
set_clock() { printf '%s\n' "$1" > "$TD/clock_ms"; }
# clock_ms: the virtual clock now
clock_ms() { cat "$TD/clock_ms" 2>/dev/null || printf '1700000000000'; }
# fake_keydev <devpath> [KEY_NAME...]: an input device known to getevent -pl (default volume up, down, power)
fake_keydev() {
  _dev=$1
  shift
  _f=$TD/getevent/dev/$(printf '%s' "$_dev" | tr '/' '_')
  printf '%s\n' "$_dev" > "$_f"
  if [ $# -eq 0 ]; then set -- KEY_VOLUMEUP KEY_VOLUMEDOWN KEY_POWER; fi
  printf '%s\n' "$*" >> "$_f"
}
# fake_stream <devpath> <text>: the lines getevent -lq <devpath> prints
fake_stream() {
  printf '%s\n' "$2" > "$TD/getevent/lq/$(printf '%s' "$1" | tr '/' '_')"
}
# fake_hold <from_ms> <to_ms> <KEY_NAME>: that key is down for that stretch of virtual time (getevent -pl)
fake_hold() {
  printf '%s %s %s\n' "$1" "$2" "$3" >> "$TD/getevent/hold"
}
# fake_service <name>: `service check <name>` answers found
fake_service() { true > "$TD/services/$1"; }

# ---- hooks ------------------------------------------------------------------------------------------------------

# hook_nap <snippet>: replace the on_nap hook; the snippet (sh) sees $1 = the new clock in ms
hook_nap() {
  printf '%s\n' "$1" > "$TD/on_nap"
}
# hook_act <snippet>: replace the on_act hook; $1 = the whole trace line
hook_act() {
  printf '%s\n' "$1" > "$TD/on_act"
}
_hook_n=0
# hook_nap_after <seconds> <snippet>: add to on_nap: run the snippet once when the virtual clock has advanced that far
# from now. The snippet sees $1 (ms) and $ASOFT_TEST_ROOT.
hook_nap_after() {
  _hook_n=$((_hook_n + 1))
  _t=$(awk -v c="$(clock_ms)" -v s="$1" 'BEGIN { printf "%.0f", c + s * 1000 }')
  {
    printf 'if [ ! -e "$ASOFT_TEST_ROOT/.asoft/hk.%s" ] && awk -v a="$1" -v b=%s '"'"'BEGIN { exit !(a + 0 >= b + 0) }'"'"'; then\n' "$_hook_n" "$_t"
    printf '  true > "$ASOFT_TEST_ROOT/.asoft/hk.%s"\n' "$_hook_n"
    printf '%s\n' "$2"
    printf 'fi\n'
  } >> "$TD/on_nap"
}
# hook_act_on <glob> <snippet>: add to on_act: run the snippet at every trace line matching the glob ($1 = the line)
hook_act_on() {
  {
    printf 'case $1 in\n  %s)\n' "$1"
    printf '%s\n' "$2"
    printf '  ;;\nesac\n'
  } >> "$TD/on_act"
}

# ---- the good phone ----------------------------------------------------------------------------------------------

# ph_props <s24|s25>: model properties and Android's service state
ph_props() {
  case ${1:-s25} in
    s24) set_prop ro.product.model SM-S928B; set_prop ro.product.device e3q; set_prop ro.soc.model SM8650 ;;
    *) set_prop ro.product.model SM-S938B; set_prop ro.product.device pa3q; set_prop ro.soc.model SM8750 ;;
  esac
  set_prop sys.boot_completed 1
}

# ph_android_up: Android's framework is running: system_server, zygote, surfaceflinger and the boot-time daemons
ph_android_up() {
  set_prop init.svc.zygote running
  set_prop init.svc.surfaceflinger running
  for _n in vold keystore2 servicemanager hwservicemanager logd lmkd installd; do
    set_prop "init.svc.$_n" running
  done
  add_proc 1500 system_server system_server
  add_proc 1400 zygote64 zygote64
  add_proc 600 surfaceflinger /system/bin/surfaceflinger
  add_proc 410 vold vold
  add_proc 411 keystore2 keystore2
  add_proc 412 servicemanager servicemanager
}

# ph_procs: init's namespace links, boot id and the mount tables (stage and set not mounted anywhere)
ph_procs() {
  put_link 'mnt:[4026531841]' "$T/proc/1/ns/mnt"
  put_link 'mnt:[4026531841]' "$T/proc/self/ns/mnt"
  printf '%s\n' 00000000-0000-4000-8000-000000000001 > "$T/proc/sys/kernel/random/boot_id"
  ph_mountinfo
}
# ph_mountinfo [extra lines...]: init's and this shell's mount table (the same text); extra lines are added to both
ph_mountinfo() {
  {
    printf '%s\n' '22 1 0:19 / / rw - ext4 /dev/root rw'
    printf '%s\n' '100 22 0:50 / /data rw - ext4 /dev/block/dm-9 rw'
    printf '%s\n' '101 22 0:51 / /system ro - ext4 /dev/block/dm-3 ro'
    for _l in "$@"; do printf '%s\n' "$_l"; done
  } > "$T/proc/1/mountinfo"
  cp "$T/proc/1/mountinfo" "$T/proc/self/mountinfo"
}

# ph_tools: stand-ins for the root manager's busybox and resetprop (the busybox lists the required applets)
ph_tools() {
  cat > "$T/data/adb/ksu/bin/busybox" <<'EOF'
#!/bin/sh
if [ "$1" = "--list" ]; then
  for a in sh mount unshare nsenter setsid awk grep sed cat ls; do echo "$a"; done
  exit 0
fi
echo "stand-in busybox: $*"
exit 0
EOF
  chmod 755 "$T/data/adb/ksu/bin/busybox"
  printf '#!/bin/sh\nexit 0\n' > "$T/data/adb/ksu/bin/resetprop"
  chmod 755 "$T/data/adb/ksu/bin/resetprop"
}

# ph_keys: two input devices that together carry the volume keys
ph_keys() {
  fake_keydev /dev/input/event2 KEY_VOLUMEDOWN KEY_VOLUMEUP
  fake_keydev /dev/input/event0 KEY_POWER
}

# ph_battery [capacity [temp [status]]]: defaults 80, 250 (25.0 C), Discharging
ph_battery() {
  printf '%s\n' "${1:-80}" > "$T/sys/class/power_supply/battery/capacity"
  printf '%s\n' "${2:-250}" > "$T/sys/class/power_supply/battery/temp"
  printf '%s\n' "${3:-Discharging}" > "$T/sys/class/power_supply/battery/status"
  printf '%s\n' 0 > "$T/sys/class/power_supply/usb/online"
}

# ph_misc: free space, SELinux, wakelock files, cgroup root, watchdog devices
ph_misc() {
  printf '%s\n' '3000000 4096' > "$TD/statfs"
  printf '%s\n' Enforcing > "$TD/enforce"
  true > "$T/sys/power/wake_lock"
  true > "$T/sys/power/wake_unlock"
  true > "$T/sys/fs/cgroup/cgroup.procs"
  printf '%s\n' 'cpuset cpu io memory pids' > "$T/sys/fs/cgroup/cgroup.controllers"
  true > "$T/dev/watchdog"
  true > "$T/dev/softdog"
  printf '%s\n' /dev/watchdog /dev/softdog > "$TD/chardevs"
  put_file "$T/system/bin/reboot"
  chmod 755 "$T/system/bin/reboot"
}

# ph_stage_dirs: the stage as the setup verb leaves it: stage, bin, logs, view (0700)
ph_stage_dirs() {
  mkdir -p "$STAGE/bin" "$STAGE/logs" "$STAGE/view"
  chmod 700 "$STAGE" "$STAGE/bin" "$STAGE/logs" "$STAGE/view"
}

# Which session / return script the stage gets: the real one when scripts/ has it, else the stub.
# stub_forced_session / stub_forced_return = 1 (set by use_stub_*) force the stub.
stub_forced_session=0
stub_forced_return=0
use_stub_session() { stub_forced_session=1; }
use_stub_return() { stub_forced_return=1; }
session_src() {
  if [ "$stub_forced_session" = 0 ] && [ -f "$SCRIPTS/asoft_session.sh" ]; then
    printf '%s' "$SCRIPTS/asoft_session.sh"
  else
    printf '%s' "$TESTS/stubs/stub_session.sh"
  fi
}
return_src() {
  if [ "$stub_forced_return" = 0 ] && [ -f "$SCRIPTS/asoft_return.sh" ]; then
    printf '%s' "$SCRIPTS/asoft_return.sh"
  else
    printf '%s' "$TESTS/stubs/stub_return.sh"
  fi
}
# session_is_stub / return_is_stub: true when the stage gets the stub
session_is_stub() { [ "$(session_src)" = "$TESTS/stubs/stub_session.sh" ]; }
return_is_stub() { [ "$(return_src)" = "$TESTS/stubs/stub_return.sh" ]; }

# stage_direct: copy the root script, the session script and the return script into bin/ (0700), as setup/put leave them
stage_direct() {
  ph_stage_dirs
  cp "$SCRIPTS/asoft_root.sh" "$STAGE/bin/asoft_root.sh"
  cp "$(session_src)" "$STAGE/bin/asoft_session.sh"
  cp "$(return_src)" "$STAGE/bin/asoft_return.sh"
  chmod 700 "$STAGE/bin/asoft_root.sh" "$STAGE/bin/asoft_session.sh" "$STAGE/bin/asoft_return.sh"
}

# ph_bootpath: bin/boot.path naming a fake apk of this app (the apk file exists too)
ph_bootpath() {
  _apk=/data/app/~~x==/com.asoft.ios-y==/base.apk
  put_file "$T$_apk" apk
  printf '%s\n' "$_apk" > "$STAGE/bin/boot.path"
  chmod 600 "$STAGE/bin/boot.path"
}

# ph_runtime: runtime/ with runtime.json, bin/xnuhost (an arm64 ELF header, executable) and runtime.sha256
ph_runtime() {
  mkdir -p "$STAGE/runtime/bin"
  printf '%s\n' '{"xnuhost":"bin/xnuhost","session_abi":1,"image_formats":["asoft1"]}' > "$STAGE/runtime/runtime.json"
  printf '\177ELF\002\001\001\000\000\000\000\000\000\000\000\000\002\000\267\000' > "$STAGE/runtime/bin/xnuhost"
  printf 'padding of the fake engine\n' >> "$STAGE/runtime/bin/xnuhost"
  chmod 700 "$STAGE/runtime/bin/xnuhost"
  chmod 600 "$STAGE/runtime/runtime.json"
  chmod 700 "$STAGE/runtime" "$STAGE/runtime/bin"
  ph_runtime_sums
}
# ph_runtime_sums: rewrite runtime.sha256 for the files now in runtime/
ph_runtime_sums() {
  (cd "$STAGE/runtime" && find . -type f | sed 's|^\./||' | LC_ALL=C sort | while read -r _f; do sha256sum "$_f"; done) > "$STAGE/runtime.sha256"
  chmod 600 "$STAGE/runtime.sha256"
}
# ph_app: the fake app's folder as Android makes it (mode 0700, the invoking user's), its files/ chain, the Data store
# and bin/app.path naming it
ph_app() {
  mkdir -p "$IMG" "$DATA"
  chmod 700 "$T/data/data" "$APP"
  printf '%s\n' /data/data/com.asoft.ios.dev > "$STAGE/bin/app.path"
  chmod 600 "$STAGE/bin/app.path"
}
# ph_image: image/ with manifest.json and os.img (small), image.sha256 and image.ids
ph_image() {
  mkdir -p "$IMG"
  printf '%s\n' '{"format":"asoft1","version":"27.2","build":"24B119","device":"vphone"}' > "$IMG/manifest.json"
  printf 'a small fake disk image\n' > "$IMG/os.img"
  chmod 600 "$IMG/manifest.json" "$IMG/os.img"
  chmod 700 "$IMG"
  ph_image_sums
}
# ph_image_sums: rewrite image.sha256 and image.ids for the files now in image/
ph_image_sums() {
  (cd "$IMG" && find . -type f | sed 's|^\./||' | LC_ALL=C sort | while read -r _f; do sha256sum "$_f"; done) > "$STAGE/image.sha256"
  (cd "$IMG" && find . -type f | sed 's|^\./||' | LC_ALL=C sort | while read -r _f; do
    printf '%s %s\n' "$(stat -c '%d:%i:%s:%Y' "$_f")" "$_f"
  done) > "$STAGE/image.ids"
  chmod 600 "$STAGE/image.sha256" "$STAGE/image.ids"
}

# good_phone [s24|s25]: a fake phone on which, by the letter of section 5, the preflight passes
good_phone() {
  ph_props "$1"
  ph_procs
  ph_android_up
  ph_tools
  ph_keys
  ph_battery
  ph_misc
  stage_direct
  ph_bootpath
  ph_port "${1:-s25}"
  ph_app
  ph_runtime
  ph_image
}

# ---- running scripts ---------------------------------------------------------------------------------------------

# run_sc <script> [args...]: run a script under the shell with ASOFT_TEST_ROOT=$T and ASOFT_TEST_SH, stdin from
# $RUN_IN (default /dev/null), extra environment from $RUN_ENV ("NAME=value NAME=value", no spaces in values).
# Sets OUT, ERR (text), OUTF, ERRF (files) and RC.
run_sc() {
  _s=$1
  shift
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" $RUN_ENV "$SH" "$_s" "$@" < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  ERR=$(cat "$ERRF")
}
# run_notest <script> [args...]: the same WITHOUT ASOFT_TEST_ROOT (nothing of the fake phone is used except that
# $T/bin comes first in PATH, so a stand-in `id` works). Only for scripts that stop before they touch anything.
run_notest() {
  _s=$1
  shift
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  env PATH="$T/bin:$PATH" $RUN_ENV "$SH" "$_s" "$@" < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  ERR=$(cat "$ERRF")
}
run_root() { run_sc "$STAGE/bin/asoft_root.sh" "$@"; }       # the staged root script
run_session() { run_sc "$STAGE/bin/asoft_session.sh" "$@"; } # the staged session script
run_return() { run_sc "$STAGE/bin/asoft_return.sh" "$@"; }   # the staged return script
run_dev() { run_sc "$SCRIPTS/asoft_dev.sh" "$@"; }           # the dev script from scripts/

# check_answer: OUTF has only answer lines of R-4.2, no CR, exactly one closing line which is last,
# at most 4000 data rows; RC is one of 0 2 3 4 and agrees with the closing line (usage: REFUSED with 3)
check_answer() {
  _bad=$(awk '
    /\r/ { print "CR in line " NR; next }
    /^@@STEP / || /^@@RESULT / { if (length($0) > (/^@@STEP / ? 507 : 509)) print "line " NR " too long"; if (closed) print "line after the closing line: " NR; next }
    /^\| / || $0 == "|" { rows++; if (closed) print "line after the closing line: " NR; next }
    /^@@OK / || /^@@REFUSED / || /^@@FAILED / {
      if (length($0) > (/^@@OK / ? 505 : (/^@@REFUSED / ? 510 : 509))) print "closing line " NR " too long"
      closed++; if (closed > 1) print "second closing line " NR; closing = $0; next }
    { print "bad line " NR ": " $0 }
    END { if (closed != 1) print "closing lines: " closed + 0; if (rows > 4000) print "too many rows" }' "$OUTF")
  [ -z "$_bad" ] || fail "answer format: $_bad${EOL}$(cat "$OUTF")"
  _last=$(tail -n 1 "$OUTF")
  case $_last in
    '@@OK '*) [ "$RC" = 0 ] || fail "closing OK but exit code $RC" ;;
    '@@REFUSED usage:'*) [ "$RC" = 3 ] || fail "usage refusal but exit code $RC" ;;
    '@@REFUSED '*) { [ "$RC" = 2 ] || [ "$RC" = 3 ]; } || fail "refusal but exit code $RC" ;;
    '@@FAILED '*) [ "$RC" = 4 ] || fail "closing FAILED but exit code $RC" ;;
  esac
}
# out_has_line <line>: OUT has exactly this line
out_has_line() {
  grep -qxF -- "$1" "$OUTF"
}
assert_out_line() { # line
  out_has_line "$1" || fail "stdout has no line [$1]:${EOL}$OUT"
}
assert_closing() { # exact closing line
  _l=$(tail -n 1 "$OUTF")
  [ "$_l" = "$1" ] || fail "closing line is [$_l], expected [$1]"
}
assert_closing_kind() { # @@OK | @@REFUSED | @@FAILED (the closing line starts with that)
  _l=$(tail -n 1 "$OUTF")
  case $_l in "$1"*) ;; *) fail "closing line is [$_l], expected it to start with [$1]" ;; esac
}
# out_rows <prefix>: the data rows (without "| ") of the last run that start with the prefix
out_rows() {
  grep -F -- "| $1" "$OUTF" | sed 's/^| //'
}

# ---- the launcher ------------------------------------------------------------------------------------------------

# The app's copy of the root script that the launcher pins (default: scripts/asoft_root.sh).
LAUNCH_ROOT=
# LAUNCH_PRE: shell text put before the launcher text by `launch` (a test's stand-in functions: stat, mkdir, ...)
LAUNCH_PRE=
# launcher_text <verb> [args...]: the launcher text for the fake layout (the app's side: R-3.1 is checked here;
# any argument that is not [A-Za-z0-9][A-Za-z0-9._+,/-]{0,199} makes it fail with status 1)
launcher_text() {
  _args=
  for _a in "$@"; do
    printf '%s\n' "$_a" | grep -Eq '^[A-Za-z0-9][A-Za-z0-9._+,/-]{0,199}$' || return 1
    case $_a in *'
'*) return 1 ;; esac
    _args="$_args '$_a'"
  done
  _args=${_args# }
  _rf=${LAUNCH_ROOT:-$SCRIPTS/asoft_root.sh}
  _uid=$(/usr/bin/id -u)
  _gid=$(/usr/bin/id -g)
  sed -e "s|@STAGE@|$STAGE|g" -e "s|@SH@|$SH|g" -e "s|@PROC@|$T/proc|g" -e "s|@UID@|$_uid|g" \
    -e "s|@OWNER@|$_uid:$_gid|g" -e "s|@SHA256@|$(sha_of "$_rf")|g" -e "s|@BYTES@|$(size_of "$_rf")|g" \
    -e "s|@ARGS@|$_args|g" "$SCRIPTS/asoft_launcher.sh.in"
}
# launch <verb> [args...]: run the launcher text with sh -c, stdin from $RUN_IN, ASOFT_TEST_ROOT set for what it starts.
# Sets OUT ERR OUTF ERRF RC like run_sc. Returns 1 (and RC=1, nothing run) when the text cannot be built.
launch() {
  _lt=$(launcher_text "$@") || { RC=1; OUT=; ERR="launcher text not built"; return 1; }
  if [ -n "$LAUNCH_PRE" ]; then _lt="$LAUNCH_PRE$EOL$_lt"; fi
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" $RUN_ENV "$SH" -c "$_lt" < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  ERR=$(cat "$ERRF")
}
# stage_via_app [session-file [return-file]]: install the scripts the way the app does: the launcher's setup
# installs the root script from standard input, then put for each script and boot.path (default files: session_src, return_src)
stage_via_app() {
  _sf=${1:-$(session_src)}
  _rf=${2:-$(return_src)}
  _saved_in=$RUN_IN
  RUN_IN=${LAUNCH_ROOT:-$SCRIPTS/asoft_root.sh}
  launch setup
  RUN_IN=$_saved_in
  [ "$RC" = 0 ] || fail "app setup failed: $OUT $ERR"
  for _pair in "asoft_session.sh $_sf" "asoft_return.sh $_rf"; do
    _name=${_pair%% *}
    _file=${_pair#* }
    RUN_IN=$_file
    launch put "$_name" "$(size_of "$_file")" "$(sha_of "$_file")"
    RUN_IN=$_saved_in
    [ "$RC" = 0 ] || fail "app put $_name failed: $OUT $ERR"
  done
}

# ---- fixtures for logs --------------------------------------------------------------------------------------------

# make_lines <file> <n> [prefix]: n lines "<prefix><number>" (numbers 1..n)
make_lines() {
  awk -v n="$2" -v p="${3:-line }" 'BEGIN { for (i = 1; i <= n; i++) print p i }' > "$1"
}
