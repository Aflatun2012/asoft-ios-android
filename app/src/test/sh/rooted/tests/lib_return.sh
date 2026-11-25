#!/bin/sh
# lib_return.sh: fixtures for the return script's tests (T-70 to T-88). Sourced after lib.sh.
# POSIX sh only. Names start with ret_ (mine) so they cannot clash with lib.sh or lib_session.sh.
#
# ret_session turns the good phone into "a session is open and healthy": the state a finished
# `--session` leaves behind (section 6), built by hand from the specification. It also installs the
# "world": two hook scripts that make the fake phone react to what the return does (composer and
# surfaceflinger restart, zygote and system_server coming up, am answering, ...). Single behaviours
# of the world are switched off or changed with the ret_* functions below; each ret_break_F<n> makes
# exactly one check of the return fail.
#
# Fixed pids of the open session (all in $T/proc):
#   20001 watcher   20002 20003 key readers   20004 poll   20005 stop loop   20006 feeder   20007 usb watcher
#   20009 engine (= the inner shell after its exec)   20010 20011 20012 guest processes
#   20013 display helper   20014 boot screen          guest namespace mnt:[4026539999]
# After the return's own spawns the next fake pid is 22000 (the guard).

RET_GNS='mnt:[4026539999]'
RET_PIDS_ALL='20001 20002 20003 20004 20005 20006 20007 20009 20010 20011 20012 20013 20014'

# ret_helper_proc <pid> <cmdline-words>: a fake shell helper in init's namespace
ret_helper_proc() {
  add_proc "$1" sh "$2"
}

# ret_set_cmdline <pid> <text>: replace the command line of a fake process
ret_set_cmdline() {
  printf '%s' "$2" > "$T/proc/$1/cmdline"
}

# ret_hooks: the two world scripts and the hooks that run them
ret_hooks() {
  mkdir -p "$TD/world"
  cat > "$TD/world_act.sh" <<'EOF'
# What the fake phone does when the return acts. Sourced by the on_act hook; $1 = the trace line.
T=$ASOFT_TEST_ROOT
D=$T/.asoft
W=$D/world
body=${1#* }
body=${body#* }
if [ -e "$T/data/adb/asoft-ios/control/stop-loop.off" ] && [ ! -e "$D/immortal/20005" ]; then
  rm -rf "$T/proc/20005"
fi
w_mkproc() { # pid comm cmdline [ns]
  mkdir -p "$T/proc/$1/ns" "$T/proc/$1/fd"
  printf '%s\n' "$2" > "$T/proc/$1/comm"
  printf '%s' "$3" > "$T/proc/$1/cmdline"
  printf '%s (%s) S 1 %s 0 0 0\n' "$1" "$2" "$1" > "$T/proc/$1/stat"
  rm -f "$T/proc/$1/ns/mnt"
  ln -s "${4:-mnt:[4026531841]}" "$T/proc/$1/ns/mnt"
}
w_prop() { printf '%s\n' "$2" > "$D/prop/$1"; }
w_swap_sf() {
  [ -e "$W/sf_stuck" ] && return 0
  old=$(head -n 1 "$D/pids/surfaceflinger" 2>/dev/null)
  new=$((${old:-600} + 1))
  [ -n "$old" ] && rm -rf "$T/proc/$old"
  w_mkproc "$new" surfaceflinger /system/bin/surfaceflinger
  printf '%s\n' "$new" > "$D/pids/surfaceflinger"
}
case $body in
  "PROP ctl.restart "*composer*)
    svc=${body#PROP ctl.restart }
    if [ ! -e "$W/composer_stuck" ]; then
      old=$(cat "$D/prop/init.svc_debug_pid.$svc" 2>/dev/null)
      w_prop "init.svc_debug_pid.$svc" $((${old:-900} + 1))
    fi
    w_swap_sf
    ;;
  "PROP ctl.start surfaceflinger"|"PROP ctl.restart surfaceflinger")
    w_swap_sf
    ;;
  "PROP ctl.start zygote")
    if [ ! -e "$W/zygote_stuck" ]; then
      w_prop init.svc.zygote running
      if [ ! -e "$W/no_system_server" ]; then
        w_mkproc 1600 system_server system_server
        printf '%s\n' 1600 > "$D/pids/system_server"
        if [ -e "$W/two_pids_for" ]; then
          w_mkproc 1601 system_server system_server
          printf '%s\n' 1601 >> "$D/pids/system_server"
        fi
      fi
      cat "$D/clock_ms" > "$W/born"
    fi
    ;;
  "PROP ctl.start mediametrics")
    if [ -e "$W/reappear" ]; then w_mkproc 31000 sh "a late guest process" "mnt:[4026539999]"; fi
    ;;
