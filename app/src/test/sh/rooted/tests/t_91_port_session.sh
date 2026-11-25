# T-104 to T-111: the port file (port.conf) in the session script: the preflight's checks, the copies, the engine's
# start, and every key that names a node of the phone (clocks, GPU, watchdog). Spec section 15.

# _pf_refused <label> <words the refusal must hold>: the preflight on the phone as it is now refuses with one line
_pf_refused() {
  run_pf
  assert_rc 2 "$1"
  assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "$1: one line and no rows"
  assert_match '^@@REFUSED ' "$OUT" "$1"
  assert_contains "$OUT" "$2" "$1"
}

test_T104() {
  # missing: the stage has none
  pf_fresh
  rm -f "$STAGE/bin/port.conf"
  _pf_refused missing "the stage has no port.conf: set the mode up again"
  # a link (a dangling one too) and a file that is not root's are not used
  pf_fresh
  rm -f "$STAGE/bin/port.conf"
  ln -s "$TESTS/golden-s25.port.conf" "$STAGE/bin/port.conf"
  _pf_refused link "bin/port.conf is not a regular file of root's"
  pf_fresh
  rm -f "$STAGE/bin/port.conf"
  ln -s "$TW/nowhere" "$STAGE/bin/port.conf"
  _pf_refused dangling_link "bin/port.conf is not a regular file of root's"
  pf_fresh
  chmod 660 "$STAGE/bin/port.conf"
  _pf_refused group_writable "bin/port.conf is not a regular file of root's"
  pf_fresh
  rm -f "$STAGE/bin/port.conf"
  mkdir "$STAGE/bin/port.conf"
  _pf_refused folder "bin/port.conf is not a regular file of root's"
  # the reader's refusals come through with their line numbers
  pf_fresh
  true > "$STAGE/bin/port.conf"
  _pf_refused empty "bin/port.conf is not usable (the file is empty)"
  pf_fresh
  pc_set thermal.skin '430 450'
  _pf_refused bad_value "bin/port.conf is not usable (line 15: a character in the value"
  pf_fresh
  printf 'thermal.skin_hyst=20\n' >> "$STAGE/bin/port.conf"
  _pf_refused twice "bin/port.conf is not usable (line 58: the key thermal.skin_hyst is there twice"
  pf_fresh
  printf 'port.id=samsung/pa3q\r\n' > "$TW/crlf.conf"
  cat "$TW/crlf.conf" > "$STAGE/bin/port.conf"
  _pf_refused crlf "bin/port.conf is not usable (line 1: a character in the value"
  pf_fresh
  pc_text 'port.device=pa3q\nport.soc=SM8750\nbroken line\n'
  _pf_refused no_equals "bin/port.conf is not usable (line 3: not key=value"
  # another phone: the device or the SoC differs, is empty or is not there
  pf_fresh
  pc_set port.device e3q
  _pf_refused other_device "port.conf is for another phone (it names device 'e3q' with SoC 'SM8750'; this phone is device 'pa3q' with SoC 'SM8750')"
  pf_fresh
  pc_set port.soc SM8650
  _pf_refused other_soc "port.conf is for another phone"
  pf_fresh
  pc_set port.device ''
  _pf_refused empty_device "port.conf is for another phone"
  pf_fresh
  pc_del port.soc
  _pf_refused no_soc "port.conf is for another phone"
  pf_fresh
  pc_del port.device
  _pf_refused no_device "port.conf is for another phone"
  # the S24 with the S25's file, and the S25 with the S24's
  rm -rf "$T"
  mkdir -p "$T"
  new_phone
  good_phone s24
  PF_ARGS="bin/xnuhost 1 full"
  RUN_ENV=
  ph_port s25
  _pf_refused s24_with_s25_file "port.conf is for another phone (it names device 'pa3q' with SoC 'SM8750'; this phone is device 'e3q' with SoC 'SM8650')"
  pf_fresh
  ph_port s24
  _pf_refused s25_with_s24_file "port.conf is for another phone"
  # the format: another one is refused, none is read as 1; an unknown key is ignored (the answer is the same)
  pf_fresh
  run_pf
  assert_rc 0
  _good_answer=$OUT
  pf_fresh
  pc_set port.format 2
  _pf_refused format_2 "port.conf has format 2 and these scripts read format 1; update the app"
  pf_fresh
  pc_del port.format
  run_pf
  assert_rc 0 "no format key"
  assert_eq "$_good_answer" "$OUT" "no format key: the same answer"
  pf_fresh
  printf 'zz.unknown=1\n' >> "$STAGE/bin/port.conf"
  run_pf
  assert_rc 0 "an unknown key"
  assert_eq "$_good_answer" "$OUT" "an unknown key: the same answer"
  # keys that are not there are no reason to refuse (the features they name are off)
  pf_fresh
  for _k in thermal.skin clocks.cpu_limit_dir clocks.gpu_cap clocks.gpu_cap_table gpu.sysfs watchdog.devices back.composer back.launcher; do
    pc_del $_k
  done
  run_pf
  assert_rc 0 "keys that are not there"
  assert_eq "$_good_answer" "$OUT"
  # the file is looked at after the stage's scripts and before the set: the first fault in section 5's order wins
  pf_fresh
  rm -f "$STAGE/bin/port.conf" "$STAGE/runtime/bin/xnuhost"
  _pf_refused port_before_runtime "the stage has no port.conf"
  # the root script's preflight verb passes the refusal on
  pf_fresh
  rm -f "$STAGE/bin/port.conf"
  run_root preflight bin/xnuhost 1 full
  assert_rc 2
  assert_eq "@@REFUSED the stage has no port.conf: set the mode up again" "$OUT"
}
reg T-104 preflight_port_file

