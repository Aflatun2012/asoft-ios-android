# T-61 to T-66: the key readers and the poll. The streams are fixtures (fake_stream); time and key releases come from
# virtual time and hooks (hp_keys_after). A request is made when both volume keys are down for 3 s.

KDEV=/dev/input/event2

# hp_keys_phone: a phone with one key device and a token in place
hp_keys_phone() {
  hp_phone
  fake_keydev "$KDEV"
}

# hp_keys_after <seconds> <up|down|both> <UP|DOWN>: the noted state of a key changes then (as the reader would write it)
hp_keys_after() {
  case $2 in
    both) set -- "$1" "up down" "$3" ;;
    *) set -- "$1" "$2" "$3" ;;
  esac
  for _kf in $2; do
    hook_nap_after "$1" "printf '%s\\n' $3 > \"$HPC/keys/$_kf\""
  done
}

# hp_stream <lines...>: the device's event stream, one argument per line
hp_stream() {
  _s=
  for _l in "$@"; do _s="$_s$_l
"; done
  fake_stream "$KDEV" "${_s%?}"
}

# the two lines that press both keys
BOTH_DOWN_1="$KDEV: EV_KEY       KEY_VOLUMEUP         DOWN"
BOTH_DOWN_2="$KDEV: EV_KEY       KEY_VOLUMEDOWN       DOWN"

# hp_keys: one run of the reader on the test device with the token of hp_phone
hp_keys() {
  hp_limit 200
  run_helper --keys "$KDEV" tok.1
}

# assert_asked <text>: the request exists with that reason and a time stamp
assert_asked() {
  assert_file "$STAGE/session/return.request"
  assert_grep "$STAGE/session/return.request" "^$1 at [0-9-]+ [0-9:]+\$"
}

test_T61() {
  # both keys down for 3 s (nothing releases them): the request, then the return after 5 s
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys
  assert_rc 0
  assert_asked 'keys: both volume keys held for 3 s'
  assert_trace_count '^SLEEP 0.25$' 12
  assert_trace_order '^SLEEP 0.25$' '^SLEEP 5$' '^SPAWN return [0-9]+ .*setsid .*asoft_return.sh keys-direct$'
  assert_contains "$(cat "$STAGE/return.log")" "no watcher acted"
  # the reader listed itself (one pid, no more) before it read the first event
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/keys/pids")"
  # the same without the device name before each line
  hp_keys_phone
  hp_stream "EV_KEY       KEY_VOLUMEDOWN       DOWN" "EV_KEY       KEY_VOLUMEUP         DOWN"
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  # released at 3.0 s: one miss only; released at 2.75 s: two misses
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 3 both UP
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 2.75 both UP
  hp_keys
  assert_rc 0
  assert_nofile "$STAGE/session/return.request"
  assert_no_trace '^SPAWN return'
  # one key only, or other keys: no timer at all
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1"
  hp_keys
  assert_nofile "$STAGE/session/return.request"
  assert_trace_count '^SLEEP 0.25$' 0
  hp_keys_phone
  hp_stream "$KDEV: EV_KEY       KEY_POWER            DOWN" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       DOWN" "$KDEV: EV_SYN       SYN_REPORT           00000000"
  hp_keys
  assert_nofile "$STAGE/session/return.request"
  assert_trace_count '^SLEEP 0.25$' 0
  assert_file_eq "$STAGE/control/keys/up" UP
  assert_file_eq "$STAGE/control/keys/down" DOWN
}
reg T-61 keys_hold

test_T62() {
  # a release of 0.25 s inside the hold is one missed sample: the request is still made
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 1 both UP
  hp_keys_after 1.25 both DOWN
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  assert_trace_count '^SLEEP 0.25$' 12
  # 0.5 s without both keys are two: the hold is over after 5 samples
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 1 both UP
  hp_keys_after 1.5 both DOWN
  hp_keys
  assert_rc 0
  assert_nofile "$STAGE/session/return.request"
  assert_trace_count '^SLEEP 0.25$' 5
  # one key released for 0.25 s counts the same
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 2 up UP
  hp_keys_after 2.25 up DOWN
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  # misses that are not in a row do not add up
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys_after 0.5 down UP
  hp_keys_after 0.75 down DOWN
  hp_keys_after 1.5 down UP
  hp_keys_after 1.75 down DOWN
  hp_keys_after 2.5 down UP
  hp_keys_after 2.75 down DOWN
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
}
reg T-62 keys_chatter