esac
EOF
  cat > "$TD/world_nap.sh" <<'EOF'
# What the fake phone does as virtual time passes. Run by the on_nap hook; $1 = the new clock in ms.
T=$ASOFT_TEST_ROOT
D=$T/.asoft
W=$D/world
any=0
for f in two_pids_for ss_changes_at unlock_at zygote_stops_at; do
  if [ -f "$W/$f" ]; then any=1; fi
done
[ $any = 1 ] || exit 0
born=$(cat "$W/born" 2>/dev/null)
[ -n "$born" ] || exit 0
due() { # file-with-seconds: the virtual time has passed born + seconds
  [ -f "$1" ] || return 1
  awk -v n="$2" -v b="$born" -v s="$(cat "$1")" 'BEGIN { exit !(n + 0 >= b + s * 1000) }'
}
if due "$W/two_pids_for" "$1" && [ -z "$(cat "$W/two_gone" 2>/dev/null)" ]; then
  rm -rf "$T/proc/1601"
  printf '%s\n' 1600 > "$D/pids/system_server"
  true > "$W/two_gone"
fi
if due "$W/ss_changes_at" "$1" && [ ! -e "$W/ss_changed" ]; then
  rm -rf "$T/proc/1600"
  mkdir -p "$T/proc/1601/ns"
  printf '%s\n' system_server > "$T/proc/1601/comm"
  printf '%s' system_server > "$T/proc/1601/cmdline"
  printf '%s\n' 1601 > "$D/pids/system_server"
  true > "$W/ss_changed"
fi
if due "$W/unlock_at" "$1"; then printf '%s\n' RUNNING_UNLOCKED > "$D/am"; fi
if due "$W/zygote_stops_at" "$1"; then printf '%s\n' stopped > "$D/prop/init.svc.zygote"; fi
exit 0
EOF
  hook_act '. "$ASOFT_TEST_ROOT/.asoft/world_act.sh"'
}

# ret_world <switch>...: set world switches (files in .asoft/world): composer_stuck sf_stuck zygote_stuck
# no_system_server reappear
ret_world() {
  for _w in "$@"; do true > "$TD/world/$_w"; done
}
# ret_world_secs <switch> <seconds>: a switch with a number of seconds after system_server's start:
# ss_changes_at unlock_at zygote_stops_at two_pids_for
ret_world_secs() {
  if [ ! -e "$TD/world_nap_on" ]; then
    printf '%s\n' '"$ASOFT_TEST_SH" "$ASOFT_TEST_ROOT/.asoft/world_nap.sh" "$1"' >> "$TD/on_nap"
    true > "$TD/world_nap_on"
  fi
  printf '%s\n' "$2" > "$TD/world/$1"
}
# ret_unlock_at <seconds|never>: am says RUNNING_LOCKED until that many seconds after zygote started
ret_unlock_at() {
  printf '%s\n' RUNNING_LOCKED > "$TD/am"
  if [ "$1" != never ]; then ret_world_secs unlock_at "$1"; fi
}

# ret_services: the services the proofs wait for, and the composer's interface
ret_services() {
  mkdir -p "$TD/services/android.hardware.graphics.composer3.IComposer"
  for _s in vold SurfaceFlinger media.audio_policy media.audio_flinger installd android.hardware.graphics.composer3.IComposer/default; do
    fake_service "$_s"
  done
  mkdir -p "$T/vendor/etc/vintf"
  printf '%s\n' '<hal><name>android.hardware.graphics.composer3</name></hal>' > "$T/vendor/etc/vintf/manifest.xml"
}

