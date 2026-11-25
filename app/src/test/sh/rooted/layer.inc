#
# Acting layer (R-9.4 to R-9.6). This text is identical in every script that has
# a LAYER-BEGIN / LAYER-END pair; tools/apply-layer.sh copies it in from layer.inc.
#
# Rule: everything that changes the phone goes through the a_* functions below,
# and every wait goes through nap. On a phone each function does the real thing.
# With ASOFT_TEST_ROOT set (a fake phone, test mode) each one appends a line to
# $TD/trace instead and has the small effects of R-9.4, so that the script's own
# reads see them. Names starting with an underscore belong to this block.
#
# Variables this block sets for the script:
#   TEST       1 in test mode, else 0
#   TR         test root prefix (empty on a phone); every absolute path under
#              /data /proc /sys /dev /system /vendor /config is used as $TR<path>
#   TD         $TR/.asoft, the fake phone's private folder (test mode only)
#   SH         the shell for the script's own children (/system/bin/sh on a phone)
#   STAGE      $TR/data/adb/asoft-ios      STAGE_L  the same without $TR
#   MYUID      the invoking uid                  OWNER_UID  the uid a root's file has
#   BB         the busybox used for mount, setsid, nsenter (set by find_tools or
#              by the script after it copied the busybox); BUSYBOX, RESETPROP:
#              what find_tools found (empty when none)
#   SPAWN_PID  the pid hint of the last a_spawn
# awk: toybox has none (R-1.5). find_tools gives every script an awk: the system's own
# when one is on PATH, else a shell function that runs the busybox's. have_awk tells
# whether there is one at all (a script that must judge things with awk refuses when not).
# Other variables used by callers of this block: V_RUNTIME, V_IMAGE, V_DATA (the real paths the cover
# emulation of a_mount links to where no bind made the entry; app_load sets them, R-14.1).
# app_load (R-14.1) sets APP_L APP PKG APP_UID APP_GID IMG_L IMG DATA_L DATA from bin/app.path.
# port_load (R-15.1) keeps the text of a port.conf (and sets PORT_ERR when it refuses one); port_has, port_get,
# port_list, port_dump and port_node_ok work on that text.

if [ -n "${ASOFT_TEST_ROOT:-}" ]; then
  TEST=1
  TR=${ASOFT_TEST_ROOT%/}
  TD=$TR/.asoft
  SH=${ASOFT_TEST_SH:-/bin/sh}
  PATH=$TR/bin:$PATH
  # busybox ash runs its own applets before it looks at PATH: send the commands that tests fake through $TR/bin
  id() { if [ -x "$TR/bin/id" ]; then "$TR/bin/id" "$@"; else command id "$@"; fi; }
  stat() { if [ -x "$TR/bin/stat" ]; then "$TR/bin/stat" "$@"; else command stat "$@"; fi; }
  pidof() { if [ -x "$TR/bin/pidof" ]; then "$TR/bin/pidof" "$@"; else command pidof "$@"; fi; }
  ps() { if [ -x "$TR/bin/ps" ]; then "$TR/bin/ps" "$@"; else command ps "$@"; fi; }
else
  TEST=0
  TR=
  TD=
  SH=/system/bin/sh
fi
STAGE_L=/data/adb/asoft-ios
STAGE=$TR$STAGE_L
MYUID=$(id -u 2>/dev/null)
MYUID=${MYUID:--1}
if [ $TEST = 1 ]; then OWNER_UID=$MYUID; else OWNER_UID=0; fi
BB=
BUSYBOX=
RESETPROP=
SPAWN_PID=
_AWK_OK=0

# _awk <awk arguments>: the block's own awk calls (the clock, the trace, the number helpers).
# In test mode this is always the real awk command, so that a test which takes awk away
# from the script (the file $TD/no_awk) still has a working virtual clock and trace.
_awk() {
  if [ $TEST = 1 ]; then command awk "$@"; else awk "$@"; fi
}

# have_awk: succeeds when find_tools found an awk (a command or the busybox function)
have_awk() {
  [ "$_AWK_OK" = 1 ]
}

# ---- time ---------------------------------------------------------------

# _ms: the virtual clock in milliseconds (test mode)
_ms() {
  _m1=
  [ -f "$TD/clock_ms" ] && _m1=$(cat "$TD/clock_ms")
  printf '%s' "${_m1:-1700000000000}"
}

# now: epoch seconds (test mode: from the virtual clock)
now() {
  if [ $TEST = 1 ]; then
    _awk -v m="$(_ms)" 'BEGIN { printf "%d\n", m / 1000 }'
  else
    date +%s
  fi
}

# ts: log time stamp "YYYY-MM-DD HH:MM:SS" (real time, also in test mode; add your own space after it)
ts() {
  date '+%Y-%m-%d %H:%M:%S'
}

