# T-56 to T-60: the watcher. The return is the return stub: it notes its argument in .asoft/return_calls.

# hp_watch <returnMax>: one run of the watcher with a bound of 5000 virtual seconds
hp_watch() {
  hp_limit 5000
  run_helper --watch "$@"
}

# assert_returned <text>: the watcher ran the return once as "watcher" and its output has the text
assert_returned() {
  assert_eq watcher "$(hp_return_calls)" "the return stub was called once with watcher"
  assert_trace_count '^RUN return watcher$' 1
  assert_contains "$OUT" "$1"
}

# assert_not_returned: no return was run
assert_not_returned() {
  assert_no_trace '^RUN return'
  assert_eq "" "$(hp_return_calls)"
}

test_T56() {
  # a request before the guest started
  hp_phone
  printf '%s\n' starting > "$STAGE/control/state"
  printf '%s\n' 'asked by a test' > "$STAGE/session/return.request"
  hp_watch 600
  assert_rc 0
  assert_returned "asked by a test"
  assert_contains "$OUT" "before the guest was started"
  # a request longer than 200 bytes is cut at 200 in the text
  hp_phone
  printf '%s\n' starting > "$STAGE/control/state"
  _a=$(awk 'BEGIN { for (i = 0; i < 150; i++) printf "a" }')
  _b=$(awk 'BEGIN { for (i = 0; i < 100; i++) printf "b" }')
  printf '%s%s\n' "$_a" "$_b" > "$STAGE/session/return.request"
  hp_watch 600
  assert_rc 0
  _b50=$(awk 'BEGIN { for (i = 0; i < 50; i++) printf "b" }')
  assert_contains "$OUT" "${_a}${_b50})"
  assert_not_contains "$OUT" "${_a}${_b50}b"
  # the guest never starts: the return comes at pass 120, and not at 119
  hp_phone
  printf '%s\n' starting > "$STAGE/control/state"
  hp_watch 600
  assert_rc 0
  assert_returned "within 120 s"
  assert_trace_count '^SLEEP 1$' 120
  hp_reset_run
  hp_state_after 119 returned
  hp_watch 600
  assert_rc 0
  assert_not_returned
  assert_trace_count '^SLEEP 1$' 119
  # the state after phase 1: failed, empty, anything else
  for _w in failed weird; do
    hp_reset_run
    printf '%s\n' "$_w" > "$STAGE/control/state"
    hp_watch 600
    assert_rc 0
    assert_returned "state '$_w'"
  done
  hp_reset_run
  true > "$STAGE/control/state"
  hp_watch 600
  assert_rc 0
  assert_returned "state ''"
  # another return's business
  for _w in returning returned; do
    hp_reset_run
    printf '%s\n' "$_w" > "$STAGE/control/state"
    hp_watch 600
    assert_rc 0
    assert_not_returned
  done
  # the state turns to running during phase 1: phase 2 takes over, an ended engine is the reason
  hp_reset_run
  printf '%s\n' starting > "$STAGE/control/state"
  hp_engine
  hp_state_after 3 running
  hp_mark_after 8 xx
  hook_nap_after 6 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  hp_watch 600
  assert_rc 0
  assert_returned "the engine 4000 has exited"
}
reg T-56 watcher_phase_one

test_T57() {
  # a request while running
  hp_phone
  hp_engine
  hp_request_after 4
  hp_watch 600
  assert_rc 0
  assert_returned "a return was asked"
  assert_contains "$OUT" "a test asked"
  assert_trace_count '^SLEEP 1$' 4
  # the engine's namespace link changed
  hp_phone
  hp_engine
  hook_nap_after 3 "ln -sfn 'mnt:[4026531841]' \"\$ASOFT_TEST_ROOT/proc/4000/ns/mnt\""
  hp_watch 600
  assert_rc 0
  assert_returned "the engine 4000 has exited"
  # the engine is gone and its pid is a different process now: another command line and another namespace link
  hp_phone
  hp_engine
  hook_nap_after 3 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\"; mkdir -p \"\$ASOFT_TEST_ROOT/proc/4000/ns\"; ln -s 'mnt:[4026531841]' \"\$ASOFT_TEST_ROOT/proc/4000/ns/mnt\"; printf '%s' 'some other program' > \"\$ASOFT_TEST_ROOT/proc/4000/cmdline\""
  hp_watch 600
  assert_returned "the engine 4000 has exited"
  # the engine's process is gone
  hp_phone
  hp_engine
  hook_nap_after 2 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  printf '%s\n' 'xnuhost I stopping: the guest asked' > "$STAGE/session/xnuhost.log"
  hp_watch 600
  assert_returned "stopping: the guest asked"
  # no engine pid recorded at all
  hp_phone
  true > "$STAGE/control/xnuhost.pid"
  hp_watch 600
  assert_returned "the engine ? has exited"
  assert_trace_count '^SLEEP 1$' 0
  # ready absent at returnMax
  hp_phone
  hp_engine
  hp_watch 40
  assert_rc 0
  assert_returned "no ready sign from the guest after 40 s"
  assert_trace_count '^SLEEP 1$' 40
  # ready present: the limit is off for good, even at ten times returnMax
  hp_phone
  hp_engine
  hook_nap_after 2 "true > \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/ready\""
  hp_state_after 60 returned
  hp_watch 5
  assert_rc 0
  assert_not_returned
  assert_trace_count '^SLEEP 1$' 60
  # returnMax 0 never expires (past the default of 600)
  hp_phone
  hp_engine
  hp_state_after 610 returned
  hp_watch 0
  assert_rc 0
  assert_not_returned
  assert_trace_count '^SLEEP 1$' 610
}
reg T-57 watcher_phase_two

