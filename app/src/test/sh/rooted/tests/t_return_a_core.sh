#!/bin/sh
# t_return_a_core.sh: T-70 to T-76, the return's main path, early exits and locks.

# ret_reset: start over with a fresh fake phone inside the same test (for tests that loop)
ret_reset() {
  rm -rf "${T:?}"/* "${T:?}"/.[!.]*
  new_phone
}

# assert_trace_has_none_clock: no clock node was written
assert_trace_has_none_clock() {
  assert_no_trace '^WRITE /sys/(devices|kernel|class/kgsl)/'
}

# assert_trace_has_cgroup_kills <n>: at least n writes to the session cgroup's kill switch
assert_trace_has_cgroup_kills() {
  _k=$(trace_count '^WRITE /sys/fs/cgroup/asoft_session/cgroup.kill 1$')
  [ "$_k" -ge "$1" ] || fail "only $_k writes to cgroup.kill, expected at least $1"
}

# ret_naps_before <ERE> <sleep text>: how many SLEEP lines of that text come before the first trace line matching ERE
ret_naps_before() {
  trace_body | awk -v stop="$1" -v want="SLEEP $2" '
    $0 ~ stop { exit }
    $0 == want { n++ }
    END { print n + 0 }'
}

test_T70() {
  for _who in app watcher keys-direct manual switch-failed; do
    ret_reset
    ret_session
    hook_act_on '*WRITE?/sys/power/wake_unlock?asoft_return*' 'cat "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state" > "$ASOFT_TEST_ROOT/.asoft/state.at_unlock"'
    # where bootscreen.stop is made: after the kills, before the first backlight write; and before the boot screen's own kill
    _snap='if [ -e "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/bootscreen.stop" ]; then echo present; else echo absent; fi'
    hook_act_on '*SIGNAL?KILL?20012*' "$_snap > \"$TD/bs.at_last_kill\""
    hook_act_on '*SIGNAL?KILL?20014*' "$_snap > \"$TD/bs.at_own_kill\""
    hook_act_on '*brightness?1200*' "$_snap > \"$TD/bs.at_backlight\""
    if [ "$_who" = app ]; then ret_record_watch; fi
    ret_run "$_who"
    if [ "$_who" = app ]; then
      # the step limits the guard works from (R-7.4): 90 45 120 45 290
      for _w in '90 end the session' '45 Proof 1: no trace of the session remains' '120 Proof 2: display and services' \
        '45 Android in place' '290 Proof 3: system_server'; do
        assert_grep "$TD/watch.log" "^$_w\$" "return.watch said '$_w'"
      done
    fi
    assert_inplace
    assert_out_contains "return to Android, asked by $_who; state 'running'"
    assert_trace_order \
      '^SIGNAL KILL -20002$' \
      '^SIGNAL KILL 20001$' \
      '^SIGNAL TERM 20009$' \
      '^SIGNAL KILL 20010$' \
      '^WRITE /sys/class/backlight/panel0-backlight/brightness 1200$' \
      '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 680000000$' \
      '^WRITE /sys/kernel/gpu/gpu_max_clock 680000000$' \
      '^WRITE /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq 2745600$' \
      '^WRITE /sys/devices/system/cpu/cpufreq/policy6/scaling_min_freq 480000$' \
      '^WRITE /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 1785600$' \
      '^WRITE /sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 307200$' \
      '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 300000$' \
      '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2054400$' \
      '^RESETPROP -n crashrecovery.boot_mitigation_count 2$' \
      '^RESETPROP -n sys.rescue_boot_count 0$' \
      '^PROP ctl.restart vendor.qti.hardware.display.composer$' \
      '^PROP ctl.start bootanim$' \
      '^PROP ctl.stop audioserver$' \
      '^PROP ctl.start audioserver$' \
      '^PROP ctl.restart cameraserver$' \
      '^PROP ctl.restart wificond$' \
      '^RUN timeout 10 vdc volume abort_fuse$' \
      '^PROP ctl.restart netd$' \
      '^PROP ctl.start zygote$' \
      '^WRITE /sys/power/wake_unlock asoft_session$' \
      '^WRITE /sys/power/wake_unlock asoft_return$'
    assert_file_eq "$TD/state.at_unlock" returning "the state when the wakelocks are released"
    assert_file "$STAGE/control/bootscreen.stop"
    assert_file_eq "$TD/bs.at_last_kill" absent "bootscreen.stop does not exist yet at the last kill of the session's processes"
    assert_file_eq "$TD/bs.at_own_kill" present "bootscreen.stop is made before the boot screen is killed"
    assert_file_eq "$TD/bs.at_backlight" present "bootscreen.stop exists at the first backlight write"
    assert_nofile "$STAGE/control/clocks.set"
    assert_eq '' "$(cat "$T/sys/power/wake_lock")" "wake_lock is empty after the return"
  done
}
reg T-70 return_in_place_all_callers

# R-7.11 item 1: a reader whose process group is the return's own (the return was started without setsid) is ended by
# its pid only, never by its group; the other readers are ended by group and pid
test_T70b() {
  ret_reset
  ret_session
  put_file "$T/proc/self/stat" "100 (sh) S 1 20003 20003 0"
  ret_run keys-direct
  assert_inplace
  assert_no_trace '^SIGNAL KILL -20003$'
  assert_trace_order '^SIGNAL KILL -20002$' '^SIGNAL KILL 20002$' '^SIGNAL KILL 20003$' '^SIGNAL KILL -20004$' '^SIGNAL KILL 20004$'
}
reg T-70b return_reader_in_own_group

test_T71() {
  # the stop loop is ended (stop-loop.off) before anything is started, and a loop that stays is F-11
  ret_session
  hook_act_on '*PROP?ctl.restart?vendor*' 'if [ -e "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stop-loop.off" ]; then true > "$ASOFT_TEST_ROOT/.asoft/off.seen"; fi'
  ret_run app
  assert_inplace
  assert_file "$TD/off.seen" "stop-loop.off existed at the first restart"
  assert_nofile "$T/proc/20005"
  ret_reset
  ret_session
  ret_break_F11
  ret_run app
  assert_failsafe F-11 'stop loop of the session has not ended'
  assert_file "$STAGE/control/stop-loop.off"
  assert_no_trace '^PROP ctl\.(start|restart|stop)'
  assert_no_trace '^RESETPROP'
  # the kills by pid file start at round 10 of 15
  assert_trace_count '^SIGNAL KILL 20005$' 6
}
reg T-71 stop_loop_ended_before_starts

test_T72() {
  # returned with Android up: nothing to do (no trace beyond the two hygiene writes of R-7.3)
  ret_session
  printf '%s\n' returned > "$STAGE/control/state"
  rm -f "$STAGE/control/stopped"
  set_prop init.svc.zygote running
  add_proc 1500 system_server system_server
  ret_run app
  assert_rc 0
  assert_out_contains "no open session"
  assert_eq returned "$(ret_state)"
  assert_trace_count '.' 2
  assert_trace_order '^WRITE /sys/fs/cgroup/cgroup.procs SELF$' '^WRITE /proc/self/oom_score_adj -1000$'
  # returned, stopped mark present, framework down: returns again
  ret_reset
  ret_session
  printf '%s\n' returned > "$STAGE/control/state"
  ret_run app
  assert_inplace
  assert_out_contains "returning again"
  # empty state, watcher or keys-direct, framework down: F-1
  for _w in watcher keys-direct; do
    ret_reset
    ret_session
    ret_break_F1
    ret_run "$_w"
    assert_rc 1
    assert_out_contains "FAILSAFE: F-1"
    assert_match '^failsafe [0-9]+ F-1' "$(ret_outcome)"
    assert_reboot_procedure asoft-return-failsafe
    assert_nofile "$STAGE/control/returning.lock"
  done
  # empty state, any other caller: nothing to do
  ret_reset
  ret_session
  ret_break_F1
  ret_run app
  assert_rc 0
  assert_out_contains "no open session"
  assert_no_trace '^PROP'
  # empty state but Android is up: nothing to do, even for the watcher
  ret_reset
  ret_session
  ret_break_F1
  set_prop init.svc.zygote running
  add_proc 1500 system_server system_server
  ret_run watcher
  assert_rc 0
  assert_no_trace '^PROP'
  # a control folder of another boot is an empty state, whatever it says (R-7.6): state running, a live process in
  # the recorded namespace, and nothing is signalled, locked or changed
  ret_reset
  ret_session
  printf '%s\n' 00000000-0000-4000-8000-0000000000ee > "$STAGE/control/boot"
  set_prop init.svc.zygote running
  add_proc 1500 system_server system_server
  ret_run app
  assert_rc 0
  assert_out_contains "no open session"
  assert_out_contains "not of this boot"
  assert_no_trace '^SIGNAL'
  assert_trace_count '.' 2
  assert_eq running "$(ret_state)"
  assert_dir "$T/proc/20009"
  assert_nofile "$STAGE/control/returning.lock"
  # the same with the framework down and a caller that exists only in a session: F-1, and the only signal is the
  # boot screen's end inside the reboot procedure (its own step 1), not a kill aimed at the recorded session
  ret_reset
  ret_session
  printf '%s\n' 00000000-0000-4000-8000-0000000000ee > "$STAGE/control/boot"
  ret_run watcher
  assert_failsafe_early F-1 'state is unreadable and the framework is down' running
  assert_trace_count '^SIGNAL' 1
  assert_trace_order '^SIGNAL KILL 20014$' '^RUN sync$'
  assert_dir "$T/proc/20009"
  assert_dir "$T/proc/20010"
  assert_nofile "$STAGE/control/returning.lock"
  # a missing boot file is the same; so is a returned state of another boot with the stopped mark and a down framework
  ret_reset
  ret_session
  rm -f "$STAGE/control/boot"
  ret_run app
  assert_rc 0
  assert_out_contains "no open session"
  assert_no_trace '^SIGNAL'
  ret_reset
  ret_session
  printf '%s\n' returned > "$STAGE/control/state"
  printf '%s\n' 00000000-0000-4000-8000-0000000000ee > "$STAGE/control/boot"
  ret_run app
  assert_rc 0
  assert_out_contains "no open session"
  assert_no_trace '^SIGNAL'
  assert_no_trace '^PROP'
}
reg T-72 state_returned_or_empty

test_T73() {
  # the session ended before it stopped anything: the early path (R-7.18)
  ret_session
  rm -f "$STAGE/control/stopped" "$STAGE/control/clocks.set"
  set_prop init.svc.zygote running
  add_proc 1500 system_server system_server
  ret_run switch-not-armed
  assert_rc 0
  assert_match '^inplace [0-9]+ Android was never stopped$' "$(ret_outcome)"
  assert_eq returned "$(ret_state)"
  assert_no_trace '^PROP'
  assert_no_trace '^RESETPROP'
  assert_trace_has_none_clock
  assert_file "$STAGE/control/stop-loop.off"
  assert_file "$STAGE/control/feeder.off"
  assert_file "$STAGE/control/bootscreen.stop"
  assert_trace_order '^RUN rmdir /sys/fs/cgroup/asoft_session$' '^WRITE /sys/power/wake_unlock asoft_session$' '^WRITE /sys/power/wake_unlock asoft_return$'
  assert_nofile "$STAGE/control/returning.lock"
  assert_nofile "$STAGE/control/return.guard"
  assert_nofile "$STAGE/control/guard.pid"
  assert_eq '' "$(cat "$T/sys/power/wake_lock")"
  assert_out_contains "before the framework was stopped"
}
reg T-73 early_path_android_never_stopped

test_T74() {
  # (the early path keeps these runs short; the lock is taken before anything else happens)
  # a live return holds the lock
  ret_session
  ret_early
  add_proc 25000 sh "$SH $STAGE/bin/asoft_return.sh app"
  mkdir "$STAGE/control/returning.lock"
  printf '%s
' 25000 > "$STAGE/control/returning.lock/pid"
  ret_run manual
  assert_rc 0
  assert_out_contains "a return is already running as pid"
  assert_eq running "$(ret_state)"
  assert_no_trace '^(PROP|SIGNAL|RESETPROP|SPAWN)'
  assert_file "$STAGE/control/returning.lock/pid"
  # a dead holder is taken over
  ret_reset
  ret_session
  ret_early
  mkdir "$STAGE/control/returning.lock"
  printf '%s
' 25001 > "$STAGE/control/returning.lock/pid"
  ret_run manual
  assert_early_inplace
  assert_out_contains "goes on in its place"
  # the holder is alive but is not a return
  ret_reset
  ret_session
  ret_early
  add_proc 25002 sh "sh something-else.sh"
  mkdir "$STAGE/control/returning.lock"
  printf '%s
' 25002 > "$STAGE/control/returning.lock/pid"
  ret_run manual
  assert_early_inplace
  assert_out_contains "goes on in its place"
  # an empty pid file: wait 2 s, look again; still empty: take over
  ret_reset
  ret_session
  ret_early
  mkdir "$STAGE/control/returning.lock"
  true > "$STAGE/control/returning.lock/pid"
  ret_run manual
  assert_early_inplace
  assert_trace_order '^SLEEP 2$' '^SIGNAL TERM 20009$'
  assert_out_contains "goes on in its place"
  # an empty pid file that a return fills in during the wait: leave it to that return
  ret_reset
  ret_session
  ret_early
  add_proc 25003 sh "$SH $STAGE/bin/asoft_return.sh app"
  mkdir "$STAGE/control/returning.lock"
  true > "$STAGE/control/returning.lock/pid"
  hook_nap_after 2 'printf "25003
" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/returning.lock/pid"'
  ret_run manual
  assert_rc 0
  assert_out_contains "a return is already running as pid"
  assert_eq running "$(ret_state)"
}
reg T-74 return_lock

test_T75() {
  # the session holds the stop lock: 75 rounds of 0.2 s, then the return takes it over
  ret_session
  ret_early
  mkdir "$STAGE/control/stop.lock"
  ret_run app
  assert_early_inplace
  assert_eq 75 "$(ret_naps_before '^WRITE /sys/power/wake_lock asoft_return$' 0.2)" "rounds of 0.2 s waited for the stop lock"
  assert_out_contains "stop lock is still held after 15 s"
  assert_dir "$STAGE/control/stop.lock"
  _p=$(cat "$STAGE/control/stop.lock/return")
  assert_match '^[0-9]+$' "$_p" "the return's pid in stop.lock/return"
  # an earlier return's lock: no waiting; the return writes its own pid and never removes the lock
  ret_reset
  ret_session
  ret_early
  mkdir "$STAGE/control/stop.lock"
  printf '%s
' 123 > "$STAGE/control/stop.lock/return"
  ret_run app
  assert_early_inplace
  assert_eq 0 "$(ret_naps_before '^WRITE /sys/power/wake_lock asoft_return$' 0.2)"
  assert_dir "$STAGE/control/stop.lock"
  assert_ne 123 "$(cat "$STAGE/control/stop.lock/return")" "the return writes its own pid"
  # no lock at all: the return makes it and keeps it
  ret_reset
  ret_session
  ret_early
  ret_run app
  assert_early_inplace
  assert_eq 0 "$(ret_naps_before '^WRITE /sys/power/wake_lock asoft_return$' 0.2)"
  assert_file "$STAGE/control/stop.lock/return"
}
reg T-75 stop_lock

test_T76() {
  # an engine that ignores SIGTERM: 20 s by the clock, then the kills of the session sets
  ret_session
  ret_early
  rm -f "$TD/mortal_on_term/20009"
  ret_run app
  assert_early_inplace
  _a=$(trace_line 'SIGNAL TERM 20009$' | cut -d' ' -f2)
  _b=$(trace_line 'SIGNAL KILL 20009$' | cut -d' ' -f2)
  assert_match '^[0-9]+$' "$_b" "the engine was killed"
  awk -v a="$_a" -v b="$_b" 'BEGIN { exit !(b - a >= 20000 && b - a < 22000) }' || fail "the engine was killed after $((_b - _a)) ms, expected about 20000"
  # a pid that survives the first kill rounds and dies later in Proof 1
  ret_reset
  ret_session
  mkdir -p "$TD/immortal"
  true > "$TD/immortal/20010"
  hook_nap_after 13 'rm -rf "$ASOFT_TEST_ROOT/proc/20010" "$ASOFT_TEST_ROOT/.asoft/immortal/20010"'
  ret_run app
  assert_inplace
  assert_out_contains "cleared after"
  assert_out_contains "pid 20010 comm 'xnuhost-worker' state S"
  assert_trace_order '^SIGNAL KILL 20010$' '^SIGNAL KILL 20010$' '^SIGNAL KILL 20010$'
  assert_trace_has_cgroup_kills 8
  # a pid that survives 30 s: F-3
  ret_reset
  ret_session
  ret_break_F3
  ret_run app
  assert_failsafe F-3 'still in its namespace or cgroup after 30 s: .*20010'
}
reg T-76 stubborn_processes