# ret_android_props: what Android had at the switch beyond good_phone: the composer, audio, counters, persist
ret_android_props() {
  set_prop init.svc.vendor.qti.hardware.display.composer running
  set_prop init.svc_debug_pid.vendor.qti.hardware.display.composer 900
  set_prop init.svc.audioserver running
  set_prop init.svc.cameraserver running
  set_prop init.svc.perfmond running
  set_prop init.svc.media.tuner running
  set_prop init.svc.adbd running
  set_prop sys.usb.config mtp,adb
  set_prop sys.usb.state mtp,adb
  set_prop persist.sys.usb.config adb
  set_prop persist.sys.timezone Europe/Istanbul
  set_prop persist.sys.language tr
  set_prop crashrecovery.boot_mitigation_count 2
  set_prop crashrecovery.rescue_boot_start 1700
  set_prop sys.rescue_boot_count 1
}

# ret_baseline: control/base/* as the session's step 1 wrote them (R-6.9 to R-6.13), from the phone as it is now
ret_baseline() {
  _b=$STAGE/control/base
  mkdir -p "$_b"
  cat "$T/proc/sys/kernel/random/boot_id" > "$_b/boot_id"
  ret_fake getenforce > "$_b/selinux"
  ret_fake getprop > "$_b/props"
  {
    for _n in vold keystore2 surfaceflinger servicemanager; do
      _p=$(ret_fake pidof "$_n" | tr ' ' ',')
      printf '%s %s\n' "$_n" "${_p:--}"
    done
  } > "$_b/pids"
  awk '{ print $5 }' "$T/proc/1/mountinfo" | LC_ALL=C sort -u > "$_b/mounts"
  mkdir -p "$T/sys/class/backlight/panel0-backlight"
  printf '%s\n' 1200 > "$T/sys/class/backlight/panel0-backlight/brightness"
  printf '%s\n' '/sys/class/backlight/panel0-backlight/brightness 1200' > "$_b/backlight"
  {
    printf '%s\n' '/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2054400 -1'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 300000 -1'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 307200 307200'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 1785600 1785600'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy6/scaling_min_freq 480000 480000'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq 2745600 2745600'
    printf '%s\n' '/sys/kernel/gpu/gpu_max_clock 680000000 903000000'
    printf '%s\n' '/sys/class/kgsl/kgsl-3d0/max_gpuclk 680000000 903000000'
  } > "$_b/clocks"
  while read -r _node _old _new; do
    mkdir -p "$(dirname "$T$_node")"
    printf '%s\n' "$_new" > "$T$_node"
  done < "$_b/clocks"
  {
    printf '%s\n' 'adb=1' 'config=mtp,adb' 'state=mtp,adb' 'persist=adb' 'controller=a600000.dwc3' \
      'udc=a600000.dwc3' 'adbd=running' 'configfs=1' 'repair=0'
  } > "$_b/usb"
  mkdir -p "$T/config/usb_gadget/g1" "$T/sys/class/udc/a600000.dwc3"
  printf '%s\n' a600000.dwc3 > "$T/config/usb_gadget/g1/UDC"
  printf '%s\n' configured > "$T/sys/class/udc/a600000.dwc3/state"
  set_prop sys.usb.controller a600000.dwc3
}

# ret_session_processes: the helpers, the engine and its guests, as a finished --session leaves them
ret_session_processes() {
  _st=$STAGE
  _sc=$_st/bin/asoft_session.sh
  ret_helper_proc 20001 "$BUSYBOX_L setsid $SH $_sc --watch 600"
  ret_helper_proc 20002 "$BUSYBOX_L setsid $SH $_sc --keys /dev/input/event0 20000.1700000000"
  ret_helper_proc 20003 "$BUSYBOX_L setsid $SH $_sc --keys /dev/input/event2 20000.1700000000"
  ret_helper_proc 20004 "$BUSYBOX_L setsid $SH $_sc --keys-poll 20000.1700000000 /dev/input/event0 /dev/input/event2"
  ret_helper_proc 20005 "$BUSYBOX_L setsid $SH $_sc --stop-loop"
  ret_helper_proc 20006 "$BUSYBOX_L setsid $SH $_sc --feed"
  ret_helper_proc 20007 "$BUSYBOX_L setsid $SH $_sc --usb-watch"
  add_proc 20009 xnuhost "/data/runtime/bin/xnuhost --session-abi 1 --mode takeover" "$RET_GNS"
  add_proc 20010 xnuhost-worker "/data/runtime/bin/xnuhost --worker 1" "$RET_GNS"
  add_proc 20011 xnuhost-worker "/data/runtime/bin/xnuhost --worker 2" "$RET_GNS"
  add_proc 20012 launchd "launchd" "$RET_GNS"
  add_proc 20013 oneios-display "$STAGE/runtime/bin/oneios-display --session $_st/session --takeover --wait 60"
  add_proc 20014 app_process "app_process /system/bin com.asoft.ios.RootedBootScreen apk $_st 1800"
  # the engine holds device nodes
  mkdir -p "$T/proc/20009/fd"
  ln -s /dev/kgsl-3d0 "$T/proc/20009/fd/5"
  ln -s /dev/dri/card0 "$T/proc/20009/fd/6"
  ln -s /dev/input/event2 "$T/proc/20009/fd/7"
}