test_T105() {
  # --session: the same checks at its start, and nothing of Android or of the stage is touched
  for _how in missing bad other link; do
    sess_reset
    sess_phone
    case $_how in
      missing) rm -f "$STAGE/bin/port.conf"; _w="the stage has no port.conf" ;;
      bad) pc_set thermal.skin 'x y'; _w="bin/port.conf is not usable (line 15: " ;;
      other) pc_set port.soc SM8650; _w="port.conf is for another phone" ;;
      link) rm -f "$STAGE/bin/port.conf"; ln -s "$TESTS/golden-s25.port.conf" "$STAGE/bin/port.conf"; _w="not a regular file of root's" ;;
    esac
    run_sess
    assert_rc 2 "$_how"
    assert_contains "$OUT" "refused: " "$_how"
    assert_contains "$OUT" "$_w" "$_how"
    assert_nofile "$STAGE/control" "$_how: no control folder"
    assert_nofile "$STAGE/session/port.conf" "$_how: nothing copied"
    assert_no_trace '^(PROP|SPAWN|SIGNAL|MOUNT|RUN) ' "$_how"
    assert_no_trace '^WRITE /sys/(devices|kernel|class|power)' "$_how"
  done
}
reg T-105 session_refuses_port_file

test_T106() {
  sess_phone
  run_sess
  assert_rc 0
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  # the file that was checked is copied for the return (control/) and for the engine (session/)
  cmp -s "$STAGE/bin/port.conf" "$STAGE/control/port.conf" || fail "control/port.conf is not the stage's file"
  cmp -s "$STAGE/bin/port.conf" "$STAGE/session/port.conf" || fail "session/port.conf is not the stage's file"
  assert_mode "$STAGE/control/port.conf" 600
  assert_mode "$STAGE/session/port.conf" 600
  assert_contains "$OUT" "port.conf samsung/pa3q is copied to control/ and session/ (57 keys)"
  assert_not_contains "$OUT" "do not know"
  assert_not_contains "$OUT" "is empty; what it names is skipped"
  assert_not_contains "$OUT" "is not in the file"
  # the copy is what was read: a rebuilt session folder has the new file, an unknown key is named once and ignored
  sess_reset
  sess_phone
  printf 'zz.unknown=1\nyy.other=2\n' >> "$STAGE/bin/port.conf"
  run_sess
  assert_rc 0
  assert_contains "$OUT" "keys these scripts do not know are ignored: zz.unknown yy.other"
  cmp -s "$STAGE/bin/port.conf" "$STAGE/session/port.conf" || fail "session/port.conf differs"
  assert_eq 59 "$(wc -l < "$STAGE/session/port.conf" | tr -d ' ')"
  # the copy is made before anything of Android is touched: the stage's folder after a session that could not
  # start has no half copy left to trust (a session that stops early rebuilds control/ and session/ next time)
  sess_reset
  sess_phone
  mkdir -p "$STAGE/control" "$STAGE/session"
  printf 'old\n' > "$STAGE/session/port.conf"
  printf 'old\n' > "$STAGE/control/port.conf"
  run_sess
  assert_rc 0
  cmp -s "$STAGE/bin/port.conf" "$STAGE/session/port.conf" || fail "an old session/port.conf was not replaced"
  cmp -s "$STAGE/bin/port.conf" "$STAGE/control/port.conf" || fail "an old control/port.conf was not replaced"
}
reg T-106 session_copies_port_file

