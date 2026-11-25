# T-113 to T-119: the port file (port.conf) in the return script: which copy it reads, what it takes from it, and that
# it never stops or fails because of it. Spec section 15.

# _rp_ctl: the session's copy of the port file as the fixture left it
_rp_ctl() { printf '%s' "$STAGE/control/port.conf"; }

# _rp_base_prop <name> <value>: a line of the baseline dump (what the property was at the switch)
_rp_base_prop() {
  printf '[%s]: [%s]\n' "$1" "$2" >> "$STAGE/control/base/props"
}

# _rp_no_clock_node_of_the_port: no clock node that only the port file names was written
_rp_no_port_clock() {
  assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
  assert_no_trace '^WRITE /sys/kernel/gpu/'
  assert_no_trace '^WRITE /sys/class/kgsl/'
}

test_T113() {
  # the session's copy is read: the line says so and the names in it are used
  ret_session
  ret_run app
  assert_inplace
  assert_out_contains "port.conf samsung/pa3q read from control/port.conf: composer names 'vendor.qti.hardware.display.composer vendor.hwcomposer-3', restart 'perfmond', second zygote 'zygote_next', launcher 'com.sec.android.app.launcher'"
  assert_out_contains "clock nodes '/sys/devices/system/cpu/cpufreq_limit' '/sys/kernel/gpu/gpu_max_clock' '/sys/class/kgsl/kgsl-3d0'"
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_trace_count '^PROP ctl.restart perfmond$' 1
  assert_trace_count '^PROP ctl.restart media.tuner$' 1
  # the session's copy wins over the stage's file (here they differ)
  ret_reset
  ret_session
  pc_set back.composer vendor.zzz.composer "$(_rp_ctl)"
  set_prop init.svc.vendor.zzz.composer running
  set_prop init.svc_debug_pid.vendor.zzz.composer 910
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.zzz.composer$' 1
  assert_no_trace '^PROP ctl.restart vendor.qti.hardware.display.composer$'
  assert_out_contains "port.conf samsung/pa3q read from control/port.conf"
  # no copy in control/: the stage's file
  ret_reset
  ret_session
  rm -f "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_out_contains "port.conf samsung/pa3q read from bin/port.conf"
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_trace_count '^PROP ctl.restart perfmond$' 1
  # the copy is bad, the stage's file is good: the stage's file is read and the copy is named in the log
  ret_reset
  ret_session
  printf 'a.b=1\na.b=2\n' > "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_out_contains "port.conf: control/port.conf is not usable (line 2: the key a.b is there twice)"
  assert_out_contains "port.conf samsung/pa3q read from bin/port.conf"
  assert_trace_count '^PROP ctl.restart perfmond$' 1
  # the early path (Android was never stopped) puts the clocks back by the port file too
  ret_reset
  ret_session
  ret_early
  ret_run app
  assert_early_inplace
  assert_trace_order '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 680000000$' '^WRITE /sys/kernel/gpu/gpu_max_clock 680000000$' \
    '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit 300000$' '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2054400$'
}
reg T-113 return_reads_port_file

# the return must complete on its generic discoveries whatever the file is
_rp_generic_checks() { # label
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_no_trace '^PROP ctl.restart perfmond$'
  assert_no_trace '^PROP ctl.restart zygote_next$'
  assert_trace_count '^PROP ctl.restart media.tuner$' 1
  _rp_no_port_clock
  assert_out_contains "no usable port.conf: the return uses its generic searches"
}

