#!/bin/sh
# t_return_c_gates.sh: T-81 to T-88 and a few tests of the return's hygiene (R-01 to R-04).

test_T81() {
  # SELinux differs
  ret_session
  printf '%s\n' Permissive > "$TD/enforce"
  ret_run app
  assert_failsafe F-10 'SELinux mode is Permissive, it was Enforcing'
  # vold has another pid
  ret_reset
  ret_session
  set_pids vold 777
  ret_run app
  assert_failsafe F-8 'vold is not as it was at the switch \(now 777, before 410\)'
  # keystore2 is not running
  ret_reset
  ret_session
  set_pids keystore2
  ret_run app
  assert_failsafe F-8 'keystore2 is not as it was at the switch \(now -, before 411\)'
  # servicemanager runs twice
  ret_reset
  ret_session
  set_pids servicemanager 412 413
  ret_run app
  assert_failsafe F-8 'servicemanager is not as it was'
  # surfaceflinger has another pid: only a log line, the return restarts it anyway
  ret_reset
  ret_session
  rm_proc 600 surfaceflinger
  add_proc 650 surfaceflinger /system/bin/surfaceflinger
  ret_run app
  assert_inplace
  assert_out_contains "surfaceflinger has another pid (now 650, before 600)"
  assert_out_contains "surfaceflinger restarted (pid 650 -> 651)"
  # a service that was not running at the switch is skipped; one that was is not
  ret_reset
  ret_session
  sed 's/^\[init.svc.hwservicemanager\]: \[running\]$/[init.svc.hwservicemanager]: [stopped]/' "$STAGE/control/base/props" > "$TW/props.new"
  cat "$TW/props.new" > "$STAGE/control/base/props"
  set_prop init.svc.hwservicemanager stopped
  ret_run app
  assert_inplace
  ret_reset
  ret_session
  set_prop init.svc.lmkd restarting
  ret_run app
  assert_failsafe F-9 'service lmkd ran at the switch and is now .restarting.'
  # the baseline of another boot, or none
  ret_reset
  ret_session
  ret_break_F5
  ret_run app
  assert_failsafe F-5 'another boot'
}
reg T-81 proof_1_fixtures

test_T82() {
  ret_session
  set_prop persist.sys.timezone Asia/Tokyo
  set_prop persist.new.thing secret-value
  _i=1
  while [ $_i -le 25 ]; do
    set_prop "persist.zz.n$_i" "v$_i"
    _i=$((_i + 1))
  done
  ret_run app
  assert_inplace
  assert_out_contains "persist properties changed since the switch (names only): persist.new.thing persist.sys.timezone persist.zz.n1 "
  assert_not_contains "$OUT" "Tokyo" "values are never printed"
  assert_not_contains "$OUT" "secret-value"
  _names=$(grep -F 'persist properties changed since the switch' "$OUTF" | head -n 1 | sed 's/^.*(names only): //')
  assert_eq 20 "$(printf '%s
' "$_names" | wc -w | tr -d ' ')" "at most 20 names"
  assert_no_trace '^PROP persist'
}
reg T-82 persist_names_only

ret_only_hwcomposer() {
  del_prop init.svc.vendor.qti.hardware.display.composer
  del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer
  set_prop init.svc.vendor.hwcomposer-3 running
  set_prop init.svc_debug_pid.vendor.hwcomposer-3 300
}

test_T83() {
  # the qti composer wins when both exist; the AIDL entry may lie in a folder below the vintf folder
  ret_session
  set_prop init.svc.vendor.hwcomposer-3 running
  set_prop init.svc_debug_pid.vendor.hwcomposer-3 300
  mkdir -p "$T/vendor/etc/vintf/manifest"
  mv "$T/vendor/etc/vintf/manifest.xml" "$T/vendor/etc/vintf/manifest/hal_display.xml"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_no_trace '^PROP ctl.restart vendor.hwcomposer-3$'
  # only hwcomposer-3
  ret_reset
  ret_session
  ret_only_hwcomposer
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.hwcomposer-3$' 1
  # neither: the first running service whose name looks like a composer; it has no old pid: one second of
  # waiting right after the restart
  ret_reset
  ret_session
  del_prop init.svc.vendor.qti.hardware.display.composer
  del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer
  set_prop init.svc.vendor.acme.graphics.composer-service running
  set_prop init.svc.vendor.acme.some-other-service running
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.acme.graphics.composer-service$' 1
  trace_body | awk '
    found { print; exit }
    $0 == "PROP ctl.restart vendor.acme.graphics.composer-service" { found = 1 }' > "$TW/after.restart"
  assert_eq 'SLEEP 1' "$(cat "$TW/after.restart")" "the line after the restart"
  # without the AIDL entry in the vintf files the HIDL interface is looked for with lshal (and found)
  ret_reset
  ret_session
  rm -f "$T/vendor/etc/vintf/manifest.xml"
  printf '%s\n' 'android.hardware.graphics.composer@2.4::IComposer/default' > "$TD/lshal"
  rm -f "$TD/services/android.hardware.graphics.composer3.IComposer/default"
  ret_run app
  assert_inplace
  # with the AIDL entry a missing registration is F-15 even when lshal knows a HIDL composer
  ret_reset
  ret_session
  printf '%s\n' 'android.hardware.graphics.composer@2.4::IComposer/default' > "$TD/lshal"
  rm -f "$TD/services/android.hardware.graphics.composer3.IComposer/default"
  ret_run app
  assert_failsafe F-15 "interface did not come back"
}
reg T-83 composer_choice