test_T57b() {
  # abc and an empty value count as 600
  for _m in abc ''; do
    hp_phone
    hp_engine
    hp_watch "$_m"
    assert_rc 0
    assert_returned "no ready sign from the guest after 600 s"
    assert_trace_count '^SLEEP 1$' 600
  done
}
reg T-57b watcher_limit_words

# what each way out leaves in control/watch.why for the return's record of why (R-6.15.4)
test_T57e() {
  # phase 1: a request; the guest never started; another state; an empty state
  hp_phone
  printf '%s\n' starting > "$STAGE/control/state"
  printf '%s\n' 'asked by a test' > "$STAGE/session/return.request"
  hp_watch 600
  assert_returned "asked by a test"
  assert_file_eq "$STAGE/control/watch.why" request
  hp_phone
  printf '%s\n' starting > "$STAGE/control/state"
  hp_watch 600
  assert_returned "within 120 s"
  assert_file_eq "$STAGE/control/watch.why" nostart
  hp_phone
  printf '%s\n' weird > "$STAGE/control/state"
  hp_watch 600
  assert_returned "state 'weird'"
  assert_file_eq "$STAGE/control/watch.why" "failed state weird"
  hp_phone
  true > "$STAGE/control/state"
  hp_watch 600
  assert_returned "state ''"
  assert_file_eq "$STAGE/control/watch.why" "failed state none"
  # phase 2: a request; the engine's end; no ready in time
  hp_phone
  hp_engine
  hp_request_after 2
  hp_watch 600
  assert_returned "a return was asked"
  assert_file_eq "$STAGE/control/watch.why" request
  hp_phone
  hp_engine
  hook_nap_after 2 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  hp_watch 600
  assert_returned "the engine 4000 has exited"
  assert_file_eq "$STAGE/control/watch.why" engine
  hp_phone
  hp_engine
  hp_watch 40
  assert_returned "no ready sign from the guest after 40 s"
  assert_file_eq "$STAGE/control/watch.why" "noready 40"
  # another return's business: the watcher says nothing
  hp_phone
  printf '%s\n' returning > "$STAGE/control/state"
  hp_watch 600
  assert_not_returned
  assert_nofile "$STAGE/control/watch.why"
}
reg T-57e watcher_says_why

test_T58() {
  hp_phone
  hp_engine
  hp_state_after 24.5 returned
  hp_watch 0
  assert_rc 0
  assert_not_returned
  assert_trace_count '^WRITE /sys/power/wake_lock asoft_session$' 3
  # passes 0, 10, 20: the pass number is the number of sleeps before the line
  _p=$(awk '/ SLEEP 1$/ { n++ } / WRITE \/sys\/power\/wake_lock asoft_session$/ { printf "%d ", n + 0 }' "$TD/trace")
  assert_eq "0 10 20 " "$_p"
}
reg T-58 watcher_wakelock

# a refused wakelock write is logged, one line each time (R-1.6.15)
test_T58b() {
  hp_phone
  hp_engine
  printf '/sys/power/wake_lock\n' > "$TD/write_fail"
  hp_state_after 14.5 returned
  hp_watch 0
  assert_rc 0
  assert_eq 2 "$(printf '%s\n' "$OUT" | grep -c 'wakelock was refused')"
}
reg T-58b watcher_wakelock_refused

# session/ is the guest's: a link in it is never followed when the watcher reads (R-2.4)
test_T57c() {
  hp_phone
  hp_engine
  printf '%s\n' 'SECRET FROM ANOTHER FILE' > "$TW/secret"
  ln -s "$TW/secret" "$STAGE/session/return.request"
  hp_watch 600
  assert_rc 0
  assert_returned "a return was asked"
  assert_not_contains "$OUT" "SECRET"
  hp_phone
  hp_engine
  rm -f "$STAGE/session/xnuhost.log"
  ln -s "$TW/secret" "$STAGE/session/xnuhost.log"
  hook_nap_after 2 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  hp_watch 600
  assert_rc 0
  assert_returned "the engine 4000 has exited"
  assert_not_contains "$OUT" "SECRET"
}
reg T-57c watcher_does_not_follow_links