test_T114() {
  # the fixture keeps the S25's names in the live properties and in the baseline; a process and a baseline line for the
  # second zygote are added, so that its restart would show if the name were still built in
  for _how in none bad_both bad_ctl_no_stage folder link group_writable empty huge cr nul too_long no_lf; do
    ret_reset
    ret_session
    add_proc 3000 zygote_next zygote_next
    _rp_base_prop init.svc.zygote_next running
    _f=$(_rp_ctl)
    case $_how in
      none) rm -f "$_f" "$STAGE/bin/port.conf" ;;
      bad_both) printf 'a.b=1\na.b=2\n' > "$_f"; printf 'broken\n' > "$STAGE/bin/port.conf" ;;
      bad_ctl_no_stage) printf 'a.b=1\na.b=2\n' > "$_f"; rm -f "$STAGE/bin/port.conf" ;;
      folder) rm -f "$_f" "$STAGE/bin/port.conf"; mkdir "$_f" "$STAGE/bin/port.conf" ;;
      link) rm -f "$_f" "$STAGE/bin/port.conf"; ln -s "$TESTS/golden-s25.port.conf" "$_f"; ln -s "$TESTS/golden-s25.port.conf" "$STAGE/bin/port.conf" ;;
      group_writable) chmod 660 "$_f" "$STAGE/bin/port.conf" ;;
      empty) true > "$_f"; true > "$STAGE/bin/port.conf" ;;
      huge) awk 'BEGIN { for (i = 1; i <= 200000; i++) printf "t.k%d=value%d\n", i, i }' > "$_f"; cp "$_f" "$STAGE/bin/port.conf" ;;
      cr) sed 's/$/\r/' "$TESTS/golden-s25.port.conf" > "$_f"; cp "$_f" "$STAGE/bin/port.conf" ;;
      nul) printf 'a.b=x\000y\n' > "$_f"; cp "$_f" "$STAGE/bin/port.conf" ;;
      too_long) printf 't.k=%s\n' "$(_rep x 601)" > "$_f"; cp "$_f" "$STAGE/bin/port.conf" ;;
      no_lf) printf 'a.b=1' > "$_f"; cp "$_f" "$STAGE/bin/port.conf" ;;
    esac
    ret_run app
    _rp_generic_checks "$_how"
    assert_out_contains "port.conf: " "$_how"
  done
  # the clocks that need no port file are still put back, on the main path as on the early one
  ret_reset
  ret_session
  rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf"
  ret_run app
  assert_inplace
  assert_trace_order '^WRITE /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq 2745600$' \
    '^WRITE /sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 307200$'
  _rp_no_port_clock
  ret_reset
  ret_session
  ret_early
  rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf"
  ret_run app
  assert_early_inplace
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4
  _rp_no_port_clock
  assert_nofile "$STAGE/control/clocks.set"
  # the launcher check is skipped without the file: an unanswering activity service and a launcher process do not count
  # as up (the unlock never comes: the return restarts the phone at 180 s, as in T-77's row F-24)
  ret_reset
  ret_session
  rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf"
  ret_unlock_at never
  printf '%s\n' 'Error: Unknown service' > "$TD/am"
  add_proc 1700 com.sec.android.app.launcher com.sec.android.app.launcher
  ret_run app
  assert_failsafe F-24 "$(ret_f_pattern 24)"
  # a failsafe of the return works without the file as with it (the composer is not found: F-13)
  ret_reset
  ret_session
  rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf"
  ret_break_F13
  ret_run app
  assert_failsafe F-13 "$(ret_f_pattern 13)"
  # the file goes away while the return runs: the return has read it at its start and goes on
  ret_reset
  ret_session
  hook_act_on '*SIGNAL?TERM?20009*' 'rm -f "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/port.conf" "$ASOFT_TEST_ROOT/data/adb/asoft-ios/bin/port.conf"'
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart perfmond$' 1
}
reg T-114 return_never_depends_on_port_file