test_T84() {
  # no resetprop: a log line and no failsafe
  ret_session
  rm -f "$T/data/adb/ksu/bin/resetprop"
  ret_run app
  assert_inplace
  assert_out_contains "no resetprop found"
  assert_no_trace '^RESETPROP'
  # the baseline decides: the value it had is put back, or the property is deleted
  ret_reset
  ret_session
  printf '%s\n' '[crashrecovery.attempting_reboot]: [x y]' >> "$STAGE/control/base/props"
  ret_run app
  assert_inplace
  assert_trace_count '^RESETPROP -n crashrecovery.rescue_boot_start 1700$' 1
  assert_trace_count '^RESETPROP -n crashrecovery.boot_mitigation_count 2$' 1
  assert_trace_count '^RESETPROP -n crashrecovery.attempting_reboot x y$' 1
  assert_trace_count '^RESETPROP --delete crashrecovery.boot_mitigation_start$' 1
  assert_trace_count '^RESETPROP --delete crashrecovery.attempting_factory_reset$' 1
  assert_trace_count '^RESETPROP -n sys.rescue_boot_count 0$' 1
  assert_trace_count '^RESETPROP -n crashrecovery.rescue_boot_count 0$' 1
  assert_trace_count '^RESETPROP' 7
  assert_no_trace '^PROP persist'
}
reg T-84 boot_counters

test_T85() {
  # unlocked at t = 8: the loop stays until t = 28 with the same system_server; two pids for the first 3 s
  # (a child forked and not yet exec'd) are not a failure
  ret_session
  ret_unlock_at 8
  ret_world_secs two_pids_for 3
  ret_run app
  assert_inplace
  assert_out_contains "system_server is up (pid 1600)"
  # (8 s after zygote's start; the loop began about 3 s after it)
  assert_match 'user 0 is unlocked after [56] s' "$(grep 'is unlocked after' "$OUTF")"
  _gap=$(ret_gap_ms 'PROP ctl.start zygote$' 'WRITE /sys/power/wake_unlock asoft_session$')
  awk -v g="$_gap" 'BEGIN { exit !(g >= 28000 && g < 30000) }' || fail "Proof 3 took $_gap ms, expected 28000"
  assert_file "$STAGE/control/feeder.off"
  # the activity service does not answer but the launcher runs: counted as up
  ret_reset
  ret_session
  printf '%s\n' 'Error: Unknown service' > "$TD/am"
  add_proc 1700 com.sec.android.app.launcher com.sec.android.app.launcher
  ret_run app
  assert_inplace
  assert_out_contains "the launcher runs although the activity service does not answer"
  _gap=$(ret_gap_ms 'PROP ctl.start zygote$' 'WRITE /sys/power/wake_unlock asoft_session$')
  awk -v g="$_gap" 'BEGIN { exit !(g >= 22000 && g < 23000) }' || fail "Proof 3 took $_gap ms, expected 22000"
  # (system_server changing at t = 20, never up at 180 s and no system_server at 60 s are rows F-22, F-24, F-21 of T-77)
}
reg T-85 proof_3_timing

# ret_wifictl <mode>: a wifictl helper of the runtime (mode 700 = executable, 600 = not)
ret_wifictl() {
  mkdir -p "$STAGE/runtime/bin"
  printf '%s\n' '#!/bin/sh' > "$STAGE/runtime/bin/wifictl"
  chmod "$1" "$STAGE/runtime/bin/wifictl"
}