test_T63() {
  # REPEAT lines are not releases
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2" "$KDEV: EV_KEY       KEY_VOLUMEUP         REPEAT" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       REPEAT"
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  assert_file_eq "$STAGE/control/keys/up" DOWN
  # the numeric values are accepted: 00000001 is down, 00000000 up
  hp_keys_phone
  hp_stream "$KDEV: EV_KEY       KEY_VOLUMEUP         00000001" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       00000001"
  hp_keys
  assert_asked 'keys: both volume keys held for 3 s'
  hp_keys_phone
  hp_stream "$KDEV: EV_KEY       KEY_VOLUMEUP         00000001" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       00000001" "$KDEV: EV_KEY       KEY_VOLUMEUP         00000000"
  hp_keys
  assert_nofile "$STAGE/session/return.request"
  assert_file_eq "$STAGE/control/keys/up" UP
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       UP"
  hp_keys
  assert_nofile "$STAGE/session/return.request"
  assert_file_eq "$STAGE/control/keys/down" UP
}
reg T-63 keys_repeat_and_values

test_T64() {
  # the token changed: the reader ends at the first event, whatever its code, and writes nothing
  for _t in other ''; do
    hp_keys_phone
    printf '%s\n' "$_t" > "$STAGE/control/keys/session"
    put_file "$T/proc/self/stat" "100 (sh) S 1 100 100 0"
    hp_stream "$KDEV: EV_KEY       KEY_POWER            DOWN" "$BOTH_DOWN_1" "$BOTH_DOWN_2"
    hp_keys
    assert_rc 0
    assert_file_eq "$STAGE/control/keys/up" UP "nothing is written after the token went"
    assert_nofile "$STAGE/session/return.request"
    assert_trace_count '^SIGNAL KILL -[0-9]+$' 1 "a group leader ends its group"
  done
  # not a group leader: no group kill
  hp_keys_phone
  printf '%s\n' other > "$STAGE/control/keys/session"
  put_file "$T/proc/self/stat" "100 (sh) S 1 7 7 0"
  hp_stream "$BOTH_DOWN_1"
  hp_keys
  assert_rc 0
  assert_no_trace '^SIGNAL'
  # the token goes while the hold is timed: the timer's last look finds it and asks for nothing
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hook_nap_after 1 "true > \"$HPC/keys/session\""
  hp_keys
  assert_rc 0
  assert_nofile "$STAGE/session/return.request"
  # the reader lists itself first and moves out of the way
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1"
  hp_keys
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/keys/pids")"
  assert_trace_order '^WRITE /sys/fs/cgroup/cgroup.procs SELF$' '^WRITE /proc/self/oom_score_adj -1000$' '^RUN renice -n -10 -p [0-9]+$'
  # missing arguments
  run_helper --keys "$KDEV"
  assert_rc 3
  run_helper --keys
  assert_rc 3
}
reg T-64 keys_token