# R-2.4: every read of a file in session/ runs under timeout 2 and takes a bounded number of bytes (the fake timeout
# notes "<bound> <command>"; busybox ash runs its own timeout applet first, so the FIFO part is all that runs there)
test_T57d() {
  hp_phone
  hp_engine
  sess_fake_timeout
  printf '%s
' 'asked by a test' > "$STAGE/session/return.request"
  hp_watch 600
  assert_rc 0
  assert_returned "asked by a test"
  if [ "${SH##*/}" != ash ]; then
    assert_grep "$TD/timeout_calls" '^2 head$' "the request is read with timeout 2 head -c"
  fi
  # the end of the engine's log: a bounded tail under timeout 2
  hp_phone
  hp_engine
  sess_fake_timeout
  printf 'one
two
three
four
' > "$STAGE/session/xnuhost.log"
  hook_nap_after 2 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  hp_watch 600
  assert_rc 0
  assert_returned "two|three|four"
  if [ "${SH##*/}" != ash ]; then
    assert_grep "$TD/timeout_calls" '^2 tail$' "the log is read with timeout 2 tail -c"
  fi
  # a request that is a FIFO (the guest swapped it): not read, not waited for; a FIFO log is empty text
  hp_phone
  hp_engine
  mkfifo "$STAGE/session/return.request"
  rm -f "$STAGE/session/xnuhost.log"
  mkfifo "$STAGE/session/xnuhost.log"
  hook_nap_after 2 "rm -rf \"\$ASOFT_TEST_ROOT/proc/4000\""
  hp_limit 5000
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  timeout 20 env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" "$SH" "$STAGE/bin/asoft_session.sh" --watch 600 < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  assert_rc 0 "a watcher with FIFOs in session/: $OUT"
  assert_contains "$OUT" "return was asked"
}
reg T-57d watcher_reads_bounded

test_T59() {
  hp_phone
  hp_engine
  hp_request_after 1
  hp_watch 600
  assert_rc 0
  assert_returned "a return was asked"
  assert_no_trace 'sys.powerctl'
  # a failing return: the watcher restarts the phone itself
  hp_reset_run
  printf '%s\n' 'echo "the return stub speaks"; printf "%s\n" "$1" >> "$ASOFT_TEST_ROOT/.asoft/return_calls"; exit 1' > "$TD/return_stub"
  rm -f "$STAGE/session/return.request"
  hp_request_after 1
  hp_watch 600
  assert_rc 1
  assert_trace_order '^RUN return watcher$' '^RUN sync$' '^PROP sys.powerctl reboot,asoft-watcher-failsafe$' '^SLEEP 20$' \
    '^WRITE /proc/sys/kernel/sysrq 1$' '^WRITE /proc/sysrq-trigger s$' '^WRITE /proc/sysrq-trigger b$'
  assert_grep "$STAGE/return.outcome" "^failsafe [0-9]+ the return ended with 1 in state 'running'\$"
  assert_contains "$OUT" "the return ended with 1"
  assert_no_trace 'asoft-return-failsafe'
  # the return ran as a child with the watcher's own output, before the reboot procedure, and the line says FAILSAFE:
  assert_eq watcher "$(hp_return_calls)"
  assert_contains "$OUT" "the return stub speaks"
  assert_contains "$OUT" "FAILSAFE: watcher: the return ended with 1"
}
reg T-59 watcher_return_result

test_T60() {
  hp_phone
  hp_engine
  add_proc 4100 display "setsid /data/local/tmp/oneios/runtime/bin/oneios-display --session x"
  add_proc 4101 other "sh something else"
  add_proc 4102 display2 "app OneiOSDisplay thing"
  printf '%s\n%s\n%s\n9999\n' 4100 4101 4102 > "$STAGE/control/display.pid"
  hp_request_after 1
  hp_watch 600
  assert_rc 0
  assert_trace_count '^SIGNAL KILL 4100$' 1
  assert_trace_count '^SIGNAL KILL 4102$' 1
  assert_no_trace '^SIGNAL KILL 4101$'
  assert_no_trace '^SIGNAL KILL 9999$'
  assert_trace_order '^SIGNAL KILL 4100$' '^RUN return watcher$'
  assert_trace_order '^SIGNAL KILL 4102$' '^RUN return watcher$'
}
reg T-60 watcher_display_helper