# nap <seconds>: wait (fractions allowed); test mode: trace, advance the virtual clock, run hooks
nap() {
  if [ $TEST = 0 ]; then
    sleep "$1"
    return 0
  fi
  _tr SLEEP "$1"
  _n1=$(_awk -v c="$(_ms)" -v s="$1" 'BEGIN { printf "%.0f", c + s * 1000 }')
  printf '%s\n' "$_n1" > "$TD/clock_ms"
  if [ -f "$TD/max_ms" ]; then
    _n2=$(cat "$TD/max_ms")
    if _awk -v a="$_n1" -v b="$_n2" 'BEGIN { exit !(a + 0 > b + 0) }'; then
      printf 'TEST TIME LIMIT\n'
      printf 'TEST TIME LIMIT\n' >&2
      exit 99
    fi
  fi
  if [ -f "$TD/on_nap" ]; then "$SH" "$TD/on_nap" "$_n1"; fi
  return 0
}

# ---- trace (test mode) ----------------------------------------------------

# _esc <text>: the text on one line, newlines written as \n
_esc() {
  printf '%s\n' "$1" | _awk 'BEGIN { ORS = "" } { if (NR > 1) printf "\\n"; print }'
}

# _tr <kind> <detail>: append "<seq> <ms> <kind> <detail>" to the trace, then run the on_act hook
_tr() {
  _t1=$(_awk 'END { print NR + 1 }' "$TD/trace" 2>/dev/null)
  _t2=$(_ms)
  _t3="$_t1 $_t2 $1 $2"
  printf '%s\n' "$_t3" >> "$TD/trace"
  if [ -f "$TD/on_act" ]; then "$SH" "$TD/on_act" "$_t3"; fi
  return 0
}

# ---- acting commands -------------------------------------------------------

# a_setprop <name> <value>: setprop
a_setprop() {
  if [ $TEST = 1 ]; then
    _tr PROP "$1 $2"
    case $1 in
      ctl.*|sys.powerctl) ;;
      *) mkdir -p "$TD/prop"; printf '%s\n' "$2" > "$TD/prop/$1" ;;
    esac
    return 0
  fi
  setprop "$1" "$2" >/dev/null 2>&1
}

# a_resetprop <args...>: run resetprop (RESETPROP, found by find_tools) with the args
a_resetprop() {
  if [ $TEST = 1 ]; then
    _tr RESETPROP "$*"
    return 0
  fi
  [ -n "$RESETPROP" ] || return 1
  "$RESETPROP" "$@" >/dev/null 2>&1
}

# a_write <path> <value>: write value (no newline) to a node; path WITHOUT test prefix; may fail (returns 1)
# Test mode: /sys/power/wake_lock gets the value as a line, wake_unlock removes that line (both skipped
# when $TD/no_wakelock_effect exists); a path listed in $TD/write_fail fails; with $TD/write_through
# an existing fake node really receives the value.
a_write() {
  if [ $TEST = 1 ]; then
    _w1=$1
    case $_w1 in /proc/$$/*) _w1=/proc/self/${_w1#/proc/$$/} ;; esac
    _w2=$2
    if [ "$2" = "$$" ]; then _w2=SELF; fi
    case $_w2 in *'
'*) _w2=$(_esc "$_w2") ;; esac
    _tr WRITE "$_w1 $_w2"
    if [ -f "$TD/write_fail" ] && grep -qxF -- "$1" "$TD/write_fail"; then return 1; fi
    case $1 in
      /sys/power/wake_lock)
        [ -e "$TD/no_wakelock_effect" ] && return 0
        { printf '%s\n' "$2" >> "$TR$1"; } 2>/dev/null
        return $?
        ;;
      /sys/power/wake_unlock)
        [ -e "$TD/no_wakelock_effect" ] && return 0
        _w3=$TR/sys/power/wake_lock
        [ -f "$_w3" ] || return 0
        _awk -v v="$2" '$0 != v' "$_w3" > "$_w3.new" && cat "$_w3.new" > "$_w3"
        rm -f "$_w3.new"
        return 0
        ;;
    esac
    if [ -e "$TD/write_through" ] && [ -e "$TR$1" ]; then
      { printf '%s' "$2" > "$TR$1"; } 2>/dev/null
      return $?
    fi
    return 0
  fi
  { printf '%s' "$2" > "$1"; } 2>/dev/null
}

# a_signal <KILL|TERM|...> <pid | -pgid>: signal by name without SIG; the target is 1 to 7 digits with no leading
# zero (after an optional - that means group) and above 1: 0, 1, -0, -1, a longer number and a number with a leading
# zero (a C pid_t could wrap them to 0, 1 or -1) are refused (status 1, nothing traced or sent).
# Test mode: KILL removes $TR/proc/<id> unless $TD/immortal/<id> exists; TERM only when $TD/mortal_on_term/<id> exists.
a_signal() {
  _s3=${2#-}
  case $_s3 in ''|0*|1|*[!0-9]*) return 1 ;; esac
  [ ${#_s3} -le 7 ] || return 1
  if [ $TEST = 1 ]; then
    _s1=$2
    if [ "$2" = "$$" ]; then _s1=SELF; fi
    _tr SIGNAL "$1 $_s1"
    _s2=${2#-}
    if [ "$_s2" = "$$" ]; then return 0; fi
    case $1 in
      KILL) [ -e "$TD/immortal/$_s2" ] || rm -rf "$TR/proc/$_s2" ;;
      TERM) if [ -e "$TD/mortal_on_term/$_s2" ]; then rm -rf "$TR/proc/$_s2"; fi ;;
    esac
    return 0
  fi
  kill "-$1" "$2" 2>/dev/null
}

# a_mount <mount arguments...>: mount through the busybox in BB (else the system's mount)
# Test mode: --move fails when $TD/move_fail exists; each "--bind <source> <stage>/view/<name>" links
# $TD/view/<name> to the source at once (the view is readable from the first bind on, R-6.31 step 7a);
# a --move or --rbind to /data that succeeds completes $TD/view: it adds only the entries a bind did not make
# (links runtime, image, data, session to the places of R-14.1 and our session/, plus empty entries named in $TD/view_leak) and
# never replaces one a bind made, so a session that binds a wrong source stays wrong after the cover.
a_mount() {
  if [ $TEST = 1 ]; then
    _tr MOUNT "$*"
    if [ "$1" = --bind ] && [ $# -eq 3 ]; then
      case $3 in
        "$STAGE_L"/view/?*)
          _m6=${3#"$STAGE_L"/view/}
          case $_m6 in
            */*) ;;
            *) mkdir -p "$TD/view"; rm -f "$TD/view/$_m6"; ln -s "$TR$2" "$TD/view/$_m6" ;;
          esac
          ;;
      esac
    fi
    _m2=; _m3=
    for _m1 in "$@"; do
      case $_m1 in --move|--rbind) _m2=$_m1 ;; esac
      _m3=$_m1
    done
    if [ "$_m2" = --move ] && [ -e "$TD/move_fail" ]; then return 1; fi
    if [ -n "$_m2" ] && [ "$_m3" = /data ]; then
      mkdir -p "$TD/view"
      for _m5 in runtime image data; do
        case $_m5 in
          runtime) _m4=${V_RUNTIME:-$STAGE/runtime} ;;
          image) _m4=${V_IMAGE:-$STAGE/image} ;;
          *) _m4=${V_DATA:-$STAGE/data} ;;
        esac
        if [ ! -e "$TD/view/$_m5" ] && [ ! -L "$TD/view/$_m5" ]; then ln -s "$_m4" "$TD/view/$_m5"; fi
      done
      if [ ! -e "$TD/view/session" ] && [ ! -L "$TD/view/session" ]; then ln -s "$STAGE/session" "$TD/view/session"; fi
      if [ -f "$TD/view_leak" ]; then
        while read -r _m5; do
          if [ -n "$_m5" ] && [ ! -e "$TD/view/$_m5" ] && [ ! -L "$TD/view/$_m5" ]; then true > "$TD/view/$_m5"; fi
        done < "$TD/view_leak"
      fi
    fi
    return 0
  fi
  if [ -n "$BB" ]; then "$BB" mount "$@"; else mount "$@"; fi
}

