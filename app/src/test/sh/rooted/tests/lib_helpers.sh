#!/bin/sh
# lib_helpers.sh: fixtures for the tests of the long-lived helpers (T-56 to T-69). POSIX sh; loaded by run.sh.
# Names start with hp_. The helpers run in the foreground against a fake phone in which the session already
# made control/ and session/; virtual time and hooks end every loop.

# the control and session folders as a hook sees them (the text keeps its $ASOFT_TEST_ROOT: a hook expands it itself)
HPC='$ASOFT_TEST_ROOT/data/adb/asoft-ios/control'
HPS='$ASOFT_TEST_ROOT/data/adb/asoft-ios/session'

# hp_phone: a session phone on which the session's own folders exist and the guest runs (state "running")
hp_phone() {
  sess_reset
  sess_phone
  mkdir -p "$STAGE/control/base" "$STAGE/control/keys" "$STAGE/session"
  printf '%s\n' running > "$STAGE/control/state"
  true > "$STAGE/control/keys/pids"
  printf '%s\n' UP > "$STAGE/control/keys/up"
  printf '%s\n' UP > "$STAGE/control/keys/down"
  printf '%s\n' 'tok.1' > "$STAGE/control/keys/session"
  true > "$STAGE/session/xnuhost.log"
}

# hp_limit <seconds>: no helper may run longer than this much virtual time (TEST TIME LIMIT, exit 99)
hp_limit() {
  printf '%s\n' "$(awk -v c="$(clock_ms)" -v s="$1" 'BEGIN { printf "%.0f", c + s * 1000 }')" > "$TD/max_ms"
}

# hp_mark_after <seconds> <name>: control/<name> is created when that much virtual time has passed
hp_mark_after() {
  hook_nap_after "$1" "true > \"$HPC/$2\""
}

# hp_state_after <seconds> <word>: the state word changes then
hp_state_after() {
  hook_nap_after "$1" "printf '%s\\n' $2 > \"$HPC/state\""
}

# hp_request_after <seconds>: session/return.request appears then
hp_request_after() {
  hook_nap_after "$1" "printf '%s\\n' 'a test asked' > \"$HPS/return.request\""
}

# hp_engine [pid [ns]]: the engine as the session recorded it (a live process in that namespace)
hp_engine() {
  _pid=${1:-4000}
  _ns=${2:-'mnt:[4026539999]'}
  add_proc "$_pid" xnuhost xnuhost "$_ns"
  printf '%s\n' "$_pid" > "$STAGE/control/xnuhost.pid"
  printf '%s\n' "$_ns" > "$STAGE/control/mntns"
}

# hp_reset_run: clear what a run left (trace, hooks, marks, limit) so that the same phone can run again
hp_reset_run() {
  true > "$TD/trace"
  rm -f "$TD/on_nap" "$TD/on_act" "$TD/max_ms" "$TD"/hk.* "$TD/return_calls"
  rm -f "$STAGE"/control/*.off "$STAGE/session/return.request" "$STAGE/session/ready"
}

# run_helper <mode> [args...]: the staged session script in a helper mode
run_helper() {
  run_session "$@"
}

# run_helper_timed <mode> [args...]: the same under a bound of 20 s of real time (a helper that blocks on a FIFO is
# killed: RC 124)
run_helper_timed() {
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  timeout 20 env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" $RUN_ENV "$SH" "$STAGE/bin/asoft_session.sh" "$@" < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  ERR=$(cat "$ERRF")
}

# hp_return_calls: the arguments the return stub was called with, one per line
hp_return_calls() {
  cat "$TD/return_calls" 2> /dev/null
}

# hp_secs: virtual seconds spent since the clock was seeded at its default
hp_secs() {
  awk -v c="$(clock_ms)" 'BEGIN { printf "%d", (c - 1700000000000) / 1000 }'
}