test_T107() {
  # --inner: the engine is told where the file is, and the file is looked at once more inside the cover
  inner_phone
  run_inner
  assert_rc 0
  assert_contains "$(trace_body | grep '^EXEC ')" "ONEIOS_PORT=/data/session/port.conf"
  # a file that is not there, a bad one, a link: the engine is not started
  for _how in missing bad link empty; do
    inner_phone
    case $_how in
      missing) rm -f "$STAGE/session/port.conf"; _w="not a readable regular file" ;;
      bad) printf 'a.b=1\na.b=2\n' > "$STAGE/session/port.conf"; _w="line 2: the key a.b is there twice" ;;
      link) rm -f "$STAGE/session/port.conf"; ln -s "$STAGE/bin/port.conf" "$STAGE/session/port.conf"; _w="not a readable regular file" ;;
      empty) true > "$STAGE/session/port.conf"; _w="the file is empty" ;;
    esac
    run_inner
    assert_rc 70 "$_how"
    assert_contains "$OUT" "session/port.conf is not usable ($_w); the engine is not started" "$_how"
    assert_no_trace '^EXEC ' "$_how"
  done
}
reg T-107 inner_port_file

# ---- the nodes the port file names ----------------------------------------------------------------------------

# the S25's clock and GPU nodes as the made-up phone's session leaves them in base/clocks
_acme_clocks="/sys/devices/system/cpu/acme_limit/cpufreq_max_limit 2000000 -1
/sys/devices/system/cpu/acme_limit/cpufreq_min_limit -1 -1
/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 400000 307200
/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 3532800 3532800
/sys/devices/system/cpu/cpufreq/policy6/scaling_min_freq 400000 307200
/sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq 3532800 3532800
/sys/kernel/acmegpu/cap_clock 500 800
/sys/class/acmegl/acmegl0/max_gpuclk 600000000 1000000000"

test_T108() {
  # a phone of another make: its nodes carry other names; the S25's nodes are on the phone too and are left alone
  pcv_phone
  run_sess
  assert_rc 0
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  assert_file_eq "$STAGE/control/base/clocks" "$_acme_clocks"
  assert_contains "$OUT" "baseline clocks: /sys/devices/system/cpu/acme_limit/cpufreq_max_limit 2000000, "
  assert_contains "$OUT" "/sys/class/acmegl/acmegl0/max_gpuclk 600000000; thermal_pwrlevel 3"
  assert_trace_order '^PROP ctl.stop zygote$' \
    '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_max_limit -1$' '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_min_limit -1$' \
    '^WRITE /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 3532800$' \
    '^WRITE /sys/kernel/acmegpu/cap_clock 800$' '^WRITE /sys/class/acmegl/acmegl0/max_gpuclk 1000000000$' '^SPAWN stop-loop '
  assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
  assert_no_trace '^WRITE /sys/kernel/gpu/'
  assert_no_trace '^WRITE /sys/class/kgsl/'
  assert_contains "$OUT" "acme_limit limit_stat: acme stat"
  assert_contains "$OUT" "acmegl0 thermal_pwrlevel: 3"
  assert_contains "$OUT" "acmegl0 max_gpuclk: 600000000"
  assert_not_contains "$OUT" "cpufreq_limit limit_stat"
  assert_not_contains "$OUT" "kgsl"
  # the watchdogs: the made-up names are recorded and fed; the S25's /dev/watchdog and /dev/softdog, which
  # system_server holds and which are character devices here, are neither
  assert_file_eq "$STAGE/control/softdog_nodes" "/dev/acmedog
/dev/watchdogx"
  assert_trace_order '^PROP ctl.stop zygote$' '^WRITE /dev/acmedog V$' '^WRITE /dev/watchdogx V$' '^SPAWN feeder '
  assert_no_trace '^WRITE /dev/watchdog V$'
  assert_no_trace '^WRITE /dev/softdog V$'
  assert_contains "$OUT" "software watchdog /dev/acmedog: V written"
  # the file for the return is the file of this phone
  assert_grep "$STAGE/control/port.conf" '^clocks.cpu_limit_dir=/sys/devices/system/cpu/acme_limit$'
}
reg T-108 session_port_other_make