test_T86() {
  # the engine was killed before its own stop: the runtime's helper restores Wi-Fi, before the composer restart
  ret_session
  ret_wifictl 700
  printf '%s\n' 'wifi on' > "$STAGE/session/wifi.state"
  ret_run app
  assert_inplace
  assert_trace_order '^SIGNAL TERM 20009$' \
    '^RUN timeout 10 /data/adb/asoft-ios/runtime/bin/wifictl restore /data/adb/asoft-ios/session/wifi.state$' \
    '^PROP ctl.restart vendor.qti.hardware.display.composer$'
  # no record, no helper, or a helper that is not executable: nothing is run (early path: short runs)
  ret_reset
  ret_session
  ret_early
  ret_wifictl 700
  ret_run app
  assert_early_inplace
  assert_no_trace 'wifictl'
  ret_reset
  ret_session
  ret_early
  printf '%s\n' 'wifi on' > "$STAGE/session/wifi.state"
  ret_run app
  assert_early_inplace
  assert_no_trace 'wifictl'
  ret_reset
  ret_session
  ret_early
  ret_wifictl 600
  printf '%s\n' 'wifi on' > "$STAGE/session/wifi.state"
  ret_run app
  assert_early_inplace
  assert_no_trace 'wifictl'
  # the record is the guest's: a link in its place (to a file that exists) is not used (R-2.4, R-7.15)
  ret_reset
  ret_session
  ret_early
  ret_wifictl 700
  printf '%s\n' 'wifi on' > "$TW/elsewhere.state"
  ln -s "$TW/elsewhere.state" "$STAGE/session/wifi.state"
  ret_run app
  assert_early_inplace
  assert_no_trace 'wifictl'
}
reg T-86 wifi_restore

test_T87() {
  # (the clocks are put back in step 1, so the early path shows all of it)
  # no clocks.set: the session never lifted anything; no clock write, but the backlight is still put back
  ret_session
  ret_early
  rm -f "$STAGE/control/clocks.set"
  ret_run app
  assert_early_inplace
  assert_trace_has_none_clock
  assert_trace_count '^WRITE /sys/class/backlight/panel0-backlight/brightness 1200$' 1
  # nodes outside the allow list, with .., or with values that are not numbers are skipped
  ret_reset
  ret_session
  ret_early
  {
    printf '%s\n' '/sys/class/thermal/thermal_zone0/trip_point_0_temp 100 200'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy0/../../../../power/wake_lock 1 2'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policy0/x/scaling_min_freq 5 6'
    printf '%s\n' '/sys/devices/system/cpu/cpufreq/policyX/scaling_min_freq 5 6'
    printf '%s\n' '/sys/kernel/gpu/gpu_max_clock abc 6'
    printf '%s\n' '/sys/power/wake_lock 1 2'
    printf '%s\n' '/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel 0 1'
  } >> "$STAGE/control/base/clocks"
  ret_run app
  assert_early_inplace
  assert_no_trace 'thermal'
  assert_no_trace '\.\.'
  assert_no_trace 'policy0/x/'
  assert_no_trace 'policyX'
  assert_no_trace '^WRITE /sys/power/wake_lock 1'
  assert_no_trace 'pwrlevel'
  assert_no_trace 'gpu_max_clock abc'
  assert_trace_count '^WRITE /sys/kernel/gpu/gpu_max_clock 680000000$' 1
  assert_nofile "$STAGE/control/clocks.set"
  # a failed write is only logged
  ret_reset
  ret_session
  ret_early
  printf '%s\n' /sys/kernel/gpu/gpu_max_clock > "$TD/write_fail"
  ret_run app
  assert_early_inplace
  assert_out_contains "/sys/kernel/gpu/gpu_max_clock could not be written"
  assert_nofile "$STAGE/control/clocks.set"
  # clocks.set present but base/clocks missing, or empty: one line says the limits could not be put back, nothing
  # is written, and clocks.set is removed all the same; a missing base/backlight gets its line too
  for _how in missing empty; do
    ret_reset
    ret_session
    ret_early
    assert_file "$STAGE/control/clocks.set"
    rm -f "$STAGE/control/base/backlight"
    if [ $_how = missing ]; then rm -f "$STAGE/control/base/clocks"; else true > "$STAGE/control/base/clocks"; fi
    ret_run app
    assert_early_inplace
    assert_trace_has_none_clock
    assert_eq 1 "$(grep -c 'base/clocks is missing or empty: the limits that were lifted could not be put back' "$OUTF")" "one line ($_how)"
    assert_eq 1 "$(grep -c 'base/backlight is missing: the panel' "$OUTF")" "one line for the backlight ($_how)"
    assert_no_trace 'brightness'
    assert_nofile "$STAGE/control/clocks.set"
  done
}
reg T-87 clock_restore_rules

