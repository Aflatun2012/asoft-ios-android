#!/bin/sh
# t_return_d_cpufree.sh: T-120 to T-124, the CPU limit watch after a return (R-7.43): the return starts it, it frees
# the port's cpufreq_max_limit while the thermal status is 0 and leaves a warm phone alone, it stops when its token
# or the state says so, and a new session ends it by its pid file.

_CF_DIR=/sys/devices/system/cpu/cpufreq_limit
_CF_N=$_CF_DIR/cpufreq_max_limit

# _cf_phone <node value> <thermal status|none>: a phone right after a return in place: state returned, the watch's
# token in control/, the port's CPU limit at the value, and a dumpsys that answers with that thermal status
# ("none": dumpsys fails)
_cf_phone() {
  ret_session
  printf '%s\n' returned > "$STAGE/control/state"
  printf '%s\n' tok.1 > "$STAGE/control/cpufree.token"
  printf '%s\n' "$1" > "$T$_CF_N"
  if [ "$2" = none ]; then
    write_fake dumpsys <<'EOF'
#!/bin/sh
exit 1
EOF
  else
    write_fake dumpsys <<EOF
#!/bin/sh
[ "\$1" = thermalservice ] || exit 1
printf '%s\n' 'IsStatusOverride: false' 'ThermalEventListeners:' 'Thermal Status: $2' 'Cached temperatures:'
EOF
  fi
  true > "$TD/trace"
}

# _cf_run [token] [dir]: the watch itself
_cf_run() { run_return --cpu-free "${1-tok.1}" "${2-$_CF_DIR}"; }

# _cf_sticks: a write of -1 to the node stays in the file, as on a phone (the layer only traces writes)
_cf_sticks() {
  hook_act_on "*WRITE\\ $_CF_N\\ -1" "printf '%s\\n' -1 > \"\$ASOFT_TEST_ROOT$_CF_N\""
}

# _cf_recap <value>: One UI's limiter: the node holds the value again after every wait
_cf_recap() {
  printf 'printf "%%s\\n" %s > "$ASOFT_TEST_ROOT%s"\n' "$1" "$_CF_N" >> "$TD/on_nap"
}

test_T120() {
  # a return in place with the port's CPU limit folder starts the watch, last, with a fresh token
  ret_session
  ret_run app
  assert_inplace
  assert_trace_count '^SPAWN cpu-free ' 1
  _tok=$(cat "$STAGE/control/cpufree.token")
  assert_match '^[0-9]+\.[0-9]+$' "$_tok" "cpufree.token"
  assert_match "^SPAWN cpu-free [0-9]+ .*setsid .*/asoft_return.sh --cpu-free $_tok $_CF_DIR\$" "$(trace_body | tail -n 1)" "the last act"
  assert_out_contains "cpu limit watch started: $_CF_N is freed again 1, 3, 5, 7 and 10 min from now"
  # a watch of an earlier return is ended by its pid file first
  ret_reset
  ret_session
  add_proc 4300 sh "sh $STAGE/bin/asoft_return.sh --cpu-free old.1 $_CF_DIR"
  printf '%s\n' 4300 > "$STAGE/control/cpufree.pid"
  ret_run app
  assert_inplace
  assert_trace_order '^SIGNAL KILL 4300$' '^SPAWN cpu-free '
  # no port file: no CPU limit folder, no watch
  ret_reset
  ret_session
  rm -f "$STAGE/control/port.conf" "$STAGE/bin/port.conf"
  ret_run app
  assert_inplace
  assert_no_trace '^SPAWN cpu-free '
  assert_nofile "$STAGE/control/cpufree.token"
}
reg T-120 return_starts_cpu_watch