# ret_session: the open, healthy session (state running, framework down) with the world installed.
# Expects a good_phone. Callers may then break one thing (ret_break_*) or change the world.
_ret_session_build() {
  good_phone "$@"
  BUSYBOX_L=$T/data/adb/ksu/bin/busybox
  ret_android_props
  ret_services
  _ctl=$STAGE/control
  mkdir -p "$_ctl/keys" "$STAGE/session/tmp" "$STAGE/logs"
  ret_baseline
  # Android goes down at the stop: zygote and system_server are gone, surfaceflinger stays
  set_prop init.svc.zygote stopped
  rm_proc 1500 system_server
  rm_proc 1400 zygote64
  ret_session_processes
  cat "$T/proc/sys/kernel/random/boot_id" > "$_ctl/boot"
  printf '%s\n' running > "$_ctl/state"
  printf '%s\n' 20000.1700000000 > "$_ctl/keys/session"
  printf '%s\n' UP > "$_ctl/keys/up"
  printf '%s\n' UP > "$_ctl/keys/down"
  printf '%s\n' 20002 20003 20004 > "$_ctl/keys/pids"
  printf '%s\n' 20001 > "$_ctl/watcher.pid"
  printf '%s\n' 20007 > "$_ctl/usb-watch.pid"
  printf '%s\n' 20005 > "$_ctl/stop-loop.pid"
  printf '%s\n' 20006 > "$_ctl/feeder.pid"
  printf '%s\n' 20009 > "$_ctl/inner.pid"
  printf '%s\n' 20013 > "$_ctl/display.pid"
  printf '%s\n' 20014 > "$_ctl/bootscreen.pid"
  printf '%s\n' 20009 > "$_ctl/xnuhost.pid"
  printf '%s\n' "$RET_GNS" > "$_ctl/mntns"
  printf '%s\n' 1699999990 > "$_ctl/stopped"
  printf '%s\n' 1699999991 > "$_ctl/clocks.set"
  printf '%s\n' /dev/watchdog > "$_ctl/softdog_nodes"
  cp "$STAGE/bin/port.conf" "$_ctl/port.conf"
  chmod 600 "$_ctl/port.conf"
  printf '%s\n' 'oneios-display: layer up' 'oneios-display: first frame posted' > "$_ctl/display.log"
  printf '%s\n' 'xnuhost I guest ready: first frame' > "$STAGE/session/xnuhost.log"
  true > "$STAGE/session/ready"
  mkdir -p "$T/sys/fs/cgroup/asoft_session"
  printf '%s\n' 20009 20010 20011 20012 > "$T/sys/fs/cgroup/asoft_session/cgroup.procs"
  true > "$T/sys/fs/cgroup/asoft_session/cgroup.kill"
  printf '%s\n' asoft_session > "$T/sys/power/wake_lock"
  printf '%s\n' 22000 > "$TD/next_pid"
  mkdir -p "$TD/mortal_on_term"
  true > "$TD/mortal_on_term/20009"
  true > "$TD/mortal_on_term/20013"
  chmod 700 "$_ctl" "$_ctl/base" "$_ctl/keys"
  ret_hooks
}

# ret_run [who]: run the return (default caller app); sets OUT ERR RC like run_return
ret_run() {
  run_return "${1:-app}"
}

