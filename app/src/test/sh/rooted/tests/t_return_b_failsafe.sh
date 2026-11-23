#!/bin/sh
# t_return_b_failsafe.sh: T-77 to T-80, the failsafe table, the reboot procedure, the reboot argument and the guard.

# ret_f_pattern <n>: the ERE that the FAILSAFE message of row F-n must match (the fact it must convey)
ret_f_pattern() {
  case $1 in
    1) printf '%s' 'state is unreadable and the framework is down' ;;
    2) printf '%s' "init's mount namespace cannot be read" ;;
    3) printf '%s' 'still in its namespace or cgroup after 30 s: .*20010' ;;
    4) printf '%s' 'no baseline: base/[a-z_]+ is missing or empty' ;;
    5) printf '%s' 'baseline belongs to another boot' ;;
    6) printf '%s' 'stage or the set is still in a mount table: pid 1 mount point /data/leaked' ;;
    7) printf '%s' 'mounts were added on Android.s partitions: /system/extra' ;;
    8) printf '%s' 'vold is not as it was at the switch \(now 777, before 410\)' ;;
    9) printf '%s' 'service logd ran at the switch and is now .stopped.' ;;
    10) printf '%s' 'SELinux mode is Permissive, it was Enforcing' ;;
    11) printf '%s' 'stop loop is still running' ;;
    12) printf '%s' 'zygote or system_server started before the return was ready' ;;
    13) printf '%s' 'no display composer service was found' ;;
    14) printf '%s' 'display composer .* did not restart \(old pid .900., state .running.\)' ;;
    15) printf '%s' "display composer's interface did not come back" ;;
    16) printf '%s' 'surfaceflinger did not restart \(pid before .600., now .600.\)' ;;
    17) printf '%s' 'audioserver did not register media.audio_policy' ;;
    18) printf '%s' 'processes of the session appeared again: 31000' ;;
    19) printf '%s' 'service installd is not registered' ;;
    20) printf '%s' 'zygote did not start \(state .stopped.\)' ;;
    21) printf '%s' 'system_server did not start within 60 s' ;;
    22) printf '%s' 'system_server \(pid 1600\) ended or changed after 20 s' ;;
    23) printf '%s' 'zygote stopped running while waiting for system_server' ;;
    24) printf '%s' 'user 0 was not unlocked within 180 s' ;;
    25) printf '%s' 'no awk to check with' ;;
    26) printf '%s' 'mark in the stop lock cannot be written' ;;
    27) printf '%s' 'guard could not be armed' ;;
  esac
}

# ret_row <F-id number> <ERE> <break function> [args...]: one case of one row of R-7.37 on a fresh session: the
# phone fails exactly that check, the return restarts the phone with a message that conveys the fact. Rows F-1,
# F-25 and F-26 come before the return's lock (F-1: before anything, F-25: right after R-7.6, F-26: at the lock
# itself): there the state is whatever RET_ROW_STATE says (F-26 only; default returning).
ret_row() {
  _rn=$1
  _rp=$2
  _rf=$3
  shift 3
  ret_reset
  ret_session
  "$_rf" "$@"
  _who=app
  if [ "$_rn" = 1 ]; then _who=watcher; fi
  ret_run "$_who"
  case $_rn in
    1) assert_failsafe_early F-1 "$_rp" "" ;;
    25) assert_failsafe_early F-25 "$_rp" running; assert_nofile "$STAGE/control/returning.lock" ;;
    26) assert_failsafe_early F-26 "$_rp" "${RET_ROW_STATE:-returning}" ;;
    *) assert_failsafe "F-$_rn" "$_rp" ;;
  esac
  case $_rn in
    21) _gap=$(ret_gap_ms 'PROP ctl.start zygote$' 'RUN sync$')
      awk -v g="$_gap" 'BEGIN { exit !(g >= 60000 && g < 62000) }' || fail "F-21 came after $_gap ms, expected 60000" ;;
    24) _gap=$(ret_gap_ms 'PROP ctl.start zygote$' 'RUN sync$')
      awk -v g="$_gap" 'BEGIN { exit !(g >= 180000 && g < 182000) }' || fail "F-24 came after $_gap ms, expected 180000" ;;
  esac
}