# _clocks_of: base/clocks without the generic cpufreq policy lines
_clocks_of() {
  grep -v '/cpufreq/policy' "$STAGE/control/base/clocks"
}

test_T109() {
  # clocks.cpu_limit_dir: empty and absent switch it off (a line says which); set to another folder, that one is used
  for _how in empty absent; do
    sess_phone
    if [ $_how = empty ]; then pc_set clocks.cpu_limit_dir ''; else pc_del clocks.cpu_limit_dir; fi
    run_sess
    assert_rc 0 "$_how"
    assert_eq "/sys/kernel/gpu/gpu_max_clock 600 903
/sys/class/kgsl/kgsl-3d0/max_gpuclk 700000000 900000000" "$(_clocks_of)" "$_how: no CPU limit lines"
    assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit' "$_how"
    assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4
    assert_trace_count '^WRITE /sys/kernel/gpu/gpu_max_clock 903$' 1
    assert_not_contains "$OUT" "limit_stat"
    if [ $_how = empty ]; then
      assert_contains "$OUT" "port.conf: clocks.cpu_limit_dir is empty; what it names is skipped"
    else
      assert_contains "$OUT" "port.conf: clocks.cpu_limit_dir is not in the file; what it names is skipped"
    fi
    sess_reset
  done
  sess_phone
  put_file "$T/sys/devices/system/cpu/other_limit/cpufreq_max_limit" 1111111
  put_file "$T/sys/devices/system/cpu/other_limit/cpufreq_min_limit" -1
  pc_set clocks.cpu_limit_dir /sys/devices/system/cpu/other_limit
  run_sess
  assert_rc 0
  assert_eq "/sys/devices/system/cpu/other_limit/cpufreq_max_limit 1111111 -1
/sys/devices/system/cpu/other_limit/cpufreq_min_limit -1 -1
/sys/kernel/gpu/gpu_max_clock 600 903
/sys/class/kgsl/kgsl-3d0/max_gpuclk 700000000 900000000" "$(_clocks_of)"
  assert_trace_count '^WRITE /sys/devices/system/cpu/other_limit/cpufreq_max_limit -1$' 1
  assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
  # clocks.gpu_cap: empty: no cap line, and its table is not looked at; the other GPU line stays
  sess_reset
  sess_phone
  pc_set clocks.gpu_cap ''
  run_sess
  assert_rc 0
  assert_no_grep "$STAGE/control/base/clocks" 'gpu_max_clock'
  assert_grep "$STAGE/control/base/clocks" '^/sys/class/kgsl/kgsl-3d0/max_gpuclk 700000000 900000000$'
  assert_no_trace '^WRITE /sys/kernel/gpu/'
  assert_contains "$OUT" "port.conf: clocks.gpu_cap is empty; what it names is skipped"
  # clocks.gpu_cap_table empty: the cap's top is not known, so the cap is left as it is
  sess_reset
  sess_phone
  pc_set clocks.gpu_cap_table ''
  run_sess
  assert_rc 0
  assert_no_grep "$STAGE/control/base/clocks" 'gpu_max_clock'
  assert_no_trace '^WRITE /sys/kernel/gpu/'
  assert_contains "$OUT" "port.conf: clocks.gpu_cap_table is empty; what it names is skipped"
  sess_reset
  sess_phone
  pc_del clocks.gpu_cap_table
  run_sess
  assert_no_grep "$STAGE/control/base/clocks" 'gpu_max_clock'
  assert_contains "$OUT" "port.conf: clocks.gpu_cap_table is not in the file"
  # gpu.sysfs: empty: no max_gpuclk line, no pwrlevel in the baseline line, no GPU log lines, no write
  sess_reset
  sess_phone
  pc_set gpu.sysfs ''
  run_sess
  assert_rc 0
  assert_no_grep "$STAGE/control/base/clocks" 'kgsl'
  assert_no_trace '^WRITE /sys/class/kgsl/'
  assert_not_contains "$OUT" "thermal_pwrlevel"
  assert_not_contains "$OUT" "kgsl"
  assert_contains "$OUT" "port.conf: gpu.sysfs is empty; what it names is skipped"
  assert_grep "$STAGE/control/base/clocks" '^/sys/kernel/gpu/gpu_max_clock 600 903$'
  # all three off: the generic policy nodes are the only clock lines, and the session goes on
  sess_reset
  sess_phone
  pc_set clocks.cpu_limit_dir ''
  pc_set clocks.gpu_cap ''
  pc_set gpu.sysfs ''
  run_sess
  assert_rc 0
  assert_eq "" "$(_clocks_of)"
  assert_eq 4 "$(grep -c . "$STAGE/control/base/clocks")"
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  # a value of the wrong shape names a node that is never read or written; a line says so
  sess_reset
  sess_phone
  pc_set clocks.cpu_limit_dir /sys/devices/system/cpu/a/b
  pc_set clocks.gpu_cap /sys/kernel/gpu
  pc_set gpu.sysfs /sys/class/kgsl
  run_sess
  assert_rc 0
  assert_eq "" "$(_clocks_of)"
  assert_contains "$OUT" "port.conf: clocks.cpu_limit_dir '/sys/devices/system/cpu/a/b' is not a node of the shape /sys/devices/system/cpu/<name>...; it is never touched"
  assert_contains "$OUT" "port.conf: clocks.gpu_cap '/sys/kernel/gpu' is not a node"
  assert_contains "$OUT" "port.conf: gpu.sysfs '/sys/class/kgsl' is not a node"
  for _bad in /data/local/tmp /sys/devices/system/cpu /sys/devices/system/cpu/ /sys/devices/system/cpux/y /etc/passwd /sys/devices/system/cpu/cpufreq_limit/; do
    sess_reset
    sess_phone
    pc_set clocks.cpu_limit_dir "$_bad"
    run_sess
    assert_rc 0 "[$_bad]"
    assert_eq "/sys/kernel/gpu/gpu_max_clock 600 903
/sys/class/kgsl/kgsl-3d0/max_gpuclk 700000000 900000000" "$(_clocks_of)" "the folder [$_bad] is not used"
  done
}
reg T-109 session_port_clock_keys