# cover_path <path>: where a path under /data is looked at after the cover (test mode: inside $TD/view)
cover_path() {
  if [ $TEST = 1 ]; then
    case $1 in
      /data) printf '%s' "$TD/view" ;;
      /data/*) printf '%s' "$TD/view/${1#/data/}" ;;
      *) printf '%s' "$1" ;;
    esac
  else
    printf '%s' "$1"
  fi
}

# view_path <name>: where the view's folder <name> is read from before the cover: <stage>/view/<name> on a
# phone, $TD/view/<name> in test mode (where the binds only exist as links, see a_mount)
view_path() {
  if [ $TEST = 1 ]; then
    printf '%s' "$TD/view/$1"
  else
    printf '%s' "$STAGE/view/$1"
  fi
}

# a_ro_probe <path>: succeeds when a file cannot be created in the folder (the read-only bind holds)
# Test mode: "cannot write" unless a line of $TD/view_rw equals the last segment of the path.
a_ro_probe() {
  if [ $TEST = 1 ]; then
    _tr RUN "ro-probe $1"
    if [ -f "$TD/view_rw" ] && grep -qxF -- "${1##*/}" "$TD/view_rw"; then return 1; fi
    return 0
  fi
  if true > "$1/.asoft-probe" 2>/dev/null; then
    rm -f "$1/.asoft-probe"
    return 1
  fi
  return 0
}

