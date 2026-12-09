# T-28 to T-32: the root script's preflight, start and return verbs.
# Written so that they run both against the stubs (tests/stubs/) and against the real session and return
# scripts: a helper breaks the phone through the stub's fixture or through a real fault, whichever applies.

# fault_preflight: make the session script's preflight refuse (stub: its fixture; real script: a phone the stage's port.conf is not for)
_fault_preflight() {
  if session_is_stub; then
    printf 'refuse the stub says no\n' > "$TD/stub_preflight"
  else
    set_prop ro.product.device e3q
  fi
}

test_T28() {
  good_phone
  # shape errors: exit 3 and no start.log
  for _a in "x 1 bin/xnuhost 1 full 600" "100 5 bin/xnuhost 1 full 600" "100 1 bin/xnuhost 1 full 29" \
    "100 1 bin/xnuhost 1 full 601" "100 1 bin/xnuhost 1 half 600" "100 1 /abs 1 full 600" "100 1 bin/xnuhost 99999 full 600" \
    "100 1 bin/xnuhost 1 full" "100 1 bin/xnuhost 1 fast,fps,hz60 600" "100 1 bin/xnuhost 1 fast,cell,fps 600" "100 1 bin/xnuhost 1 fast,cell,cell 600" "100 1 bin/xnuhost 1 full, 600" \
    "100 1 bin/xnuhost 1 full,hz120 600"; do
    # shellcheck disable=SC2086
    run_root start $_a
    assert_rc 3 "start $_a"
    assert_nofile "$STAGE/start.log"
  done
  assert_trace_empty
  # ack 0 is refused before the scripts are even looked at: with no scripts at all the message is still the ack's
  rm -f "$STAGE/bin/asoft_session.sh" "$STAGE/bin/asoft_return.sh"
  run_root start 100 0 bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" '@@REFUSED'
  assert_contains "$OUT" 'experimental'
  # a missing return script
  stage_direct
  rm -f "$STAGE/bin/asoft_return.sh"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" 'return script'
  assert_nofile "$STAGE/start.log"
  # a missing session script
  stage_direct
  rm -f "$STAGE/bin/asoft_session.sh"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" 'session script'
  # a script that is not root's
  stage_direct
  chmod 770 "$STAGE/bin/asoft_return.sh"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" 'return script'
  # a preflight fault: its refusal is the answer; no header, no trace line, no control folder
  stage_direct
  _fault_preflight
  snap before
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 2
  assert_match '^@@REFUSED ' "$OUT"
  assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "only the refusal"
  assert_nofile "$STAGE/start.log"
  assert_trace_empty
  assert_nofile "$STAGE/control"
  assert_snap_same before
  if session_is_stub; then assert_eq '@@REFUSED the stub says no' "$OUT"; fi
}
reg T-28 start_refusals

test_T29() {
  good_phone
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 0
  assert_eq "@@RESULT started${EOL}@@OK start" "$OUT"
  assert_file "$STAGE/start.log"
  assert_grep "$STAGE/start.log" '^=== start [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9:]{8} epoch [0-9]+ versionCode 100 render full returnMax 600 ===$'
  assert_trace_count '^SPAWN ' 1
  _bb=$T/data/adb/ksu/bin/busybox
  assert_trace_order "^SPAWN session [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_APP=1 ASOFT_ACK=1 ASOFT_TEST_ROOT=$T $_bb nsenter -t 1 -m -- $_bb setsid $SH $STAGE/bin/asoft_session.sh --session bin/xnuhost 1 full 600\$"
  assert_file "$STAGE/control/state"
  # nothing else of the caller's environment reaches the session
  RUN_ENV="ONEIOS_RETURN_MAX=5 ASOFT_VERIFY_IMAGE=1 HOME=/x"
  rm -rf "$STAGE/control" "$STAGE/start.log"
  : > "$TD/trace"
  run_root start 101 1 bin/xnuhost 1 fast 30
  assert_rc 0
  assert_no_trace 'ONEIOS'
  assert_no_trace 'VERIFY'
  assert_no_trace 'HOME'
  assert_trace_order "^SPAWN session [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_APP=1 ASOFT_ACK=1 ASOFT_TEST_ROOT=$T .* --session bin/xnuhost 1 fast 30\$"
  # the preflight of start ran with the tick, the session stub (when it is one) saw it
  if session_is_stub; then
    assert_grep "$TD/stub_calls" '^--preflight bin/xnuhost 1 fast \| ASOFT_APP=1 ASOFT_ACK=1$'
  fi
  # Android's runtime variables with plain values are passed on, after the others; one with another character is not
  RUN_ENV="ANDROID_ROOT=/system BOOTCLASSPATH=/apex/a.jar:/system/b.jar ANDROID_ASSETS=/x;y HOME=/x"
  rm -rf "$STAGE/control" "$STAGE/start.log"
  : > "$TD/trace"
  run_root start 102 1 bin/xnuhost 1 full 60
  assert_rc 0
  assert_trace_order "^SPAWN session [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_APP=1 ASOFT_ACK=1 ASOFT_TEST_ROOT=$T BOOTCLASSPATH=/apex/a.jar:/system/b.jar ANDROID_ROOT=/system $_bb nsenter -t 1 -m -- .* --session bin/xnuhost 1 full 60\$"
  assert_no_trace 'ANDROID_ASSETS'
  assert_no_trace 'HOME'
}
reg T-29 start_spawns_the_session