# ---- reading what the return left ---------------------------------------------------------------

# ret_state: the word of control/state
ret_state() { cat "$STAGE/control/state" 2>/dev/null; }
# ret_outcome: the line of return.outcome
ret_outcome() { cat "$STAGE/return.outcome" 2>/dev/null; }
# ret_boot_id: this phone's boot id
ret_boot_id() { cat "$T/proc/sys/kernel/random/boot_id"; }

# ret_epoch: the virtual clock in seconds
ret_epoch() { awk -v m="$(clock_ms)" 'BEGIN { printf "%d\n", m / 1000 }'; }

# assert_inplace: the return finished in place (exit 0, outcome, state, no restart of the phone)
assert_inplace() {
  assert_rc 0
  assert_match '^inplace [0-9]+ '"$(ret_boot_id)"'$' "$(ret_outcome)" "return.outcome"
  assert_eq returned "$(ret_state)" "control/state"
  assert_no_trace '^PROP sys.powerctl'
  assert_nofile "$STAGE/control/returning.lock"
  assert_nofile "$STAGE/control/return.guard"
  assert_nofile "$STAGE/control/guard.pid"
}

# assert_reboot_procedure <word>: the trace ends with the whole procedure of R-7.39 (steps 2 to 10); when a boot
# screen was up (control/bootscreen.pid), step 1 was done before it: the mark exists and the process was killed
assert_reboot_procedure() {
  _bb=$T/data/adb/ksu/bin/busybox
  trace_body > "$TW/trace.body"
  _want="RUN sync
PROP sys.powerctl reboot,$1
SLEEP 20
RUN sync"
  if [ -x "$T/system/bin/reboot" ]; then _want="$_want
RUN /system/bin/reboot $1"; fi
  _want="$_want
SLEEP 5"
  if [ -x "$_bb" ]; then _want="$_want
RUN $_bb reboot -f"; fi
  _want="$_want
SLEEP 5
WRITE /proc/sys/kernel/sysrq 1
WRITE /proc/sysrq-trigger s
SLEEP 2
WRITE /proc/sysrq-trigger b"
  _n=$(printf '%s\n' "$_want" | wc -l | tr -d ' ')
  _tail=$(tail -n "$_n" "$TW/trace.body")
  [ "$_tail" = "$_want" ] || fail "the trace does not end with the reboot procedure for $1:${EOL}$_tail"
  if [ -f "$STAGE/control/bootscreen.pid" ]; then
    assert_file "$STAGE/control/bootscreen.stop" "step 1 of the procedure: the boot screen was asked to leave"
    _s1=$(grep -n '^RUN sync$' "$TW/trace.body" | head -n 1 | cut -d: -f1)
    _s2=$(grep -n '^SIGNAL KILL 20014$' "$TW/trace.body" | head -n 1 | cut -d: -f1)
    { [ -n "$_s2" ] && [ "$_s2" -lt "$_s1" ]; } || fail "step 1 of the procedure: the boot screen (20014) was not killed before the first sync"
  fi
}

# assert_failsafe_early <F-id> <ERE> <state>: a failsafe that came before the return took its lock (rows F-1, F-25,
# F-26 and the like): FAILSAFE line, outcome, procedure, no wakelock released; the state is the given word
assert_failsafe_early() {
  assert_rc 1 "row $1: exit code"
  assert_out_contains "FAILSAFE: $1"
  assert_match "$2" "$(grep -F 'FAILSAFE:' "$OUTF" | head -n 1)" "the FAILSAFE message for $1"
  assert_match '^failsafe [0-9]+ '"$1" "$(ret_outcome)" "return.outcome"
  assert_reboot_procedure asoft-return-failsafe
  assert_eq "$3" "$(ret_state)" "control/state"
  assert_no_trace '^WRITE /sys/power/wake_unlock'
}