# hp_getevent_two_holds: a getevent whose second part of events comes only when the virtual clock has passed
# <ms> (the first hold's timer and the 5 s wait advance it): both keys down, then both up, then both down again
hp_getevent_two_holds() {
  _w=$(awk -v c="$(clock_ms)" -v s="$1" 'BEGIN { printf "%.0f", c + s * 1000 }')
  printf '%s\n%s\n' "$BOTH_DOWN_1" "$BOTH_DOWN_2" > "$TD/ev1"
  printf '%s\n%s\n%s\n%s\n' "$KDEV: EV_KEY       KEY_VOLUMEUP         UP" "$KDEV: EV_KEY       KEY_VOLUMEDOWN       UP" \
    "$BOTH_DOWN_1" "$BOTH_DOWN_2" > "$TD/ev2"
  printf '%s\n' "$_w" > "$TD/ev_wait"
  write_fake getevent <<'EOF2'
#!/bin/sh
D=$ASOFT_TEST_ROOT/.asoft
cat "$D/ev1"
i=0
while [ $i -lt 400 ]; do
  if awk -v a="$(cat "$D/clock_ms")" -v b="$(cat "$D/ev_wait")" 'BEGIN { exit !(a + 0 >= b + 0) }'; then break; fi
  sleep 0.05
  i=$((i + 1))
done
sleep 0.3
cat "$D/ev2"
EOF2
}

# T-65: the detached start of the return (R-6.17): it is a SPAWN of a setsid'ed return whose output goes to return.log.
# The trace line carries no redirection, so the output file is not checked here; the log line the reader appends to
# return.log itself is.
test_T65() {
  # the watcher did not act within 5 s: the return from here, in a session of its own
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys
  assert_trace_count '^SPAWN return ' 1
  assert_trace_order '^SLEEP 5$' '^SPAWN return [0-9]+ [^ ]*busybox setsid [^ ]+ [^ ]*/asoft_return.sh keys-direct$'
  assert_contains "$(cat "$STAGE/return.log")" "running the return from here"
  # the return has begun when the 5 s are over: nothing more to do
  hp_keys_phone
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_state_after 8 returning
  hp_keys
  assert_rc 0
  assert_asked 'keys: both volume keys held for 3 s'
  assert_no_trace '^SPAWN return'
  # the first reason wins
  hp_keys_phone
  printf '%s\n' 'earlier reason' > "$STAGE/session/return.request"
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys
  assert_file_eq "$STAGE/session/return.request" 'earlier reason'
  assert_trace_count '^SPAWN return ' 1
  # a state that is neither starting nor running is not for this reader either
  for _w in returned failed; do
    hp_keys_phone
    printf '%s\n' "$_w" > "$STAGE/control/state"
    hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
    hp_keys
    assert_no_trace '^SPAWN return'
  done
  # the reader goes on after the spawn: a second hold, after the 5 s, asks again (a return that left early)
  hp_keys_phone
  hp_getevent_two_holds 8
  hp_keys
  assert_rc 0
  assert_trace_count '^SPAWN return ' 2
  assert_trace_count '^SLEEP 5$' 2
  # session/ is the guest's: a dangling link named return.request is never written through, and the return starts
  hp_keys_phone
  mkdir -p "$TW/victim"
  ln -s "$TW/victim/created" "$STAGE/session/return.request"
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys
  assert_rc 0
  assert_nofile "$TW/victim/created"
  assert_trace_count '^SPAWN return ' 1
  # a link to a device, a link to a FIFO and a FIFO itself: the name is taken, so nothing is written through it
  # (set -C alone still writes through a link to a device or a FIFO), nothing blocks, and the return starts
  for _kind in devlink fifolink fifo; do
    hp_keys_phone
    case $_kind in
      devlink) ln -s /dev/null "$STAGE/session/return.request" ;;
      fifolink) mkfifo "$TW/fifo" && ln -s "$TW/fifo" "$STAGE/session/return.request" ;;
      fifo) mkfifo "$STAGE/session/return.request" ;;
    esac
    hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
    hp_limit 200
    run_helper_timed --keys "$KDEV" tok.1
    assert_rc 0 "$_kind: $OUT"
    assert_trace_count '^SPAWN return ' 1 "$_kind"
  done
  # no busybox at all: the system's setsid or a plain job, but the return starts
  hp_keys_phone
  rm -f "$T/data/adb/ksu/bin/busybox"
  hp_stream "$BOTH_DOWN_1" "$BOTH_DOWN_2"
  hp_keys
  assert_rc 0
  assert_trace_count '^SPAWN return [0-9]+ .*asoft_return.sh keys-direct$' 1
  assert_no_trace '^SPAWN return [0-9]+  '
}
reg T-65 keys_direct_return