test_T110() {
  # watchdog.devices: empty and absent: nothing is fed, no feeder is started, nothing is recorded; one line says so
  for _how in empty absent; do
    sess_reset
    sess_phone
    if [ $_how = empty ]; then pc_set watchdog.devices ''; else pc_del watchdog.devices; fi
    run_sess
    assert_rc 0 "$_how"
    assert_no_trace '^WRITE /dev/(watchdog|softdog)' "$_how"
    assert_no_trace '^SPAWN feeder ' "$_how"
    assert_eq 0 "$(size_of "$STAGE/control/softdog_nodes")" "$_how: nothing recorded"
    assert_contains "$OUT" "no watchdog device is named in the port file: none is fed and no feeder is started" "$_how"
    assert_trace_order '^SPAWN stop-loop ' '^SPAWN usb-watch ' '^SPAWN inner '
  done
  # one device only: that one is fed and recorded, the other is not
  sess_reset
  sess_phone
  put_link /dev/softdog "$T/proc/1500/fd/5"
  pc_set watchdog.devices /dev/softdog
  run_sess
  assert_rc 0
  assert_trace_order '^PROP ctl.stop zygote$' '^WRITE /dev/softdog V$' '^SPAWN feeder '
  assert_no_trace '^WRITE /dev/watchdog V$'
  assert_file_eq "$STAGE/control/softdog_nodes" "/dev/softdog"
  # the golden list: both, in the file's order, as before
  sess_reset
  sess_phone
  run_sess
  assert_trace_order '^WRITE /dev/watchdog V$' '^WRITE /dev/softdog V$' '^SPAWN feeder '
  # an item that is not /dev/<3 to 16 of a-z 0-9 _>: left out with a line, the others are used
  sess_reset
  sess_phone
  put_link /dev/watchdog1 "$T/proc/1500/fd/5"
  printf '%s\n' /dev/watchdog /dev/softdog /dev/watchdog1 > "$TD/chardevs"
  pc_set watchdog.devices /dev/ab,/dev/watchdog/x,/dev/Watchdog,/dev/1abc,/dev/watchdog1,/etc/x,/dev/abcdefghijklmnopq,/dev/softdog
  run_sess
  assert_rc 0
  assert_trace_order '^WRITE /dev/watchdog1 V$' '^WRITE /dev/softdog V$' '^SPAWN feeder '
  assert_no_trace '^WRITE /dev/watchdog V$'
  assert_contains "$OUT" "port.conf: watchdog.devices item '/dev/ab' is not /dev/<name>; it is never written"
  assert_contains "$OUT" "watchdog.devices item '/dev/watchdog/x' is not /dev/<name>"
  assert_contains "$OUT" "watchdog.devices item '/dev/Watchdog' is not /dev/<name>"
  assert_contains "$OUT" "watchdog.devices item '/dev/1abc' is not /dev/<name>"
  assert_contains "$OUT" "watchdog.devices item '/etc/x' is not /dev/<name>"
  assert_contains "$OUT" "watchdog.devices item '/dev/abcdefghijklmnopq' is not /dev/<name>"
  assert_file_eq "$STAGE/control/softdog_nodes" "/dev/watchdog1"
  # only items of the wrong shape: the same as an empty key
  sess_reset
  sess_phone
  pc_set watchdog.devices /dev/ab,/etc/x
  run_sess
  assert_rc 0
  assert_no_trace '^WRITE /dev/'
  assert_no_trace '^SPAWN feeder '
  assert_contains "$OUT" "port.conf: no watchdog device is named; none is fed"
}
reg T-110 session_port_watchdog_key