test_T121() {
  # a cool phone: the cap is written free at the first look; later looks find it free and write nothing
  _cf_phone 2841600 0
  _cf_sticks
  _cf_run
  assert_rc 0
  assert_trace_order '^WRITE /sys/fs/cgroup/cgroup.procs ' '^SLEEP 60$' "^WRITE $_CF_N -1\$" '^SLEEP 120$' '^SLEEP 120$' '^SLEEP 120$' '^SLEEP 180$'
  assert_trace_count "^WRITE $_CF_N " 1
  assert_out_contains "cpu limit watch: $_CF_N 2841600 -> -1 1 min after the return (thermal status 0)"
  assert_out_contains "cpu limit watch: done 10 min after the return (1 writes)"
  assert_grep "$STAGE/return.log" "cpu limit watch: $_CF_N 2841600 -> -1 1 min after the return"
  assert_nofile "$STAGE/control/cpufree.pid"
  assert_nofile "$STAGE/control/cpufree.token"
  # the limiter writes it again after every wait: freed at 1, 3, 5, 7 and 10 min
  ret_reset
  _cf_phone 2841600 0
  _cf_sticks
  _cf_recap 2841600
  _cf_run
  assert_rc 0
  assert_trace_count "^WRITE $_CF_N -1\$" 5
  assert_out_contains "-> -1 3 min after the return"
  assert_out_contains "-> -1 10 min after the return"
  assert_out_contains "-> -1 5 min after the return"
  assert_out_contains "-> -1 7 min after the return"
  assert_out_contains "(5 writes)"
  # already free: nothing is written
  ret_reset
  _cf_phone -1 0
  _cf_run
  assert_rc 0
  assert_no_trace "^WRITE $_CF_N "
  assert_out_contains "(0 writes)"
}
reg T-121 cpu_watch_frees_cool_phone

test_T122() {
  # a warm phone, or a status that cannot be read: the limit is left to Android
  for _ts in 1 2 none; do
    ret_reset
    _cf_phone 2841600 "$_ts"
    _cf_run
    assert_rc 0 "$_ts"
    assert_no_trace "^WRITE $_CF_N " "$_ts"
    if [ "$_ts" = none ]; then _want=unknown; else _want=$_ts; fi
    assert_out_contains "cpu limit watch: $_CF_N is 2841600 1 min after the return; left to Android (thermal status $_want)"
    assert_out_contains "(0 writes)"
  done
}
reg T-122 cpu_watch_leaves_warm_phone

test_T123() {
  # another token in the file (a newer return's watch) or none: it stops at its first look, writing nothing
  _cf_phone 2841600 0
  printf '%s\n' tok.2 > "$STAGE/control/cpufree.token"
  _cf_run
  assert_rc 0
  assert_no_trace "^WRITE $_CF_N "
  assert_trace_count '^SLEEP ' 1
  assert_not_contains "$OUT" "done 10 min"
  assert_file_eq "$STAGE/control/cpufree.token" tok.2
  # a new session took over (the state is no longer returned)
  ret_reset
  _cf_phone 2841600 0
  printf '%s\n' starting > "$STAGE/control/state"
  _cf_run
  assert_rc 0
  assert_no_trace "^WRITE $_CF_N "
  assert_nofile "$STAGE/control/cpufree.token"
  # a folder that is not a CPU limit folder: nothing is read or written, no wait
  ret_reset
  _cf_phone 2841600 0
  _cf_run tok.1 /sys/devices/system/cpu/../x
  assert_rc 0
  assert_no_trace '^SLEEP '
  assert_no_trace '^WRITE /sys/devices/'
  assert_out_contains "is not a CPU limit folder"
  # no token at all: a usage error
  ret_reset
  _cf_phone 2841600 0
  _cf_run ''
  assert_rc 3
  assert_out_contains "--cpu-free needs a token"
}
reg T-123 cpu_watch_stops

test_T124() {
  # a new session ends the last return's watch by its pid file before it reads the clocks
  sess_phone
  mkdir -p "$STAGE/control"
  add_proc 4300 sh "sh $STAGE/bin/asoft_return.sh --cpu-free tok.1 $_CF_DIR"
  printf '%s\n' 4300 > "$STAGE/control/cpufree.pid"
  run_sess
  assert_rc 0
  assert_trace_order '^SIGNAL KILL 4300$' '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit -1$'
  assert_nofile "$STAGE/control/cpufree.pid"
  # a pid in the file that is not the watch is left alone
  sess_reset
  sess_phone
  mkdir -p "$STAGE/control"
  add_proc 4300 sh "sh something-else"
  printf '%s\n' 4300 > "$STAGE/control/cpufree.pid"
  run_sess
  assert_rc 0
  assert_no_trace '^SIGNAL KILL 4300$'
}
reg T-124 session_ends_cpu_watch