# assert_failsafe <F-id> <ERE>: the return restarted the phone instead (R-7.37): FAILSAFE line, outcome, procedure,
# state still returning, lock and guard kept, no wake_unlock
assert_failsafe() {
  assert_rc 1 "row $1: exit code"
  assert_out_contains "FAILSAFE: $1"
  assert_match "$2" "$(grep -F 'FAILSAFE:' "$OUTF" | head -n 1)" "the FAILSAFE message for $1"
  assert_match '^failsafe [0-9]+ '"$1" "$(ret_outcome)" "return.outcome"
  assert_reboot_procedure asoft-return-failsafe
  assert_eq returning "$(ret_state)" "control/state stays returning"
  assert_dir "$STAGE/control/returning.lock"
  [ -e "$STAGE/control/return.guard" ] || fail "return.guard is gone"
  assert_no_trace '^WRITE /sys/power/wake_unlock'
}

# ---- one function per failsafe row (each makes exactly one check fail) -------------------------

ret_break_F1() { true > "$STAGE/control/state"; }                      # run it as watcher or keys-direct
ret_break_F2() { rm -f "$T/proc/1/ns/mnt"; }
ret_break_F3() { mkdir -p "$TD/immortal"; true > "$TD/immortal/20010"; }
ret_break_F3list() { rm -f "$T/sys/fs/cgroup/asoft_session/cgroup.procs"; }   # the cgroup's task list cannot be read
# ret_break_F4 [file [missing|empty|noline]]: a baseline file that is missing or empty (default base/boot_id missing);
# "noline" takes the keystore2 line out of base/pids
ret_break_F4() {
  case ${2:-missing} in
    missing) rm -f "$STAGE/control/base/${1:-boot_id}" ;;
    empty) true > "$STAGE/control/base/${1:-boot_id}" ;;
    noline) grep -v '^keystore2 ' "$STAGE/control/base/pids" > "$TW/pids.new"; cat "$TW/pids.new" > "$STAGE/control/base/pids" ;;
  esac
}
ret_break_F5() { printf '%s\n' 00000000-0000-4000-8000-0000000000ff > "$STAGE/control/base/boot_id"; }
ret_break_F6() { ph_mountinfo "700 22 0:60 /adb/asoft-ios /data/leaked rw - ext4 /dev/block/dm-9 rw"; }
ret_break_F6unreadable() { rm -f "$T/proc/1/mountinfo"; }
ret_break_F7() { ph_mountinfo "701 22 0:61 / /system/extra rw - tmpfs tmpfs rw"; }
ret_break_F8() { set_pids vold 777; }
ret_break_F9() { set_prop init.svc.logd stopped; }
ret_break_F10() { printf '%s\n' Permissive > "$TD/enforce"; }
ret_break_F11() { mkdir -p "$TD/immortal"; true > "$TD/immortal/20005"; }
ret_break_F12() { set_prop init.svc.zygote running; }
ret_break_F13() { del_prop init.svc.vendor.qti.hardware.display.composer; del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer; }
ret_break_F14() { ret_world composer_stuck; }
ret_break_F15() { rm -f "$T/vendor/etc/vintf/manifest.xml"; true > "$TD/lshal"; }
ret_break_F16() { ret_world sf_stuck; }
ret_break_F16b() { rm -f "$TD/services/SurfaceFlinger"; }            # registered under no name
ret_break_F17() { rm -f "$TD/services/media.audio_policy"; }
ret_break_F18() { ret_world reappear; }
# ret_break_F19 [name]: a service of Proof 2's last list that is not registered (default installd); two of them are
# checked earlier as well (F-16, F-17), so those go away only after that check
ret_break_F19() {
  case ${1:-installd} in
    SurfaceFlinger) hook_act_on '*PROP?ctl.restart?cameraserver*' 'rm -f "$ASOFT_TEST_ROOT/.asoft/services/SurfaceFlinger"' ;;
    media.audio_policy) hook_act_on '*PROP?ctl.restart?wificond*' 'rm -f "$ASOFT_TEST_ROOT/.asoft/services/media.audio_policy"' ;;
    *) rm -f "$TD/services/${1:-installd}" ;;
  esac
}
ret_break_F20() { ret_world zygote_stuck; }
ret_break_F21() { ret_world no_system_server; }
ret_break_F22() { ret_world_secs ss_changes_at 20; }
ret_break_F23() { ret_world_secs zygote_stops_at 10; ret_unlock_at never; }
ret_break_F24() { ret_unlock_at never; }
ret_break_F25() { true > "$TD/no_awk"; rm -f "$T/data/adb/ksu/bin/busybox"; }
ret_break_F25dead() { fx_dead_awk; }                                   # an awk that does nothing
# a grep or an ls that cannot do what the proofs' searches need on /proc (the other uses of both still work)
ret_break_F25grep() {
  _rg=$(command -v grep)
  write_fake grep <<EOS
#!/bin/sh
for a in "\$@"; do if [ "\$a" = -l ]; then exit 1; fi; done
exec $_rg "\$@"
EOS
}
ret_break_F25ls() {
  _rl=$(command -v ls)
  write_fake ls <<EOS
#!/bin/sh
for a in "\$@"; do if [ "\$a" = -l ]; then exit 0; fi; done
exec $_rl "\$@"
EOS
}
ret_break_F26() { mkdir -p "$STAGE/control/stop.lock/return"; }   # a folder where the return's mark goes
ret_break_F26step() { mkdir "$STAGE/control/return.step"; }       # a folder where the step file goes
ret_break_F26watch() { mkdir "$STAGE/control/return.watch"; }     # a folder where the watch file goes
ret_break_F27() { mkdir -p "$TD/spawn_fail"; true > "$TD/spawn_fail/guard"; }   # the guard dies at once: no process, no pid file
ret_break_F27token() { mkdir "$STAGE/control/return.guard"; }     # a folder where the guard's token goes
ret_break_F26lock() { printf x > "$STAGE/control/returning.lock"; }   # a file where the return's lock folder goes