test_T77() {
  # one case for every row, then the rows that name several conditions or several things get one case each
  _fr=1
  while [ $_fr -le 27 ]; do
    case $_fr in
      4) ;;
      26) RET_ROW_STATE=returning; ret_row 26 "$(ret_f_pattern 26)" ret_break_F26 ;;
      *) ret_row "$_fr" "$(ret_f_pattern $_fr)" "ret_break_F$_fr" ;;
    esac
    _fr=$((_fr + 1))
  done
  # F-4: each of the five baseline files, missing and empty, and a baseline without the line of a daemon
  for _t77f in boot_id selinux props pids mounts; do
    for _t77h in missing empty; do
      ret_row 4 "$(ret_f_pattern 4)" ret_break_F4 "$_t77f" "$_t77h"
      assert_out_contains "base/$_t77f is missing or empty" "F-4 names the file ($_t77f $_t77h)"
    done
  done
  ret_row 4 'no baseline: base/pids has no line for keystore2' ret_break_F4 pids noline
  # F-16: surfaceflinger did not restart, and surfaceflinger did not register as SurfaceFlinger
  ret_row 16 'surfaceflinger \(pid [0-9]+\) did not register as SurfaceFlinger' ret_break_F16b
  # F-19: each of the services of its list
  for _t77s in vold SurfaceFlinger media.audio_policy media.audio_flinger installd; do
    ret_row 19 "service $_t77s is not registered" ret_break_F19 "$_t77s"
  done
  # rows whose check could not be made at all: a task list and a mount table that cannot be read
  ret_row 3 'cgroup.s task list cannot be read' ret_break_F3list
  ret_row 6 "init's mount table cannot be read" ret_break_F6unreadable
  # F-26: the return's lock cannot be made (a file where the folder goes): nothing was written yet
  RET_ROW_STATE=running
  ret_row 26 "lock cannot be made" ret_break_F26lock
  RET_ROW_STATE=returning
  # F-25: an awk that does nothing, and the two tools the gates' searches on /proc rest on
  ret_row 25 'no awk to check with' ret_break_F25dead
  # (busybox ash runs its own grep and ls applets before it looks at PATH, so the fakes cannot stand in there)
  if [ "${SH##*/}" != ash ]; then
    ret_row 25 'grep -l -F or ls -l does not work on /proc' ret_break_F25grep
    ret_row 25 'grep -l -F or ls -l does not work on /proc' ret_break_F25ls
  fi
  # F-26: a failed write of return.step or of return.watch (a guard that cannot see the steps cannot time them)
  ret_row 26 'step file cannot be written' ret_break_F26step
  ret_row 26 'watch file cannot be written' ret_break_F26watch
  # F-27: the guard gave no sign of life within 2 s (20 looks, 0.1 s apart, nothing else is waited for), and the
  # guard's token is not in return.guard (no waiting then)
  ret_row 27 'no sign of life within 2 s' ret_break_F27
  assert_trace_count '^SLEEP 0.1$' 19 "20 looks, 19 waits"
  ret_row 27 'its token is not in return.guard' ret_break_F27token
  assert_trace_count '^SLEEP 0.1$' 0 "no waiting for a guard that has no token"
}
reg T-77 failsafe_rows

# ret_trace_ms <ERE-without-anchor>: virtual ms of the first trace line (KIND detail) that ends the given way
ret_trace_ms() {
  trace_line "$1" | cut -d' ' -f2
}