# a_spawn <name> [-I] [-v NAME=VAL]... [-i infile] [-o outfile] [-e errfile] -- cmd args...
#   start a detached job; stdin /dev/null unless -i; stdout and stderr appended to -o (default /dev/null),
#   stderr to -e when given; -I runs it through "env -i" with the -v assignments as its whole
#   environment, -v alone adds them (assignments: no spaces, no glob characters). The files are real paths.
#   name is one of watcher keys poll stop-loop feeder usb-watch inner bootscreen display guard return session.
#   Sets SPAWN_PID (a hint: with setsid it may be a wrapper's pid, R-1.6.7).
#   Test mode: allocates a pid, traces SPAWN, and (unless $TD/spawn_fail/<name>, or $TD/inner_fail for
#   inner) creates $TR/proc/<pid>/{cmdline,comm,ns/mnt} and writes the helper's pid file of R-2.5 (the guard's too).
a_spawn() {
  _p1=$1
  shift
  _p2=/dev/null; _p3=/dev/null; _p4=; _p5=; _p6=0
  while [ $# -gt 0 ]; do
    case $1 in
      -I) _p6=1; shift ;;
      -v) _p5="$_p5 $2"; shift 2 ;;
      -i) _p2=$2; shift 2 ;;
      -o) _p3=$2; shift 2 ;;
      -e) _p4=$2; shift 2 ;;
      --) shift; break ;;
      *) return 2 ;;
    esac
  done
  [ $# -gt 0 ] || return 2
  _p7=$*
  if [ $_p6 = 1 ]; then
    _p7="env -i$_p5 $_p7"
  elif [ -n "$_p5" ]; then
    _p7="${_p5# } $_p7"
  fi
  if [ $TEST = 1 ]; then
    _p8=$(cat "$TD/next_pid" 2>/dev/null)
    _p8=${_p8:-20000}
    printf '%s\n' "$((_p8 + 1))" > "$TD/next_pid"
    SPAWN_PID=$_p8
    _tr SPAWN "$_p1 $_p8 $_p7"
    [ -e "$TD/spawn_fail/$_p1" ] && return 0
    if [ "$_p1" = inner ] && [ -e "$TD/inner_fail" ]; then return 0; fi
    mkdir -p "$TR/proc/$_p8/ns"
    printf '%s' "$_p7" > "$TR/proc/$_p8/cmdline"
    printf '%s\n' sh > "$TR/proc/$_p8/comm"
    ln -s 'mnt:[4026531841]' "$TR/proc/$_p8/ns/mnt"
    case $_p1 in
      watcher) printf '%s\n' "$_p8" > "$STAGE/control/watcher.pid" ;;
      keys|poll) printf '%s\n' "$_p8" >> "$STAGE/control/keys/pids" ;;
      stop-loop) printf '%s\n' "$_p8" > "$STAGE/control/stop-loop.pid" ;;
      feeder) printf '%s\n' "$_p8" > "$STAGE/control/feeder.pid" ;;
      guard) printf '%s\n' "$_p8" > "$STAGE/control/guard.pid" ;;
      usb-watch) printf '%s\n' "$_p8" > "$STAGE/control/usb-watch.pid" ;;
      inner)
        printf '%s\n' "$_p8" > "$STAGE/control/inner.pid"
        printf '%s\n' "$_p8" > "$STAGE/session/xnuhost.pid"
        rm -f "$TR/proc/$_p8/ns/mnt"
        ln -s 'mnt:[4026539999]' "$TR/proc/$_p8/ns/mnt"
        ;;
      session)
        mkdir -p "$STAGE/control"
        cat "$TR/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot" 2>/dev/null
        printf '%s\n' starting > "$STAGE/control/state"
        ;;
    esac
    return 0
  fi
  if [ $_p6 = 1 ]; then
    set -f
    set -- env -i $_p5 "$@"
    set +f
  elif [ -n "$_p5" ]; then
    set -f
    set -- env $_p5 "$@"
    set +f
  fi
  if [ -n "$_p4" ]; then
    "$@" < "$_p2" >> "$_p3" 2>> "$_p4" &
  else
    "$@" < "$_p2" >> "$_p3" 2>&1 &
  fi
  SPAWN_PID=$!
  return 0
}

# a_copy_busybox <from> <to>: copy the root manager's busybox into our stage (real copy, mode 0700);
# test mode also traces "SPAWN busybox-copy <pid> <from> <to>" and fails when $TD/spawn_fail/busybox-copy exists
a_copy_busybox() {
  if [ $TEST = 1 ]; then
    _c1=$(cat "$TD/next_pid" 2>/dev/null)
    _c1=${_c1:-20000}
    printf '%s\n' "$((_c1 + 1))" > "$TD/next_pid"
    _tr SPAWN "busybox-copy $_c1 $1 $2"
    [ -e "$TD/spawn_fail/busybox-copy" ] && return 1
  fi
  cp "$1" "$2" 2>/dev/null && chmod 0700 "$2" 2>/dev/null
}