test_T111() {
  # base/clocks is the session's own record, but a line in it is still checked against the port file before a write
  cat > "$TW/inject" <<'EOF'
/sys/class/thermal/thermal_zone0/trip_point_0_temp 100 200
/sys/devices/system/cpu/cpufreq/policy0/../../../../power/wake_lock 1 2
/sys/devices/system/cpu/cpufreq_limit/../x 1 2
/sys/devices/system/cpu/cpufreq_limit/limit_stat 1 2
/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit/x 1 2
/sys/devices/system/cpu/acme_limit/cpufreq_max_limit 1 2
/sys/kernel/gpu/gpu_freq_table 1 2
/sys/kernel/gpu/gpu_max_clock abc 6
/sys/kernel/acmegpu/cap_clock 1 2
/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel 0 1
/sys/class/kgsl/kgsl-3d0/gpu_available_frequencies 1 2
/sys/class/kgsl/other/max_gpuclk 1 2
/sys/class/acmegl/acmegl0/max_gpuclk 1 2
/sys/class/acmegl/acmegl0/thermal_pwrlevel 0 1
/sys/class/acmegl/acmegl0/gpu_available_frequencies 1 2
/sys/power/wake_lock 1 2
/sys/devices/system/cpu/cpufreq/policy0/x/scaling_min_freq 5 6
EOF
  # the S25's file: its three port nodes are written (a line of them is as good as the session's own), nothing else is
  sess_phone
  hook_act_on '*PROP\ ctl.stop\ zygote' "cat \"$TW/inject\" >> \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/base/clocks\"; printf '%s\\n' '/sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 7 8' >> \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/base/clocks\""
  run_sess
  assert_rc 0
  assert_no_trace 'thermal'
  assert_no_trace '\.\.'
  assert_no_trace '^WRITE /sys/power/wake_lock 2$'
  assert_no_trace 'acme'
  assert_no_trace 'limit_stat'
  assert_no_trace 'gpu_freq_table'
  assert_no_trace 'gpu_available_frequencies'
  assert_no_trace 'kgsl-3d0/thermal_pwrlevel'
  assert_no_trace 'kgsl/other'
  assert_no_trace 'policy0/x/'
  assert_no_trace 'gpu_max_clock abc'
  assert_no_trace 'cpufreq_max_limit/x'
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 8$' 1
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit -1$' 1
  assert_trace_count '^WRITE /sys/kernel/gpu/gpu_max_clock 903$' 1
  assert_trace_count '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 900000000$' 1
  # the made-up phone's file: its nodes, and none of the S25's names
  sess_reset
  pcv_phone
  cat >> "$TW/inject" <<'EOF'
/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 7 8
/sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 7 8
/sys/kernel/gpu/gpu_max_clock 7 8
/sys/class/kgsl/kgsl-3d0/max_gpuclk 7 8
/sys/devices/system/cpu/acme_limit/cpufreq_min_limit 7 8
EOF
  hook_act_on '*PROP\ ctl.stop\ zygote' "cat \"$TW/inject\" >> \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/base/clocks\""
  run_sess
  assert_rc 0
  assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
  assert_no_trace '^WRITE /sys/kernel/gpu/'
  assert_no_trace '^WRITE /sys/class/kgsl/'
  assert_no_trace 'thermal'
  assert_no_trace 'limit_stat'
  assert_no_trace 'acmegl0/thermal_pwrlevel'
  assert_no_trace 'acmegl0/gpu_available_frequencies'
  assert_no_trace 'kgsl'
  assert_trace_count '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_max_limit 2$' 1
  assert_trace_count '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_min_limit 8$' 1
  assert_trace_count '^WRITE /sys/kernel/acmegpu/cap_clock 2$' 1
  assert_trace_count '^WRITE /sys/class/acmegl/acmegl0/max_gpuclk 2$' 1
  # every port key of the three empty: only the generic policy nodes may be written
  sess_reset
  sess_phone
  pc_set clocks.cpu_limit_dir ''
  pc_set clocks.gpu_cap ''
  pc_set gpu.sysfs ''
  cat >> "$TW/inject" <<'EOF'
/sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 9 10
EOF
  hook_act_on '*PROP\ ctl.stop\ zygote' "cat \"$TW/inject\" >> \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/base/clocks\""
  run_sess
  assert_rc 0
  assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
  assert_no_trace '^WRITE /sys/devices/system/cpu/acme_limit'
  assert_no_trace '^WRITE /sys/kernel/'
  assert_no_trace '^WRITE /sys/class/'
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 10$' 1
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 3532800$' 1
}
reg T-111 session_port_clock_allow_list