test_T30() {
  good_phone
  mkdir -p "$TD/spawn_fail"
  true > "$TD/spawn_fail/session"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 4
  assert_match '^@@FAILED .*did not begin' "$OUT"
  assert_trace_count '^SLEEP 0.2$' 25
  assert_trace_count '^SPAWN session' 1
  _a=$(trace_ms 2)
  _first=$(trace_ms 2)
  _last=$(trace_ms 26)
  assert_eq 4800 $((_last - _first)) "25 rounds of 0.2 s of virtual time"
  # the header was written before the spawn
  assert_grep "$STAGE/start.log" '^=== start '
  # a leftover state of an earlier session is removed and does not count
  rm -rf "$STAGE/control" "$STAGE/start.log"
  : > "$TD/trace"
  mkdir -p "$STAGE/control"
  printf 'returned
' > "$STAGE/control/state"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 4
  assert_match '^@@FAILED .*did not begin' "$OUT"
  assert_trace_count '^SLEEP 0.2$' 25
  assert_nofile "$STAGE/control/state"
}
reg T-30 start_session_never_begins

test_T31() {
  good_phone
  make_lines "$STAGE/start.log" 60000 "log line "
  _sz=$(size_of "$STAGE/start.log")
  [ "$_sz" -gt 524288 ] || fail "fixture too small: $_sz"
  cp "$STAGE/start.log" "$TW/before.log"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_rc 0
  _n=$(awk 'END { print NR }' "$STAGE/start.log")
  # all lines but the header are whole old lines: the tail of the old log
  head -n $((_n - 1)) "$STAGE/start.log" > "$TW/kept"
  _ksz=$(size_of "$TW/kept")
  [ "$_ksz" -le 131072 ] || fail "kept $_ksz bytes, more than 131072"
  [ "$_ksz" -ge 131000 ] || fail "kept only $_ksz bytes"
  _k=$(wc -l < "$TW/kept" | tr -d ' ')
  tail -n "$_k" "$TW/before.log" > "$TW/tail"
  cmp -s "$TW/kept" "$TW/tail" || fail "the kept lines are not the end of the old log"
  assert_match '^=== start ' "$(tail -n 1 "$STAGE/start.log")"
  # a log of exactly 524288 bytes is not cut; return.log is cut the same way
  awk 'BEGIN { for (i = 0; i < 52428; i++) printf "123456789\n"; printf "1234567\n" }' > "$STAGE/start.log"
  assert_eq 524288 "$(size_of "$STAGE/start.log")"
  make_lines "$STAGE/return.log" 60000 "ret line "
  rm -rf "$STAGE/control"
  run_root start 100 1 bin/xnuhost 1 full 600
  assert_eq 524288 $(($(size_of "$STAGE/start.log") - $(tail -n 1 "$STAGE/start.log" | wc -c | tr -d ' ')))
  _rsz=$(size_of "$STAGE/return.log")
  [ "$_rsz" -le 131072 ] || fail "return.log kept $_rsz"
}
reg T-31 start_rotates_logs

test_T32() {
  good_phone
  # no session: nothing, and no trace line
  run_root return
  assert_rc 0
  assert_eq '@@OK return nothing' "$OUT"
  assert_trace_empty
  # a session is open
  mkdir -p "$STAGE/control"
  cat "$T/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot"
  printf 'running\n' > "$STAGE/control/state"
  run_root return
  assert_rc 0
  assert_eq "@@RESULT return started${EOL}@@OK return started" "$OUT"
  assert_trace_count '^SPAWN ' 1
  _bb=$T/data/adb/ksu/bin/busybox
  assert_trace_order "^SPAWN return [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_TEST_ROOT=$T $_bb nsenter -t 1 -m -- $_bb setsid $SH $STAGE/bin/asoft_return.sh app\$"
  assert_no_trace 'ASOFT_APP'
  # Android's runtime variables with plain values go to the return too (its screen is an app_process program)
  rm -f "$STAGE/control/return.lock" 2>/dev/null
  : > "$TD/trace"
  RUN_ENV="ANDROID_ROOT=/system BOOTCLASSPATH=/apex/a.jar:/system/b.jar ANDROID_ASSETS=/x;y HOME=/x"
  run_root return
  assert_trace_order "^SPAWN return [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_TEST_ROOT=$T BOOTCLASSPATH=/apex/a.jar:/system/b.jar ANDROID_ROOT=/system $_bb nsenter -t 1 -m -- .*asoft_return.sh app\$"
  assert_no_trace 'ANDROID_ASSETS'
  assert_no_trace 'HOME'
  RUN_ENV=
  # a return script that is not root's
  : > "$TD/trace"
  chmod 770 "$STAGE/bin/asoft_return.sh"
  run_root return
  assert_rc 2
  assert_contains "$OUT" '@@REFUSED'
  assert_contains "$OUT" 'restart'
  assert_trace_empty
  # a missing one
  rm -f "$STAGE/bin/asoft_return.sh"
  run_root return
  assert_rc 2
  # a session open by rule b only is open too
  stage_direct
  printf 'returned\n' > "$STAGE/control/state"
  add_proc 4242 xnuhost xnuhost 'mnt:[4026539999]'
  printf '4242\n' > "$STAGE/control/xnuhost.pid"
  printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
  run_root return
  assert_eq "@@RESULT return started${EOL}@@OK return started" "$OUT"
  # the shape of the output: no busybox falls back to the toybox tools or a plain job and still starts
  rm -f "$T/data/adb/ksu/bin/busybox"
  : > "$TD/trace"
  run_root return
  assert_rc 0
  assert_trace_count '^SPAWN return ' 1
  assert_trace_order "^SPAWN return [0-9]+ env -i PATH=/system/bin:/system/xbin ASOFT_TEST_ROOT=$T .*asoft_return.sh app\$"
}
reg T-32 return_verb