# a_exec [NAME=VAL]... -- cmd args...: replace this shell by cmd with exactly that environment (exec env -i)
# Test mode: traces "EXEC <cmd args> ENV <NAME=VAL sorted by name>" and ends the script with exit 0.
a_exec() {
  _e1=
  while [ $# -gt 0 ] && [ "$1" != "--" ]; do
    _e1="$_e1 $1"
    shift
  done
  [ $# -gt 0 ] && shift
  if [ $TEST = 1 ]; then
    _e2=$(for _e3 in $_e1; do printf '%s\n' "$_e3"; done | LC_ALL=C sort | tr '\n' ' ')
    _tr EXEC "$* ENV ${_e2% }"
    exit 0
  fi
  set -f
  exec env -i $_e1 "$@"
}

# a_run <cmd args...>: run any other acting command (vdc, wifictl, renice, chown, chcon, ...); output stays the
# caller's. Test mode: a command whose name (first word) is a line of $TD/run_fail is traced and then fails.
a_run() {
  if [ $TEST = 1 ]; then
    _tr RUN "$*"
    if [ -f "$TD/run_fail" ] && grep -qxF -- "$1" "$TD/run_fail"; then return 1; fi
    return 0
  fi
  "$@"
}

# a_sha256 <file>: "<sha-256> <file>" as sha256sum prints it (the stage's lists are made with it). Test mode traces
# "RUN sha256sum <path>" first, so a hook of on_act can change the file after it was looked at (R-14.5, R-14.6).
a_sha256() {
  if [ $TEST = 1 ]; then
    _tr RUN "sha256sum ${1#$TR}"
  fi
  sha256sum "$1" 2>/dev/null
}

# a_run_bg <cmd args...>: the same, in the background with stdin, stdout and stderr on /dev/null (R-1.6.6)
a_run_bg() {
  if [ $TEST = 1 ]; then
    _tr RUN "$*"
    return 0
  fi
  "$@" < /dev/null > /dev/null 2>&1 &
  return 0
}

# a_mkdir <path> / a_rmdir <path>: make or remove one folder under /sys (the session cgroup); give back the
# command's status. Test mode: traces "RUN mkdir <path>" / "RUN rmdir <path>" and really makes / removes the
# folder under the test root.
a_mkdir() {
  if [ $TEST = 1 ]; then
    _tr RUN "mkdir $1"
    mkdir "$TR$1" 2> /dev/null
    return $?
  fi
  mkdir "$1" 2> /dev/null
}
a_rmdir() {
  if [ $TEST = 1 ]; then
    _tr RUN "rmdir $1"
    # a cgroup folder holds its control files and can still be removed: a fake one is removed whole
    [ -d "$TR$1" ] || return 1
    rm -rf "$TR$1"
    return 0
  fi
  rmdir "$1" 2> /dev/null
}

# a_sync: sync in the background, poll for it every 0.2 s for at most 25 rounds, never kill it
# Test mode: traces RUN sync; it "finishes at once" unless $TD/sync_hang exists (then 25 naps).
a_sync() {
  if [ $TEST = 1 ]; then
    _tr RUN sync
    if [ -e "$TD/sync_hang" ]; then
      _y2=0
      while [ $_y2 -lt 25 ]; do nap 0.2; _y2=$((_y2 + 1)); done
    fi
    return 0
  fi
  sync < /dev/null > /dev/null 2>&1 &
  _y1=$!
  _y2=0
  while [ $_y2 -lt 25 ] && [ -d "/proc/$_y1" ]; do
    nap 0.2
    _y2=$((_y2 + 1))
  done
  return 0
}

# a_return <who>: run <stage>/bin/asoft_return.sh <who> as a child and give back its exit status
# Test mode: traces "RUN return <who>"; an executable $TD/return_stub (run with the shell) replaces the return.
a_return() {
  if [ $TEST = 1 ]; then
    _tr RUN "return $1"
    if [ -e "$TD/return_stub" ]; then
      "$SH" "$TD/return_stub" "$1"
      return $?
    fi
  fi
  "$SH" "$STAGE/bin/asoft_return.sh" "$1"
}

# a_reboot <word>: steps 2 to 11 of the reboot procedure (R-7.39); the caller does step 1; never returns
a_reboot() {
  a_sync
  a_setprop sys.powerctl "reboot,$1"
  nap 20
  a_sync
  if [ -x "$TR/system/bin/reboot" ]; then a_run_bg /system/bin/reboot "$1"; fi
  nap 5
  if [ -n "${BB:-$BUSYBOX}" ]; then a_run "${BB:-$BUSYBOX}" reboot -f > /dev/null 2>&1; fi
  nap 5
  a_write /proc/sys/kernel/sysrq 1
  a_write /proc/sysrq-trigger s
  nap 2
  a_write /proc/sysrq-trigger b
  exit 1
}

# ---- reads that every script needs (no effect on the phone) -----------------

# find_tools: set BUSYBOX, RESETPROP (first executable of each list, R-1.5) and BB (= BUSYBOX)
find_tools() {
  BUSYBOX=
  RESETPROP=
  for _f1 in /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$TR$_f1" ] && [ ! -d "$TR$_f1" ]; then BUSYBOX=$TR$_f1; break; fi
  done
  for _f1 in /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop /debug_ramdisk/resetprop /sbin/resetprop; do
    if [ -x "$TR$_f1" ] && [ ! -d "$TR$_f1" ]; then RESETPROP=$TR$_f1; break; fi
  done
  BB=$BUSYBOX
  _find_awk
  return 0
}

# _find_awk: sets _AWK_OK. An awk counts only when it runs: it must print 42 for 6 * 7 (R-1.5). When PATH has no
# awk command that does, and a busybox was found, awk becomes a function that runs the busybox's, again only when
# that one runs. In test mode the file $TD/no_awk makes PATH count as having none.
_find_awk() {
  unset -f awk
  _AWK_OK=0
  if [ $TEST = 0 ] || [ ! -e "$TD/no_awk" ]; then
    _a2=$PATH:
    while [ -n "$_a2" ]; do
      _a3=${_a2%%:*}
      _a2=${_a2#*:}
      if [ -n "$_a3" ] && [ -x "$_a3/awk" ] && [ ! -d "$_a3/awk" ]; then _AWK_OK=1; break; fi
    done
    if [ $_AWK_OK = 1 ] && [ "$(awk 'BEGIN { print 6 * 7 }' 2>/dev/null)" != 42 ]; then _AWK_OK=0; fi
  fi
  if [ $_AWK_OK = 0 ] && [ -n "$BUSYBOX" ]; then
    awk() { "${BB:-$BUSYBOX}" awk "$@"; }
    if [ "$(awk 'BEGIN { print 6 * 7 }' 2>/dev/null)" = 42 ]; then _AWK_OK=1; else unset -f awk; fi
  fi
  return 0
}

# is_roots <path>: R-2.1: not a link, owned by OWNER_UID, no group-write and no other-write bit
is_roots() {
  [ -L "$1" ] && return 1
  _r1=$(stat -c '%u %A' "$1" 2>/dev/null) || return 1
  [ "${_r1%% *}" = "$OWNER_UID" ] || return 1
  _r2=${_r1#* }
  case $_r2 in ?????w*|????????w*) return 1 ;; esac
  return 0
}

# is_apps <path>: R-14.2: not a link and owned by APP_UID (below the app's folder nothing else is checked: the folder
# itself is mode 0700, see app_base_ok). A failed stat is "not the app's". Test mode: a path (as on the phone) that is
# a line of $TD/other_owner (also when the path only leads there through links) has another owner.
is_apps() {
  [ -L "$1" ] && return 1
  [ -n "$APP_UID" ] || return 1
  _q1=$(stat -c '%u' "$1" 2>/dev/null) || return 1
  if [ $TEST = 1 ] && [ -f "$TD/other_owner" ]; then
    _q6=$(readlink -f "$1" 2>/dev/null)
    if grep -qxF -- "${1#$TR}" "$TD/other_owner" || { [ -n "$_q6" ] && grep -qxF -- "${_q6#$TR}" "$TD/other_owner"; }; then _q1=-2; fi
  fi
  [ "$_q1" = "$APP_UID" ]
}

# apps_chain <dir>: every folder from the app's folder down to <dir> (a path under $APP) is a real folder and the app's
apps_chain() {
  _ac1=$APP
  [ -d "$_ac1" ] && [ ! -L "$_ac1" ] && is_apps "$_ac1" || return 1
  [ "$1" != "$APP" ] || return 0
  _ac2=${1#"$APP"/}
  [ "$_ac2" != "$1" ] || return 1
  while [ -n "$_ac2" ]; do
    _ac3=${_ac2%%/*}
    if [ "$_ac3" = "$_ac2" ]; then _ac2=; else _ac2=${_ac2#*/}; fi
    _ac1=$_ac1/$_ac3
    [ -d "$_ac1" ] && [ ! -L "$_ac1" ] && is_apps "$_ac1" || return 1
  done
  return 0
}

# app_load: R-14.1, R-14.4. Reads bin/app.path (a regular file, root's, one of the two package folders) and sets
# APP_L (the folder as the phone names it), APP (with the test prefix), PKG, the places IMG_L IMG DATA_L DATA of the
# image set and the Data store, V_RUNTIME V_IMAGE V_DATA (for the cover emulation) and APP_UID APP_GID (the owner and
# group of the folder; empty when it cannot be read). Fails when there is no usable app.path. Test mode: the file
# $TD/app_uid holds a uid that stands in for the folder's.
app_load() {
  APP_L=
  APP=
  PKG=
  APP_UID=
  APP_GID=
  _al1=$STAGE/bin/app.path
  [ -f "$_al1" ] && [ ! -L "$_al1" ] && is_roots "$_al1" || return 1
  rd1 "$_al1" || return 1
  case $RD in
    /data/data/com.asoft.ios|/data/data/com.asoft.ios.dev) ;;
    *) return 1 ;;
  esac
  APP_L=$RD
  APP=$TR$APP_L
  PKG=${APP_L##*/}
  IMG_L=$APP_L/files/hosted27/image
  DATA_L=$APP_L/files/hosted27/run/data
  IMG=$TR$IMG_L
  DATA=$TR$DATA_L
  V_RUNTIME=$STAGE/runtime
  V_IMAGE=$IMG
  V_DATA=$DATA
  _al2=$(stat -c '%u %g' "$APP" 2>/dev/null) || _al2=
  if [ -n "$_al2" ]; then
    APP_UID=${_al2% *}
    APP_GID=${_al2#* }
  fi
  if [ $TEST = 1 ] && [ -f "$TD/app_uid" ]; then
    rd1 "$TD/app_uid"
    APP_UID=$RD
  fi
  return 0
}

# app_base_ok: R-14.2: /data/data is a real folder owned by uid 0 or 1000 (test mode: or the invoking user) without
# the other-write bit, the app's folder has no group or other permission at all (mode 0700), and the app's uid is in Android's range 10000 to 19999 (test mode: only with $TD/app_uid)
app_base_ok() {
  _ab1=${APP%/*}
  [ -d "$_ab1" ] && [ ! -L "$_ab1" ] || return 1
  _ab2=$(stat -c '%u %A' "$_ab1" 2>/dev/null) || return 1
  case ${_ab2%% *} in 0|1000) ;; *) [ $TEST = 1 ] && [ "${_ab2%% *}" = "$MYUID" ] || return 1 ;; esac
  case ${_ab2#* } in ????????w*) return 1 ;; esac
  [ -d "$APP" ] && [ ! -L "$APP" ] || return 1
  is_apps "$APP" || return 1
  _ab3=$(stat -c '%A' "$APP" 2>/dev/null) || return 1
  case $_ab3 in d???------) ;; *) return 1 ;; esac
  if [ $TEST = 0 ] || [ -f "$TD/app_uid" ]; then
    is_uint "$APP_UID" || return 1
    [ "$APP_UID" -ge 10000 ] && [ "$APP_UID" -le 19999 ] || return 1
  fi
  return 0
}

# is_uint <text>: only digits (at least one); is_int also allows a leading minus
is_uint() {
  case $1 in ''|*[!0-9]*) return 1 ;; esac
  return 0
}
is_int() {
  is_uint "${1#-}"
}

# num_ge <a> <b> / num_gt / num_lt: compare numbers of any size with awk (never shell arithmetic, R-1.6.1)
num_ge() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 >= b + 0) }'; }
num_gt() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 > b + 0) }'; }
num_lt() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 < b + 0) }'; }

# calc <a> <op> <b>: print a+b, a-b, a*b or a/b (op: + - x /) as an integer, computed by awk
calc() {
  _awk -v a="$1" -v o="$2" -v b="$3" 'BEGIN {
    if (o == "+") r = a + b; else if (o == "-") r = a - b; else if (o == "x") r = a * b; else r = a / b
    printf "%.0f\n", r }'
}

# rd1 <file>: first line (no LF) into RD; fails when the file is not a regular file that is no link (a FIFO
# would block the reader, a link could lead elsewhere) or is unreadable. A descriptor under /proc/self/fd/
# is a link by nature and is the one thing read through a link (R-6.31.16): its target must be regular.
rd1() {
  RD=
  case $1 in
    /proc/self/fd/*) ;;
    *) [ ! -L "$1" ] || return 1 ;;
  esac
  [ -f "$1" ] && [ -r "$1" ] || return 1
  { IFS= read -r RD; } 2>/dev/null < "$1"
  return 0
}

# read_state <file>: first line into STATE; when it is empty read once more after 0.1 s (R-1.6.14).
# Fails (and STATE is empty) when the file is missing or still empty.
read_state() {
  STATE=
  [ -f "$1" ] && [ ! -L "$1" ] || return 1
  rd1 "$1"
  STATE=$RD
  if [ -z "$STATE" ]; then
    nap 0.1
    rd1 "$1"
    STATE=$RD
  fi
  [ -n "$STATE" ]
}

# pid_alive <pid>: /proc/<pid> exists
pid_alive() {
  [ -d "$TR/proc/$1" ]
}

# ns_of <pid>: the text of /proc/<pid>/ns/mnt ("mnt:[n]"), empty when unreadable
ns_of() {
  readlink "$TR/proc/$1/ns/mnt" 2>/dev/null
}

# cmdline_of <pid>: the command line with NUL turned into spaces (cat into tr, R-1.6.5)
cmdline_of() {
  cat "$TR/proc/$1/cmdline" 2>/dev/null | tr '\0' ' '
}

# proc_has <pid> <text>: the process's command line contains the text (R-1.6.8)
proc_has() {
  _h1=$(cmdline_of "$1")
  case $_h1 in *"$2"*) return 0 ;; esac
  return 1
}

# kill_by_file <pidfile> <text> [group]: SIGKILL every pid listed in the file (one per line) whose
# command line contains the text; with "group" the process group (-pid) first; a missing file or
# process is no error (R-7.31)
kill_by_file() {
  [ -f "$1" ] || return 0
  while read -r _k1 _k2; do
    is_uint "$_k1" || continue
    pid_alive "$_k1" || continue
    proc_has "$_k1" "$2" || continue
    if [ "${3:-}" = group ]; then a_signal KILL "-$_k1"; fi
    a_signal KILL "$_k1"
  done < "$1"
  return 0
}

# ---- the port file (port.conf) ------------------------------------------------------------------------
# Lines "key=value" and nothing else; the phone's own names (nodes, services, packages) come from this file and
# from nowhere else. It is read here, never sourced or evaluated. port_load keeps the text of a good file in
# _PORT_TXT; port_has, port_get and port_list read it. Status of port_load: 0 loaded; 1 not a regular file;
# 2 the text breaks a rule, and PORT_ERR then says "line N: why" (or what is wrong with the file as a whole).
# After a failure nothing is kept. The rules: at most 8192 bytes and 120 lines; every line ends with a line feed;
# a key is <table>.<name> of a-z 0-9 _ (both start with a letter) and is there once; a value is empty or at most
# 600 characters of A-Z a-z 0-9 _ . / : @ + , - without .. or //; a whole line is at most 650 characters.
_PORT_TXT=
_PORT_NL='
'
PORT_ERR=
port_load() {
  _PORT_TXT=
  PORT_ERR=
  if [ ! -f "$1" ] || [ -L "$1" ] || [ ! -r "$1" ]; then
    PORT_ERR="not a readable regular file"
    return 1
  fi
  # a NUL byte becomes a ? (no key or value may hold one); the x keeps the last line feeds
  _pk_t=$(head -c 8194 < "$1" 2> /dev/null | tr '\0' '?'; printf x)
  _pk_t=${_pk_t%x}
  if [ ${#_pk_t} -gt 8192 ]; then
    PORT_ERR="the file is longer than 8192 bytes"
    return 2
  fi
  if [ -z "$_pk_t" ]; then
    PORT_ERR="the file is empty"
    return 2
  fi
  case $_pk_t in
    *"$_PORT_NL") ;;
    *) PORT_ERR="the last line does not end with a line feed"; return 2 ;;
  esac
  _pk_n=0
  _pk_seen=$_PORT_NL
  _pk_rest=$_pk_t
  while [ -n "$_pk_rest" ]; do
    _pk_n=$((_pk_n + 1))
    _pk_l=${_pk_rest%%"$_PORT_NL"*}
    _pk_rest=${_pk_rest#*"$_PORT_NL"}
    if [ $_pk_n -gt 120 ]; then PORT_ERR="line $_pk_n: more than 120 lines"; return 2; fi
    if [ -z "$_pk_l" ]; then PORT_ERR="line $_pk_n: an empty line"; return 2; fi
    if [ ${#_pk_l} -gt 650 ]; then PORT_ERR="line $_pk_n: longer than 650 characters"; return 2; fi
    case $_pk_l in
      *=*) ;;
      *) PORT_ERR="line $_pk_n: not key=value"; return 2 ;;
    esac
    _pk_k=${_pk_l%%=*}
    _pk_v=${_pk_l#*=}
    case $_pk_k in
      ''|*[!a-z0-9_.]*) PORT_ERR="line $_pk_n: a character in the key that is not a-z, 0-9, _ or ."; return 2 ;;
      *.*.*|*.) PORT_ERR="line $_pk_n: the key is not <table>.<name>"; return 2 ;;
      [a-z]*.[a-z]*) ;;
      *) PORT_ERR="line $_pk_n: the key is not <table>.<name>"; return 2 ;;
    esac
    if [ ${#_pk_v} -gt 600 ]; then PORT_ERR="line $_pk_n: the value is longer than 600 characters"; return 2; fi
    case $_pk_v in
      *[!A-Za-z0-9_./:@+,-]*) PORT_ERR="line $_pk_n: a character in the value that is not A-Z a-z 0-9 _ . / : @ + , -"; return 2 ;;
      *..*|*//*) PORT_ERR="line $_pk_n: .. or // in the value"; return 2 ;;
    esac
    case $_pk_seen in
      *"$_PORT_NL$_pk_k$_PORT_NL"*) PORT_ERR="line $_pk_n: the key $_pk_k is there twice"; return 2 ;;
    esac
    _pk_seen=$_pk_seen$_pk_k$_PORT_NL
  done
  _PORT_TXT=${_pk_t%"$_PORT_NL"}
  return 0
}

# port_has <key>: the key is in the loaded file (an empty value counts); port_get <key>: its value, nothing when the
# key is not there. A key that is not there means the same as an empty one to the scripts: that feature is skipped.
port_has() {
  case $_PORT_NL$_PORT_TXT$_PORT_NL in
    *"$_PORT_NL$1="*) return 0 ;;
  esac
  return 1
}
port_get() {
  port_has "$1" || return 0
  _pk_g=$_PORT_NL$_PORT_TXT$_PORT_NL
  _pk_g=${_pk_g#*"$_PORT_NL$1="}
  printf '%s' "${_pk_g%%"$_PORT_NL"*}"
}

# port_list <key>: the items of a list value, one per line (an empty item is left out)
port_list() {
  _pk_i=$(port_get "$1")
  while [ -n "$_pk_i" ]; do
    if [ -n "${_pk_i%%,*}" ]; then printf '%s\n' "${_pk_i%%,*}"; fi
    case $_pk_i in
      *,*) _pk_i=${_pk_i#*,} ;;
      *) _pk_i= ;;
    esac
  done
}

# port_dump: the loaded text as the file had it (what is copied to the places that read it later)
port_dump() {
  printf '%s\n' "$_PORT_TXT"
}

# port_node_ok <value> <dir> <depth>: the value is <dir>/ followed by exactly <depth> names (a role's shape: a node
# of a written kind is looked at before its first write). A name is A-Z a-z 0-9 _ . - and not . or ..; no // and no
# last /.
port_node_ok() {
  case $1 in
    *//*|*/) return 1 ;;
  esac
  case $1 in
    "$2"/?*) ;;
    *) return 1 ;;
  esac
  _pk_r=${1#"$2"/}
  _pk_c=0
  while [ -n "$_pk_r" ]; do
    _pk_s=${_pk_r%%/*}
    case $_pk_r in
      */*) _pk_r=${_pk_r#*/} ;;
      *) _pk_r= ;;
    esac
    case $_pk_s in
      ''|.|..|*..*|*[!A-Za-z0-9_.-]*) return 1 ;;
    esac
    _pk_c=$((_pk_c + 1))
  done
  [ "$_pk_c" = "$3" ]
}