test_T112() {
  # the feeder reads the session's copy of the file, else the stage's, and feeds what watchdog.devices names
  hp_watchdogs
  put_file "$T/dev/acmedog"
  printf '%s\n' /dev/watchdog /dev/softdog /dev/acmedog /dev/watchdog1 /dev/watchdog2 > "$TD/chardevs"
  : > "$STAGE/control/softdog_nodes"
  pc_set watchdog.devices /dev/watchdog
  cp "$STAGE/bin/port.conf" "$STAGE/control/port.conf"
  pc_set watchdog.devices /dev/softdog
  hp_mark_after 1 feeder.off
  hp_limit 60
  run_helper --feed
  assert_rc 0
  # the session's copy wins over the stage's: /dev/watchdog (and the kernel's active software watchdog, watchdog2)
  assert_trace_count '^WRITE /dev/watchdog V$' 1
  assert_trace_count '^WRITE /dev/watchdog2 V$' 1
  assert_no_trace '^WRITE /dev/softdog '
  assert_grep "$STAGE/control/feeder.log" ' /dev/watchdog:written /dev/watchdog2:written$'
  # no copy: the stage's file
  hp_reset_run
  rm -f "$STAGE/control/port.conf" "$STAGE/control/feeder.log"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_trace_count '^WRITE /dev/softdog V$' 1
  assert_no_trace '^WRITE /dev/watchdog V$'
  assert_grep "$STAGE/control/feeder.log" ' /dev/softdog:written /dev/watchdog2:written$'
  # a bad copy is not used; the stage's file is
  hp_reset_run
  rm -f "$STAGE/control/feeder.log"
  printf 'a.b=1\na.b=2\n' > "$STAGE/control/port.conf"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_trace_count '^WRITE /dev/softdog V$' 1
  # an empty key: nothing is fed, the kernel's software watchdogs are not looked for, the log says so
  hp_reset_run
  rm -f "$STAGE/control/port.conf" "$STAGE/control/feeder.log"
  pc_set watchdog.devices ''
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_no_trace '^WRITE /dev/'
  assert_grep "$STAGE/control/feeder.log" 'no watchdog device'
  # the nodes system_server held are still fed when the key is empty (they were recorded by the session)
  hp_reset_run
  rm -f "$STAGE/control/feeder.log"
  printf '%s\n' /dev/watchdog1 > "$STAGE/control/softdog_nodes"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_trace_count '^WRITE /dev/watchdog1 V$' 1
  assert_no_trace '^WRITE /dev/watchdog2 '
  # no usable file anywhere: the recorded nodes only, and the feeder says why
  hp_reset_run
  rm -f "$STAGE/control/feeder.log" "$STAGE/bin/port.conf"
  hp_mark_after 1 feeder.off
  run_helper --feed
  assert_rc 0
  assert_trace_count '^WRITE /dev/watchdog1 V$' 1
  assert_no_trace '^WRITE /dev/watchdog V$'
  assert_contains "$OUT" "the feeder found no usable port.conf; it feeds only the nodes system_server held"
}
reg T-112 feeder_port_file