# ret_fake <command> [args...]: run one of the fake phone's commands from the test itself
ret_fake() {
  _c=$1
  shift
  env ASOFT_TEST_ROOT="$T" "$T/bin/$_c" "$@"
}

# ret_outcome_noepoch: the outcome line with its epoch removed (the clock moves on during the reboot procedure)
ret_outcome_noepoch() { ret_outcome | sed 's/^\([a-z]*\) [0-9]* /\1 /'; }

# ret_early: the session ended before it stopped anything (no stopped mark, Android's framework up): the
# return takes the cheap early path (R-7.18) after it has ended the engine and the helpers
ret_early() {
  rm -f "$STAGE/control/stopped"
  set_prop init.svc.zygote running
  add_proc 1500 system_server system_server
}

# assert_early_inplace: the return ended on the early path
assert_early_inplace() {
  assert_rc 0
  assert_match '^inplace [0-9]+ Android was never stopped$' "$(ret_outcome)" "return.outcome"
  assert_eq returned "$(ret_state)" "control/state"
  assert_nofile "$STAGE/control/returning.lock"
  assert_nofile "$STAGE/control/return.guard"
}

# ret_gap_ms <first> <second>: virtual ms between the first trace lines (KIND detail, no anchor) matching each
ret_gap_ms() {
  _g1=$(trace_line "$1" | cut -d' ' -f2)
  _g2=$(trace_line "$2" | cut -d' ' -f2)
  awk -v a="$_g1" -v b="$_g2" 'BEGIN { printf "%d\n", b - a }'
}

# ret_record_watch: copy control/return.watch to .asoft/watch.log at every trace line and every nap
ret_record_watch() {
  hook_act_on '*' 'cat "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/return.watch" >> "$ASOFT_TEST_ROOT/.asoft/watch.log" 2>/dev/null'
  printf '%s\n' 'cat "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/return.watch" >> "$ASOFT_TEST_ROOT/.asoft/watch.log" 2>/dev/null' >> "$TD/on_nap"
}

# ret_session [good_phone args]: the open, healthy session. The first call in a test builds it and keeps a copy of the
# whole fake phone in $TW/tpl; later calls (after ret_reset) copy that back: the same paths, so nothing inside has to
# be made again. A call with arguments (another phone model) always builds.
ret_session() {
  if [ $# -eq 0 ] && [ -d "$TW/tpl" ]; then
    cp -a "$TW/tpl/." "$T/"
    BUSYBOX_L=$T/data/adb/ksu/bin/busybox
    return 0
  fi
  _ret_session_build "$@"
  if [ $# -eq 0 ]; then
    mkdir -p "$TW/tpl"
    cp -a "$T/." "$TW/tpl/"
  fi
}
