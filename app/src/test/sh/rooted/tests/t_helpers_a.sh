# T-67, T-68: the stop loop and the software watchdog feeder.

test_T67() {
  hp_phone
  set_prop init.svc.zygote running
  set_prop init.svc.zygote_secondary running
  set_prop init.svc.bootanim running
  hp_mark_after 6 stop-loop.off
  hp_limit 60
  run_helper --stop-loop
  assert_rc 0
  assert_eq "" "$OUT" "the stop loop prints nothing"
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/stop-loop.pid")"
  assert_trace_count '^PROP ctl.stop zygote$' 12
  assert_trace_count '^PROP ctl.stop zygote_secondary$' 3
  assert_trace_count '^PROP ctl.stop bootanim$' 3
  assert_trace_count '^SLEEP 0.5$' 12
  # the passes of the two slower looks: 0, 5, 10 (the zygote look comes first in every pass)
  _passes=$(awk '/ PROP ctl.stop zygote$/ { n++ } / PROP ctl.stop (zygote_secondary|bootanim)$/ { printf "%d ", n - 1 }' "$TD/trace")
  assert_eq "0 0 5 5 10 10 " "$_passes"
  # zygote not running: no stop on those passes; the slower looks still happen
  hp_reset_run
  set_prop init.svc.zygote stopped
  hp_mark_after 2.5 stop-loop.off
  run_helper --stop-loop
  assert_rc 0
  assert_trace_count '^PROP ctl.stop zygote$' 0
  assert_trace_count '^PROP ctl.stop zygote_secondary$' 1
  # a mark that exists at the start ends it before the first pass
  hp_reset_run
  true > "$STAGE/control/stop-loop.off"
  run_helper --stop-loop
  assert_rc 0
  assert_trace_empty
}
reg T-67 helper_stop_loop

# hp_watchdogs: devices for the feeder
hp_watchdogs() {
  hp_phone
  printf '%s\n' /dev/watchdog /dev/softdog /dev/watchdog1 /dev/watchdog2 /dev/watchdog3 /dev/watchdog4 > "$TD/chardevs"
  printf '%s\n' /dev/watchdog1 /dev/watchdog9 /dev/softdog > "$STAGE/control/softdog_nodes"
  put_file "$T/sys/class/watchdog/watchdog2/state" active
  put_file "$T/sys/class/watchdog/watchdog2/identity" "Software Watchdog"
  put_file "$T/sys/class/watchdog/watchdog3/state" active
  put_file "$T/sys/class/watchdog/watchdog3/identity" "sec_wdt"
  put_file "$T/sys/class/watchdog/watchdog4/state" inactive
  put_file "$T/sys/class/watchdog/watchdog4/identity" "soft_not_running"
}

test_T68() {
  hp_watchdogs
  hp_mark_after 5 feeder.off
  hp_limit 60
  run_helper --feed
  assert_rc 0
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/feeder.pid")"
  # rounds at 0, 2 and 4 s: the mark appears during the third sleep
  assert_trace_count '^SLEEP 2$' 3
  for _d in /dev/watchdog /dev/softdog /dev/watchdog1 /dev/watchdog2; do
    assert_trace_count "^WRITE $_d V\$" 3
  done
  for _d in /dev/watchdog9 /dev/watchdog3 /dev/watchdog4; do
    assert_no_trace "^WRITE $_d "
  done
  # one list line for three equal rounds
  assert_eq 1 "$(wc -l < "$STAGE/control/feeder.log" | tr -d ' ')"
  assert_grep "$STAGE/control/feeder.log" '^[0-9-]+ [0-9:]+ /dev/watchdog:written /dev/softdog:written /dev/watchdog1:written /dev/watchdog2:written$'
  # a result that changes is logged again; one that stays is not
  hp_reset_run
  rm -f "$STAGE/control/feeder.log"
  hook_nap_after 3 "printf '%s\\n' /dev/watchdog /dev/watchdog1 /dev/watchdog2 > \"\$ASOFT_TEST_ROOT/.asoft/chardevs\""
  hp_mark_after 7 feeder.off
  run_helper --feed
  assert_rc 0
  assert_eq 2 "$(wc -l < "$STAGE/control/feeder.log" | tr -d ' ')" "the first round and the change"
  # a refused write is told as refused
  hp_reset_run
  rm -f "$STAGE/control/feeder.log"
  printf '%s\n' /dev/softdog > "$TD/write_fail"
  printf '%s\n' /dev/watchdog /dev/softdog /dev/watchdog1 /dev/watchdog2 > "$TD/chardevs"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_grep "$STAGE/control/feeder.log" '/dev/softdog:refused\('
  assert_grep "$STAGE/control/feeder.log" '/dev/watchdog:written'
  # no device at all: still one line, saying so
  hp_reset_run
  rm -f "$STAGE/control/feeder.log" "$TD/write_fail"
  true > "$TD/chardevs"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_eq 1 "$(wc -l < "$STAGE/control/feeder.log" | tr -d ' ')"
  assert_grep "$STAGE/control/feeder.log" 'no watchdog device'
}
reg T-68 helper_feeder