test_T115() {
  # back.composer: a list is tried in order, the first whose init.svc.<name> is not empty is the composer
  ret_session
  pc_set back.composer vendor.acme.first,vendor.acme.composer,vendor.qti.hardware.display.composer "$(_rp_ctl)"
  set_prop init.svc.vendor.acme.composer running
  set_prop init.svc_debug_pid.vendor.acme.composer 910
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.acme.composer$' 1
  assert_no_trace '^PROP ctl.restart vendor.qti.hardware.display.composer$'
  # a name of the wrong shape is left out with a line, the rest is used
  ret_reset
  ret_session
  pc_set back.composer bad,1abc,Vendor.x,vendor.qti.hardware.display.composer "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_out_contains "port.conf: back.composer item 'bad' has the wrong shape for a name; it is left out"
  assert_out_contains "back.composer item '1abc' has the wrong shape"
  assert_out_contains "back.composer item 'Vendor.x' has the wrong shape"
  # empty and absent: the search by the shape of the name, which finds this phone's composer all the same
  for _how in empty absent; do
    ret_reset
    ret_session
    del_prop init.svc.vendor.qti.hardware.display.composer
    del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer
    set_prop init.svc.vendor.acme.graphics.composer-service running
    if [ $_how = empty ]; then pc_set back.composer '' "$(_rp_ctl)"; else pc_del back.composer "$(_rp_ctl)"; fi
    ret_run app
    assert_inplace
    assert_trace_count '^PROP ctl.restart vendor.acme.graphics.composer-service$' 1
    assert_out_contains "composer names '-'"
  done
  # a name the port file gives wins over the search even when the search would find another one first
  ret_reset
  ret_session
  set_prop init.svc.vendor.hwcomposer-3 running
  set_prop init.svc_debug_pid.vendor.hwcomposer-3 300
  pc_set back.composer vendor.hwcomposer-3 "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.hwcomposer-3$' 1
  assert_no_trace '^PROP ctl.restart vendor.qti.hardware.display.composer$'
  # only the first six items count; a seventh is not looked at, and a service that does not look like a composer is
  # then not found by the search either (F-13)
  ret_reset
  ret_session
  del_prop init.svc.vendor.qti.hardware.display.composer
  del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer
  set_prop init.svc.vendor.acme.composer running
  set_prop init.svc_debug_pid.vendor.acme.composer 77
  pc_set back.composer vendor.aaa.one,vendor.aaa.two,vendor.aaa.three,vendor.aaa.four,vendor.aaa.five,vendor.aaa.six,vendor.acme.composer "$(_rp_ctl)"
  ret_run app
  assert_failsafe F-13 "$(ret_f_pattern 13)"
  ret_reset
  ret_session
  del_prop init.svc.vendor.qti.hardware.display.composer
  del_prop init.svc_debug_pid.vendor.qti.hardware.display.composer
  set_prop init.svc.vendor.acme.composer running
  set_prop init.svc_debug_pid.vendor.acme.composer 77
  pc_set back.composer vendor.aaa.one,vendor.aaa.two,vendor.aaa.three,vendor.aaa.four,vendor.aaa.five,vendor.acme.composer "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.acme.composer$' 1
}
reg T-115 return_port_composer

test_T116() {
  # back.restart_services: the services named there are restarted when they ran at the switch; media.tuner stays
  # the script's own
  ret_session
  pc_set back.restart_services acmeperf,acmetune "$(_rp_ctl)"
  _rp_base_prop init.svc.acmeperf running
  _rp_base_prop init.svc.acmetune stopped
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart acmeperf$' 1
  assert_no_trace '^PROP ctl.restart acmetune$'
  assert_no_trace '^PROP ctl.restart perfmond$'
  assert_trace_count '^PROP ctl.restart media.tuner$' 1
  assert_trace_order '^PROP ctl.restart wificond$' '^PROP ctl.restart acmeperf$' '^PROP ctl.restart media.tuner$'
  # empty and absent: no extra service; media.tuner is still restarted
  for _how in empty absent; do
    ret_reset
    ret_session
    if [ $_how = empty ]; then pc_set back.restart_services '' "$(_rp_ctl)"; else pc_del back.restart_services "$(_rp_ctl)"; fi
    ret_run app
    assert_inplace
    assert_no_trace '^PROP ctl.restart perfmond$'
    assert_trace_count '^PROP ctl.restart media.tuner$' 1
    assert_out_contains "restart '-'"
  done
  # a name of the wrong shape is left out, the rest is used
  ret_reset
  ret_session
  pc_set back.restart_services x,perfmond "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart perfmond$' 1
  assert_out_contains "port.conf: back.restart_services item 'x' has the wrong shape for a name; it is left out"
  # back.zygote_extra: the second zygote's name; restarted when it has a process and ran at the switch
  ret_reset
  ret_session
  add_proc 3000 zygote_next zygote_next
  _rp_base_prop init.svc.zygote_next running
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart zygote_next$' 1
  assert_trace_order '^RUN timeout 10 vdc volume abort_fuse$' '^PROP ctl.restart zygote_next$' '^PROP ctl.restart netd$'
  ret_reset
  ret_session
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  add_proc 3000 zygote_next zygote_next
  add_proc 3001 zygote_acme zygote_acme
  _rp_base_prop init.svc.zygote_next running
  _rp_base_prop init.svc.zygote_acme running
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart zygote_acme$' 1
  assert_no_trace '^PROP ctl.restart zygote_next$'
  # no process, or it did not run at the switch: no restart
  ret_reset
  ret_session
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  _rp_base_prop init.svc.zygote_acme running
  ret_run app
  assert_inplace
  assert_no_trace 'zygote_acme'
  ret_reset
  ret_session
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  add_proc 3001 zygote_acme zygote_acme
  ret_run app
  assert_inplace
  assert_no_trace 'zygote_acme'
  # empty and absent: the name is not looked for at all, whatever process is there
  for _how in empty absent; do
    ret_reset
    ret_session
    add_proc 3000 zygote_next zygote_next
    _rp_base_prop init.svc.zygote_next running
    if [ $_how = empty ]; then pc_set back.zygote_extra '' "$(_rp_ctl)"; else pc_del back.zygote_extra "$(_rp_ctl)"; fi
    ret_run app
    assert_inplace
    assert_no_trace 'zygote_next'
    assert_trace_count '^PROP ctl.restart netd$' 1
  done
  # a name of the wrong shape: left out
  ret_reset
  ret_session
  pc_set back.zygote_extra Zygote_Next "$(_rp_ctl)"
  add_proc 3000 Zygote_Next Zygote_Next
  _rp_base_prop init.svc.Zygote_Next running
  ret_run app
  assert_inplace
  assert_no_trace 'Zygote_Next'
  assert_out_contains "port.conf: back.zygote_extra item 'Zygote_Next' has the wrong shape for a name; it is left out"
}
reg T-116 return_port_services

