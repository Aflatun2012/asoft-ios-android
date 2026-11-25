#!/bin/sh
# lib_session.sh: fixtures and helpers for the tests of the session script (T-06, T-25 to T-27, T-36 to T-55).
# POSIX sh; loaded by run.sh after lib.sh. Names start with ss_, pf_ or sess_ to stay clear of the other libraries.

# ---- the phone for the session script ------------------------------------------------------------------

# ph_app_process: a fake app_process (the boot screen's launcher)
ph_app_process() {
  put_file "$T/system/bin/app_process" "app_process"
  chmod 755 "$T/system/bin/app_process"
}

# ph_watchdog_fds: system_server (pid 1500) holds Samsung's software watchdog open
ph_watchdog_fds() {
  mkdir -p "$T/proc/1500/fd"
  put_link /dev/watchdog "$T/proc/1500/fd/3"
  put_link /dev/null "$T/proc/1500/fd/4"
}

# ph_clocks: the clock limits, the GPU and the backlight of a phone, as R-6.10 reads them
ph_clocks() {
  _cl=$T/sys/devices/system/cpu/cpufreq_limit
  put_file "$_cl/cpufreq_max_limit" 2265600
  put_file "$_cl/cpufreq_min_limit" -1
  put_file "$_cl/limit_stat" "stat line"
  for _pol in policy0 policy6; do
    _pd=$T/sys/devices/system/cpu/cpufreq/$_pol
    put_file "$_pd/cpuinfo_min_freq" 307200
    put_file "$_pd/cpuinfo_max_freq" 3532800
    put_file "$_pd/scaling_min_freq" 400000
    put_file "$_pd/scaling_max_freq" 2745600
  done
  put_file "$T/sys/kernel/gpu/gpu_max_clock" 600
  put_file "$T/sys/kernel/gpu/gpu_freq_table" "220 300 450 903 600"
  put_file "$T/sys/class/kgsl/kgsl-3d0/max_gpuclk" 700000000
  put_file "$T/sys/class/kgsl/kgsl-3d0/gpu_available_frequencies" "300000000 900000000 700000000"
  put_file "$T/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel" 2
  put_file "$T/sys/class/backlight/panel0-backlight/brightness" 1234
}

# ph_display: the runtime has a display helper (a regular executable file of the set)
ph_display() {
  put_file "$STAGE/runtime/bin/oneios-display" "display"
  chmod 700 "$STAGE/runtime/bin/oneios-display"
  ph_runtime_sums
}

# fx_dead_awk: no awk that runs (R-1.5): PATH counts as having none and the busybox lists the awk applet but its awk
# does nothing. The scripts' own awk calls still work (the PC's awk stands behind them), only have_awk says no.
fx_dead_awk() {
  cat > "$T/data/adb/ksu/bin/busybox" <<'EOS'
#!/bin/sh
if [ "$1" = --list ]; then for a in sh mount unshare nsenter setsid awk grep sed cat ls; do echo "$a"; done; exit 0; fi
exit 0
EOS
  chmod 755 "$T/data/adb/ksu/bin/busybox"
  true > "$TD/no_awk"
}

# sess_stub: the return is a stub that notes its argument in .asoft/return_calls
sess_stub() {
  cat > "$TD/return_stub" <<'EOF'
printf '%s\n' "$1" >> "$ASOFT_TEST_ROOT/.asoft/return_calls"
exit 0
EOF
}

# sess_reset: an empty fake phone again (for a test that builds several phones one after another)
sess_reset() {
  rm -rf "$T"
  mkdir -p "$T"
  new_phone
}

# sess_phone [s24|s25]: a good phone on which the whole session timeline can run: a boot screen, a watchdog,
# clocks, a display helper, USB debugging on, the return stubbed, and system_server gone as soon as zygote is stopped
sess_phone() {
  good_phone "$@"
  ph_app_process
  ph_watchdog_fds
  ph_clocks
  ph_display
  set_prop sys.usb.config mtp,adb
  set_prop sys.usb.state mtp,adb
  set_prop init.svc.adbd running
  sess_stub
}