test_T88() {
  # standard output is return.log: every line is there once
  ret_session
  ret_early
  true > "$STAGE/return.log"
  env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" "$SH" "$STAGE/bin/asoft_return.sh" app >> "$STAGE/return.log" 2>> "$TW/err"
  RC=$?
  assert_rc 0
  assert_eq 1 "$(grep -c '=== \[1/5\] ' "$STAGE/return.log")" "banner of step 1 in the log"
  assert_eq 1 "$(grep -c '=== return to Android, asked by' "$STAGE/return.log")"
  assert_eq 0 "$(sort "$STAGE/return.log" | uniq -d | grep -c '===')" "no banner twice"
  # otherwise once on standard output and once in the log, the same lines
  ret_reset
  ret_session
  ret_early
  true > "$STAGE/return.log"
  ret_run app
  assert_early_inplace
  cmp -s "$OUTF" "$STAGE/return.log" || fail "return.log differs from standard output:${EOL}$(diff "$OUTF" "$STAGE/return.log" | head -10)"
  assert_ne 0 "$(wc -l < "$OUTF" | tr -d ' ')"
  # a second return appends
  ret_reset
  ret_session
  ret_early
  printf '%s\n' 'an old line' > "$STAGE/return.log"
  ret_run app
  assert_eq 'an old line' "$(head -n 1 "$STAGE/return.log")"
  assert_ne 1 "$(wc -l < "$STAGE/return.log" | tr -d ' ')"
}
reg T-88 log_once_in_each_place

test_R01() {
  # the caller word: anything outside [A-Za-z0-9._-]{1,40} becomes manual
  ret_session
  ret_early
  ret_run 'a b'
  assert_out_contains "return to Android, asked by manual;"
  ret_reset
  ret_session
  ret_early
  ret_run 'x;y'
  assert_out_contains "return to Android, asked by manual;"
  ret_reset
  ret_session
  ret_early
  ret_run 12345678901234567890123456789012345678901
  assert_out_contains "return to Android, asked by manual;"
  ret_reset
  ret_session
  ret_early
  ret_run 1234567890123456789012345678901234567890
  assert_out_contains "return to Android, asked by 1234567890123456789012345678901234567890;"
  ret_reset
  ret_session
  ret_early
  run_return
  assert_out_contains "return to Android, asked by manual;"
  assert_early_inplace
}
reg R-01 caller_words

test_R02() {
  # as uid 0 with the test variable on a fake phone: exit 3; not root and no variable: exit 2
  good_phone
  fake_uid 0
  run_return app
  assert_rc 3
  assert_out_contains "refused under uid 0"
  run_return --guard tok
  assert_rc 3
  run_return reboot
  assert_rc 3
  assert_trace_empty
  fake_uid 1000
  run_notest "$STAGE/bin/asoft_return.sh" app
  assert_rc 2
  assert_out_contains "not root"
  run_notest "$STAGE/bin/asoft_return.sh" reboot
  assert_rc 2
  run_notest "$STAGE/bin/asoft_return.sh" --guard tok
  assert_rc 2
}
reg R-02 root_and_test_mode

test_R03() {
  # the session folder is gone: no session to end, and nothing was changed
  good_phone
  run_return app
  assert_rc 0
  assert_out_contains "no open session"
  assert_no_trace '^PROP'
  assert_no_trace '^SIGNAL'
  # SIGHUP and SIGPIPE do not stop a return: closing standard output early does not end it
  ret_reset
  ret_session
  ret_early
  env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" "$SH" "$STAGE/bin/asoft_return.sh" app 2>/dev/null | head -n 1 > /dev/null
  assert_eq returned "$(ret_state)" "the return finished although its reader went away"
}
reg R-03 no_session_and_sigpipe

test_R04() {
  # the watcher that started the return (its pid is the return's parent) is not signalled (R-7.11.3); the fixture's
  # other watcher is. The parent of the return is the process running this test: ask a child for its parent.
  ret_session
  "$SH" -c 'echo $PPID' > "$TW/ppid"
  _me=$(cat "$TW/ppid")
  add_proc "$_me" sh "$BUSYBOX_L setsid $SH $STAGE/bin/asoft_session.sh --watch 600"
  printf '%s\n' "$_me" > "$STAGE/control/watcher.pid"
  ret_run watcher
  assert_inplace
  assert_no_trace "^SIGNAL KILL $_me\$"
  assert_dir "$T/proc/$_me"
  ret_reset
  ret_session
  ret_run watcher
  assert_inplace
  assert_trace_order '^SIGNAL KILL 20001$'
}
reg R-04 watcher_parent_is_not_signalled