test_T78() {
  # the whole procedure, nothing else (a plain phone, no session needed): steps 2 to 10 of R-7.39
  good_phone
  run_return reboot
  assert_rc 1
  trace_body | sed '1,2d' > "$TW/trace.rest"
  _bb=$T/data/adb/ksu/bin/busybox
  cat > "$TW/trace.want" <<EOF
RUN sync
PROP sys.powerctl reboot,asoft-return
SLEEP 20
RUN sync
RUN /system/bin/reboot asoft-return
SLEEP 5
RUN $_bb reboot -f
SLEEP 5
WRITE /proc/sys/kernel/sysrq 1
WRITE /proc/sysrq-trigger s
SLEEP 2
WRITE /proc/sysrq-trigger b
EOF
  cmp -s "$TW/trace.rest" "$TW/trace.want" || fail "the reboot procedure differs:${EOL}$(cat "$TW/trace.rest")"
  # without /system/bin/reboot the RUN of it is absent
  ret_reset
  good_phone
  rm -f "$T/system/bin/reboot"
  run_return reboot
  assert_rc 1
  assert_no_trace '^RUN /system/bin/reboot'
  assert_trace_has_all_but_reboot_binary
  # without a busybox the -f line is absent
  ret_reset
  good_phone
  rm -f "$T/data/adb/ksu/bin/busybox"
  run_return reboot
  assert_rc 1
  assert_no_trace 'reboot -f'
  assert_trace_order '^RUN /system/bin/reboot asoft-return$' '^SLEEP 5$' '^SLEEP 5$' '^WRITE /proc/sys/kernel/sysrq 1$'
  # the bounded sync polls 25 rounds of 0.2 s at most, twice
  ret_reset
  good_phone
  true > "$TD/sync_hang"
  run_return reboot
  assert_rc 1
  assert_eq 50 "$(trace_count '^SLEEP 0.2$')" "naps of the two bounded syncs"
  # a failsafe ends the boot screen before the procedure (R-7.39 step 1)
  ret_reset
  ret_session
  ret_break_F4
  ret_run app
  assert_failsafe F-4 'no baseline'
  assert_file "$STAGE/control/bootscreen.stop"
  assert_trace_order '^SIGNAL KILL 20014$' '^RUN sync$' '^PROP sys.powerctl reboot,asoft-return-failsafe$'
}
reg T-78 reboot_procedure

# assert_trace_has_all_but_reboot_binary: the other steps of the procedure are all there
assert_trace_has_all_but_reboot_binary() {
  assert_trace_order '^RUN sync$' '^PROP sys.powerctl reboot,asoft-return$' '^SLEEP 20$' '^RUN sync$' '^SLEEP 5$' \
    '^RUN .*busybox reboot -f$' '^SLEEP 5$' '^WRITE /proc/sys/kernel/sysrq 1$' '^WRITE /proc/sysrq-trigger s$' '^SLEEP 2$' '^WRITE /proc/sysrq-trigger b$'
}

test_T79() {
  ret_session
  ret_run reboot
  assert_rc 1
  assert_match '^reboot [0-9]+ asked$' "$(ret_outcome)"
  assert_reboot_procedure asoft-return
  assert_out_contains "restart of the phone was asked"
  assert_eq running "$(ret_state)" "no state is written"
  assert_nofile "$STAGE/control/returning.lock"
  assert_nofile "$STAGE/control/stop.lock"
  assert_nofile "$STAGE/control/return.guard"
  assert_no_trace '^SPAWN guard'
  assert_no_trace '^WRITE /sys/power/wake_'
  assert_file "$STAGE/control/bootscreen.stop"
}
reg T-79 reboot_argument

# ret_guard_setup <limit> <title>: a stage with a return under way: guard token, step and watch files
ret_guard_setup() {
  mkdir -p "$STAGE/control"
  printf '%s\n' tok1 > "$STAGE/control/return.guard"
  printf '%s\n' "$2" > "$STAGE/control/return.step"
  if [ -n "$1" ]; then printf '%s %s\n' "$1" "$2" > "$STAGE/control/return.watch"; fi
}