# sess_quick_stop: system_server is gone as soon as zygote is stopped (the wait of step 3 then takes no rounds)
sess_quick_stop() {
  hook_act_on '*PROP\ ctl.stop\ zygote' 'rm -f "$ASOFT_TEST_ROOT/.asoft/pids/system_server"'
}

# SESS_ARGS: the arguments of a normal --session run
SESS_ARGS="bin/xnuhost 1 full 600"

# run_sess [args]: run the staged session script's --session (default arguments)
run_sess() {
  if [ $# -eq 0 ]; then set -- $SESS_ARGS; fi
  run_session --session "$@"
}

# trace_snaps: the file where hooks note what they saw
sess_snaps() { printf '%s' "$TD/snaps"; }

# hook_snap <file-or-state-expression>: at every trace line note "<line>|<Y/N of a path>|<state>"
# $1 = a path under the stage's control/ whose existence is noted
hook_snap() {
  hook_act "printf '%s|%s|%s\\n' \"\$1\" \"\$([ -e \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/$1\" ] && echo Y || echo N)\" \"\$(cat \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state\" 2>/dev/null)\" >> \"\$ASOFT_TEST_ROOT/.asoft/snaps\""
}

# snap_at <ERE>: the first note whose trace line matches (trace line without number and time) -> "Y|state"
snap_at() {
  awk -F'|' -v p="$1" '{ l = $1; sub(/^[0-9]+ [0-9]+ /, "", l); if (l ~ p) { print $2 "|" $3; exit } }' "$TD/snaps"
}

# a fake timeout that notes how it was called (bound and command) in .asoft/timeout_calls, then either runs the
# command or, with the argument "hang", answers like a command that ran out of time (status 124, no output).
# When the file .asoft/timeout_via_sh exists the command is a fake engine that only the system shell can run.
sess_fake_timeout() {
  write_fake timeout <<'EOF2'
#!/bin/sh
printf '%s %s\n' "$1" "$2" >> "$ASOFT_TEST_ROOT/.asoft/timeout_calls"
if [ -e "$ASOFT_TEST_ROOT/.asoft/timeout_hang" ] && [ "$2" = "$(cat "$ASOFT_TEST_ROOT/.asoft/timeout_hang")" ]; then exit 124; fi
shift
if [ -e "$ASOFT_TEST_ROOT/.asoft/timeout_via_sh" ]; then exec /bin/sh "$@"; fi
exec "$@"
EOF2
}

# ---- the inner shell ---------------------------------------------------------------------------------------

# inner_phone: a phone on which --inner can run in the foreground: its own mount namespace differs from init's, a
# control state "starting", a busybox copy in the stage
inner_phone() {
  sess_reset
  sess_phone
  put_link 'mnt:[4026539999]' "$T/proc/self/ns/mnt"
  mkdir -p "$STAGE/control" "$STAGE/session"
  printf '%s\n' starting > "$STAGE/control/state"
  cp "$STAGE/bin/port.conf" "$STAGE/session/port.conf"
  chmod 600 "$STAGE/session/port.conf"
  cp "$T/data/adb/ksu/bin/busybox" "$STAGE/bin/busybox"
  chmod 700 "$STAGE/bin/busybox"
}

run_inner() {
  run_session --inner "${1:-bin/xnuhost}" "${2:-full}"
}

# ---- the preflight ----------------------------------------------------------------------------------------------

PF_ARGS="bin/xnuhost 1 full"

# run_pf: the staged session script's --preflight with PF_ARGS
run_pf() {
  # shellcheck disable=SC2086
  run_session --preflight $PF_ARGS
}

# pf_fresh: a new good phone (the test's folder emptied first), default arguments, no extra environment
pf_fresh() {
  rm -rf "$T"
  mkdir -p "$T"
  new_phone
  good_phone
  PF_ARGS="bin/xnuhost 1 full"
  RUN_ENV=
}

# pf_big_image <size>: image/os.img is a sparse file of that many bytes, listed with a made-up checksum
# (it is never read when the size is 67108864 or more); manifest.json is hashed for real
pf_big_image() {
  rm -f "$IMG/os.img"
  true > "$IMG/os.img"
  truncate -s "$1" "$IMG/os.img"
  chmod 600 "$IMG/os.img"
  {
    (cd "$IMG" && sha256sum manifest.json)
    printf '%064d  os.img
' 0
  } > "$STAGE/image.sha256"
  (cd "$IMG" && for _f in manifest.json os.img; do printf '%s %s
' "$(stat -c '%d:%i:%s:%Y' "$_f")" "$_f"; done) > "$STAGE/image.ids"
}

# pf_keep_mtime <file> <command...>: run the command (which changes the file's content in place) and put the
# modification time back
pf_keep_mtime() {
  _pk=$1
  shift
  _mt=$(stat -c %Y "$_pk")
  "$@"
  touch -d "@$_mt" "$_pk"
}

# pf_poke <file> [offset]: change one byte of a file in place, same size
pf_poke() {
  printf 'Z' | dd of="$1" bs=1 seek="${2:-0}" count=1 conv=notrunc 2> /dev/null
}

# pf_fault <id>: break the good phone in one way (some faults change PF_ARGS or RUN_ENV). Returns 1 for an unknown id.
pf_fault() {
  case $1 in
    model) set_prop ro.product.model SM-G991B ;;
    nomodel) del_prop ro.product.model ;;
    device) set_prop ro.product.device e3q ;;
    soc) set_prop ro.soc.model SM8650 ;;
    abi) PF_ARGS="bin/xnuhost 2 full" ;;
    notlisted) PF_ARGS="bin/other 1 full" ;;
    notexec) chmod 600 "$STAGE/runtime/bin/xnuhost" ;;
    notelf)
      printf 'plain text, not a program\n' > "$STAGE/runtime/bin/xnuhost"
      chmod 700 "$STAGE/runtime/bin/xnuhost"
      ph_runtime_sums
      ;;
    notarm)
      printf '\177ELF\002\001\001\000\000\000\000\000\000\000\000\000\002\000\076\000padding\n' > "$STAGE/runtime/bin/xnuhost"
      chmod 700 "$STAGE/runtime/bin/xnuhost"
      ph_runtime_sums
      ;;
    rtchanged) printf 'more\n' >> "$STAGE/runtime/runtime.json" ;;
    rtunlisted) put_file "$STAGE/runtime/extra.txt" extra; chmod 600 "$STAGE/runtime/extra.txt" ;;
    rtlink) put_link /etc/passwd "$STAGE/runtime/bin/link" ;;
    rtlistedlink)
      rm -f "$STAGE/runtime/runtime.json"
      put_link /etc/hostname "$STAGE/runtime/runtime.json"
      ;;
    rtgroupw) chmod 660 "$STAGE/runtime/runtime.json" ;;
    rtnojson) grep -v 'runtime.json' "$STAGE/runtime.sha256" > "$TW/l"; cat "$TW/l" > "$STAGE/runtime.sha256" ;;
    rtmalformed) printf 'this line is not a checksum\n' >> "$STAGE/runtime.sha256" ;;
    rtdirwrite) mkdir "$STAGE/runtime/sub"; chmod 770 "$STAGE/runtime/sub" ;;
    rtnolist) rm -f "$STAGE/runtime.sha256" ;;
    rtemptylist) true > "$STAGE/runtime.sha256" ;;
    noruntime) rm -rf "$STAGE/runtime" ;;
    noimage) rm -rf "$IMG" ;;
    setgroupw) chmod 770 "$STAGE/runtime" ;;
    datalink) rm -rf "$DATA"; ln -s /tmp "$DATA" ;;
    imgid) touch -d '2001-01-01 00:00:00' "$IMG/os.img" ;;
    imgsmall) pf_keep_mtime "$IMG/os.img" pf_poke "$IMG/os.img" ;;
    imgunlisted) put_file "$IMG/extra.img" extra; chmod 600 "$IMG/extra.img" ;;
    imgnoids) rm -f "$STAGE/image.ids" ;;
    imgnoid) grep -v 'os.img' "$STAGE/image.ids" > "$TW/l"; cat "$TW/l" > "$STAGE/image.ids" ;;
    nobb) rm -f "$T/data/adb/ksu/bin/busybox" ;;
    bbapplet)
      printf '#!/bin/sh\nif [ "$1" = "--list" ]; then for a in sh mount unshare nsenter setsid grep sed; do echo "$a"; done; exit 0; fi\nexit 0\n' > "$T/data/adb/ksu/bin/busybox"
      ;;
    noresetprop) rm -f "$T/data/adb/ksu/bin/resetprop" ;;
    nsdiffer) put_link 'mnt:[4026539999]' "$T/proc/self/ns/mnt" ;;
    notboot) set_prop sys.boot_completed 0 ;;
    nozygote) set_prop init.svc.zygote stopped ;;
    nosystemserver) rm_proc 1500 system_server ;;
    nosf) set_prop init.svc.surfaceflinger stopped ;;
    mountstage) ph_mountinfo '300 100 0:60 /adb/asoft-ios/view /data/adb/asoft-ios/view rw - tmpfs tmpfs rw' ;;
    mountset) ph_mountinfo '300 100 0:60 / /data/data/com.asoft.ios.dev/files/hosted27/run rw - tmpfs tmpfs rw' ;;
    mountroot) ph_mountinfo '300 100 0:60 /local/tmp/oneios/image /somewhere rw - ext4 /dev/x rw' ;;
    stateopen)
      mkdir -p "$STAGE/control"
      cat "$T/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot"
      printf 'running\n' > "$STAGE/control/state"
      ;;
    staterecord)
      mkdir -p "$STAGE/control"
      add_proc 700 xnuhost xnuhost 'mnt:[4026539999]'
      printf '700\n' > "$STAGE/control/xnuhost.pid"
      printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
      ;;
    cgroupleft)
      add_proc 701 xnuhost xnuhost
      mkdir -p "$T/sys/fs/cgroup/asoft_session"
      printf '701\n' > "$T/sys/fs/cgroup/asoft_session/cgroup.procs"
      ;;
    nogetevent) rm -f "$T/bin/getevent" ;;
    novolup) rm -rf "$TD/getevent/dev"; mkdir -p "$TD/getevent/dev"; fake_keydev /dev/input/event2 KEY_VOLUMEDOWN KEY_POWER ;;
    novoldown) rm -rf "$TD/getevent/dev"; mkdir -p "$TD/getevent/dev"; fake_keydev /dev/input/event2 KEY_VOLUMEUP KEY_POWER ;;
    battlow) ph_battery 29 250 Discharging ;;
    battcharging) ph_battery 29 250 Charging ;;
    battfull) ph_battery 29 250 Full ;;
    batt30) ph_battery 30 250 Discharging ;;
    battunread) rm -f "$T/sys/class/power_supply/battery/capacity" ;;
    batttempbad) printf 'warm\n' > "$T/sys/class/power_supply/battery/temp" ;;
    temp420) ph_battery 80 420 ;;
    temp419) ph_battery 80 419 ;;
    tempneg) ph_battery 80 -50 ;;
    free1) printf '2147483647 1\n' > "$TD/statfs" ;;
    free2) printf '2147483648 1\n' > "$TD/statfs" ;;
    free3) printf '3000000 4096\n' > "$TD/statfs" ;;
    nolockw) chmod 444 "$T/sys/power/wake_lock" ;;
    notick) RUN_ENV="ASOFT_APP=1" ;;
    tick) RUN_ENV="ASOFT_APP=1 ASOFT_ACK=1" ;;
    render) PF_ARGS="bin/xnuhost 1 half" ;;
    *) return 1 ;;
  esac
  return 0
}