test_T117() {
  # back.launcher: when the activity service does not answer, a process of this package counts as "up"
  for _pkg in com.acme.launcher com.sec.android.app.launcher; do
    ret_reset
    ret_session
    pc_set back.launcher "$_pkg" "$(_rp_ctl)"
    printf '%s\n' 'Error: Unknown service' > "$TD/am"
    add_proc 1700 "$_pkg" "$_pkg"
    ret_run app
    assert_inplace
    assert_out_contains "the launcher runs although the activity service does not answer"
    _gap=$(ret_gap_ms 'PROP ctl.start zygote$' 'WRITE /sys/power/wake_unlock asoft_session$')
    awk -v g="$_gap" 'BEGIN { exit !(g >= 22000 && g < 23000) }' || fail "Proof 3 took $_gap ms, expected 22000 ($_pkg)"
  done
  # the package of the port file is the only one looked for: another launcher process does not count, and the
  # phone is restarted at 180 s as in T-77's row F-24
  for _how in other empty absent; do
    ret_reset
    ret_session
    case $_how in
      other) pc_set back.launcher com.acme.launcher "$(_rp_ctl)" ;;
      empty) pc_set back.launcher '' "$(_rp_ctl)" ;;
      absent) pc_del back.launcher "$(_rp_ctl)" ;;
    esac
    ret_unlock_at never
    printf '%s\n' 'Error: Unknown service' > "$TD/am"
    add_proc 1700 com.sec.android.app.launcher com.sec.android.app.launcher
    ret_run app
    assert_failsafe F-24 "$(ret_f_pattern 24)"
    assert_not_contains "$OUT" "the launcher runs although"
  done
  # a name of the wrong shape (a single part, a capital letter, a dot at the end): left out with a line
  for _bad in launcher Com.acme.launcher com.acme.launcher. .com.acme com.1acme.x; do
    ret_reset
    ret_session
    pc_set back.launcher "$_bad" "$(_rp_ctl)"
    ret_unlock_at never
    printf '%s\n' 'Error: Unknown service' > "$TD/am"
    add_proc 1700 "$_bad" "$_bad"
    ret_run app
    assert_failsafe F-24 "$(ret_f_pattern 24)"
    assert_out_contains "port.conf: back.launcher item '$_bad' has the wrong shape for a name; it is left out" "[$_bad]"
  done
}
reg T-117 return_port_launcher

# _rp_acme_port: the control copy names the made-up make's clock nodes
_rp_acme_port() {
  pc_set clocks.cpu_limit_dir /sys/devices/system/cpu/acme_limit "$(_rp_ctl)"
  pc_set clocks.gpu_cap /sys/kernel/acmegpu/cap_clock "$(_rp_ctl)"
  pc_set gpu.sysfs /sys/class/acmegl/acmegl0 "$(_rp_ctl)"
}