# hp_hold <from_s> <to_s> [up|down|both]: the keys show as down in getevent -pl for that stretch of virtual time
hp_hold() {
  _b=$(clock_ms)
  _f=$(awk -v b="$_b" -v s="$1" 'BEGIN { printf "%.0f", b + s * 1000 }')
  _t=$(awk -v b="$_b" -v s="$2" 'BEGIN { printf "%.0f", b + s * 1000 }')
  case ${3:-both} in
    up) fake_hold "$_f" "$_t" KEY_VOLUMEUP ;;
    down) fake_hold "$_f" "$_t" KEY_VOLUMEDOWN ;;
    *) fake_hold "$_f" "$_t" KEY_VOLUMEUP; fake_hold "$_f" "$_t" KEY_VOLUMEDOWN ;;
  esac
}

# hp_poll_phone: two devices, one key each (the keys of a hold may come from different devices)
hp_poll_phone() {
  hp_phone
  rm -rf "$TD/getevent/dev"
  mkdir -p "$TD/getevent/dev"
  fake_keydev /dev/input/event2 KEY_VOLUMEUP KEY_POWER
  fake_keydev /dev/input/event3 KEY_VOLUMEDOWN
}

# hp_poll_ends_after_spawn: the poll goes on after it started the return and asks again after a further run of
# samples; the session's token goes at the second request, which ends it
hp_poll_ends_after_spawn() {
  hook_act_on '*SPAWN\ return*' 'if [ "$(grep -c " SPAWN return " "$ASOFT_TEST_ROOT/.asoft/trace")" -ge 2 ]; then true > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/keys/session"; fi'
}

hp_poll() {
  hp_limit 200
  run_helper --keys-poll tok.1 /dev/input/event2 /dev/input/event3
}

test_T66() {
  # seven samples with both keys down, on two devices, and no event at all (a grabbed device): the request
  hp_poll_phone
  hp_hold 0 100
  hp_poll_ends_after_spawn
  hp_poll
  assert_rc 0
  assert_asked 'keys: both volume keys seen down for 3 s \(poll\)'
  assert_trace_order '^SLEEP 0.5$' '^SLEEP 5$' '^SPAWN return [0-9]+ .*asoft_return.sh keys-direct$'
  # the poll goes on after a request: a further run of 7 samples asks again (a poll that ended after its first
  # spawn would leave one return and 7 naps); the hook ends it at the second spawn
  assert_trace_count '^SPAWN return ' 2
  assert_trace_count '^SLEEP 0.5$' 14
  # one missed sample between: the count goes on
  hp_poll_phone
  hp_hold 0 1.25
  hp_hold 1.75 100
  hp_poll_ends_after_spawn
  hp_poll
  assert_asked 'keys: both volume keys seen down for 3 s \(poll\)'
  assert_trace_count '^SPAWN return ' 2
  assert_trace_count '^SLEEP 0.5$' 15
  # two missed samples in a row: the count starts again
  hp_poll_phone
  hp_hold 0 1.25
  hp_hold 2.25 100
  hp_poll_ends_after_spawn
  hp_poll
  assert_asked 'keys: both volume keys seen down for 3 s \(poll\)'
  assert_trace_count '^SPAWN return ' 2
  assert_trace_count '^SLEEP 0.5$' 19
  # only one key down: nothing; the loop ends when the token goes
  hp_poll_phone
  hp_hold 0 100 up
  hook_nap_after 20 "true > \"$HPC/keys/session\""
  hp_poll
  assert_rc 0
  assert_nofile "$STAGE/session/return.request"
  assert_trace_count '^SLEEP 0.5$' 40
  # it lists itself with the readers and gets out of the way
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/keys/pids")"
  assert_trace_order '^WRITE /sys/fs/cgroup/cgroup.procs SELF$' '^RUN renice '
  # missing arguments
  run_helper --keys-poll tok.1
  assert_rc 3
  run_helper --keys-poll
  assert_rc 3
}
reg T-66 keys_poll