# ret_virtual_elapsed: virtual ms from the first trace line to the first restart's sync
ret_virtual_elapsed() {
  _s=$(trace_ms 1)
  _e=$(trace_line 'RUN sync$' | cut -d' ' -f2)
  awk -v a="$_s" -v b="$_e" 'BEGIN { printf "%d\n", b - a }'
}

test_T80() {
  # the guard's rule is the same for each step: the five limits of R-7.4, each with the title the return writes
  set -- 90 "end the session" 45 "Gate A: nothing of the session is left" 120 "Gate B: display and services" \
    45 "Android in place" 290 "Gate C: system_server"
  while [ $# -ge 2 ]; do
    _lim=$1
    _title=$2
    shift 2
    ret_reset
    good_phone
    ret_guard_setup "$_lim" "$_title"
    run_return --guard tok1
    assert_rc 1
    assert_out_contains "GUARD: G-1"
    assert_out_contains "the step '$_title' took longer than $_lim s"
    assert_eq "failsafe '$_title' took longer than ${_lim}s" "$(ret_outcome_noepoch)" "outcome for limit $_lim"
    assert_reboot_procedure asoft-return-guard
    _el=$(ret_virtual_elapsed)
    awk -v e="$_el" -v l="$_lim" 'BEGIN { exit !(e >= l * 1000 && e < l * 1000 + 2500) }' || fail "the guard fired after $_el ms for the limit $_lim"
  done
  # the step changes: the count starts again
  ret_reset
  good_phone
  ret_guard_setup 90 "end the session"
  hook_nap_after 40 'printf "90 another step\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/return.watch"'
  run_return --guard tok1
  assert_rc 1
  assert_out_contains "the step 'another step' took longer than 90 s"
  _el=$(ret_virtual_elapsed)
  awk -v e="$_el" 'BEGIN { exit !(e >= 130000 && e < 133000) }' || fail "after a change of step the guard fired at $_el ms, expected about 130000"
  # the token replaced or removed: the guard ends silently within one round
  for _how in 'printf "other\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/return.guard"' \
    'rm -f "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/return.guard"'; do
    ret_reset
    good_phone
    ret_guard_setup 90 "end the session"
    hook_nap_after 10 "$_how"
    run_return --guard tok1
    assert_rc 0
    assert_eq '' "$OUT" "the guard says nothing"
    assert_no_trace '^PROP'
    _naps=$(trace_count '^SLEEP 2$')
    [ "$_naps" -le 6 ] || fail "the guard went on for $_naps rounds after the token went"
  done
  # no token to begin with
  ret_reset
  good_phone
  ret_guard_setup 90 "end the session"
  hook_act_on '*WRITE\ /sys/fs/cgroup/cgroup.procs\ SELF*' 'if [ -f "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/guard.pid" ]; then echo Y; else echo N; fi > "$ASOFT_TEST_ROOT/.asoft/gp_at_first"'
  run_return --guard nottoken
  assert_rc 0
  assert_no_trace '^SLEEP'
  # R-7.35: the guard's first act is its own pid file (before its cgroup placement), and the pid is a number
  assert_file_eq "$TD/gp_at_first" Y "guard.pid exists at the guard's first traced act"
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/guard.pid")" "guard.pid"
  # no step limit at all: the overall limit of 660 s
  ret_reset
  good_phone
  ret_guard_setup '' "Gate B: display and services"
  run_return --guard tok1
  assert_rc 1
  assert_out_contains "GUARD: G-2"
  assert_eq "failsafe the return took longer than 660s (last step: Gate B: display and services)" "$(ret_outcome_noepoch)"
  assert_reboot_procedure asoft-return-guard
  _el=$(ret_virtual_elapsed)
  awk -v e="$_el" 'BEGIN { exit !(e >= 660000 && e < 663000) }' || fail "the overall limit fired at $_el ms"
  # an empty token is a usage error
  ret_reset
  good_phone
  run_return --guard ''
  assert_rc 3
}
reg T-80 guard