test_T118() {
  # the clock nodes to put back are the generic cpufreq policy nodes and the three the port file names, nothing else
  ret_session
  ret_early
  _rp_acme_port
  cat >> "$STAGE/control/base/clocks" <<'EOF'
/sys/devices/system/cpu/acme_limit/cpufreq_max_limit 2000000 -1
/sys/devices/system/cpu/acme_limit/cpufreq_min_limit 100000 -1
/sys/kernel/acmegpu/cap_clock 500 800
/sys/class/acmegl/acmegl0/max_gpuclk 600000000 1000000000
/sys/devices/system/cpu/acme_limit/limit_stat 1 2
/sys/devices/system/cpu/acme_limit/../x 1 2
/sys/devices/system/cpu/acme_limit/cpufreq_max_limit/y 1 2
/sys/kernel/acmegpu/cap_table 1 2
/sys/class/acmegl/acmegl0/thermal_pwrlevel 0 1
/sys/class/acmegl/acmegl0/gpu_available_frequencies 1 2
/sys/class/acmegl/acmegl1/max_gpuclk 1 2
/sys/class/thermal/thermal_zone0/trip_point_0_temp 100 200
/sys/power/wake_lock 1 2
/sys/devices/system/cpu/cpufreq/policy0/x/scaling_min_freq 5 6
/sys/devices/system/cpu/cpufreq/policyX/scaling_min_freq 5 6
EOF
  ret_run app
  assert_early_inplace
  # in reverse order of the file; the S25's own lines of the fixture are not this port's nodes and are not written
  assert_trace_order '^WRITE /sys/class/acmegl/acmegl0/max_gpuclk 600000000$' '^WRITE /sys/kernel/acmegpu/cap_clock 500$' \
    '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_min_limit 100000$' '^WRITE /sys/devices/system/cpu/acme_limit/cpufreq_max_limit 2000000$'
  assert_trace_count '^WRITE /sys/devices/system/cpu/acme_limit/' 2
  assert_trace_count '^WRITE /sys/kernel/' 1
  assert_trace_count '^WRITE /sys/class/acmegl/' 1
  _rp_no_port_clock
  assert_no_trace 'limit_stat'
  assert_no_trace 'cap_table'
  assert_no_trace 'pwrlevel'
  assert_no_trace 'gpu_available_frequencies'
  assert_no_trace 'acmegl1'
  assert_no_trace '\.\.'
  assert_no_trace 'thermal'
  assert_no_trace '^WRITE /sys/power/wake_lock 1'
  assert_no_trace 'policy0/x/'
  assert_no_trace 'policyX'
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4
  assert_nofile "$STAGE/control/clocks.set"
  # each key empty (and absent) takes its nodes off the list
  for _key in clocks.cpu_limit_dir clocks.gpu_cap gpu.sysfs; do
    for _how in empty absent; do
      ret_reset
      ret_session
      ret_early
      if [ $_how = empty ]; then pc_set $_key '' "$(_rp_ctl)"; else pc_del $_key "$(_rp_ctl)"; fi
      ret_run app
      assert_early_inplace
      case $_key in
        clocks.cpu_limit_dir) assert_no_trace '^WRITE /sys/devices/system/cpu/cpufreq_limit'
          assert_trace_count '^WRITE /sys/kernel/gpu/gpu_max_clock 680000000$' 1
          assert_trace_count '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 680000000$' 1 ;;
        clocks.gpu_cap) assert_no_trace '^WRITE /sys/kernel/gpu/'
          assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2054400$' 1
          assert_trace_count '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 680000000$' 1 ;;
        gpu.sysfs) assert_no_trace '^WRITE /sys/class/kgsl/'
          assert_trace_count '^WRITE /sys/kernel/gpu/gpu_max_clock 680000000$' 1
          assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2054400$' 1 ;;
      esac
      assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4 "$_key $_how"
    done
  done
  # a value of the wrong shape: the node is left alone, with a line
  ret_reset
  ret_session
  ret_early
  pc_set clocks.cpu_limit_dir /sys/devices/system/cpu/a/b "$(_rp_ctl)"
  pc_set clocks.gpu_cap /sys/kernel/gpu "$(_rp_ctl)"
  pc_set gpu.sysfs /dev/kgsl-3d0 "$(_rp_ctl)"
  ret_run app
  assert_early_inplace
  _rp_no_port_clock
  assert_out_contains "port.conf: clocks.cpu_limit_dir '/sys/devices/system/cpu/a/b' has the wrong shape for a node; it is left alone"
  assert_out_contains "port.conf: clocks.gpu_cap '/sys/kernel/gpu' has the wrong shape for a node"
  assert_out_contains "port.conf: gpu.sysfs '/dev/kgsl-3d0' has the wrong shape for a node"
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4
  # a node the port names is written only under the port's own name (the made-up phone's, not the S25's)
  ret_reset
  ret_session
  ret_early
  _rp_acme_port
  ret_run app
  assert_early_inplace
  _rp_no_port_clock
  assert_trace_count '^WRITE /sys/devices/system/cpu/cpufreq/policy' 4
}
reg T-118 return_port_clock_nodes
