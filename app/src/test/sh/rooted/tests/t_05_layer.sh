# L-01 to L-15: tests of the acting layer itself (scripts/layer.inc, as it sits in the root script).
# Not numbered in the specification: they protect what the session and return scripts build on.
# A snippet runs in a throw-away script made of the layer block plus the snippet, in test mode on the fake phone.

# lay <snippet>: run the snippet after the layer block; sets OUT ERR RC (and the trace is in $TD/trace)
lay() {
  {
    printf '#!/system/bin/sh\n'
    layer_text "$SCRIPTS/asoft_root.sh"
    printf '%s\n' "$1"
  } > "$TW/h.sh"
  run_sc "$TW/h.sh"
}

_layer_phone() {
  ph_procs
  ph_stage_dirs
  mkdir -p "$STAGE/control/keys" "$STAGE/session" "$STAGE/runtime" "$IMG" "$DATA"
  ph_misc
}

test_L01() {
  _layer_phone
  lay 'a_setprop foo.bar baz; a_setprop ctl.stop zygote; a_setprop sys.powerctl reboot,x; a_resetprop -n a.b 1; a_run vdc volume abort_fuse; a_run_bg /system/bin/reboot word
echo "now=$(now)"'
  assert_rc 0
  assert_eq 'now=1700000000' "$OUT"
  assert_eq 'baz' "$(cat "$TD/prop/foo.bar")"
  assert_nofile "$TD/prop/ctl.stop"
  assert_nofile "$TD/prop/sys.powerctl"
  assert_trace_order '^PROP foo.bar baz$' '^PROP ctl.stop zygote$' '^PROP sys.powerctl reboot,x$' '^RESETPROP -n a.b 1$' \
    '^RUN vdc volume abort_fuse$' '^RUN /system/bin/reboot word$'
  # sequence numbers count from 1, the time is the virtual clock
  assert_match '^1 1700000000000 PROP foo.bar baz$' "$(sed -n 1p "$TD/trace")"
  assert_match '^6 1700000000000 RUN ' "$(sed -n 6p "$TD/trace")"
}
reg L-01 layer_prop_resetprop_run

test_L02() {
  _layer_phone
  lay 'a_write /sys/power/wake_lock asoft_session; a_write /sys/power/wake_lock asoft_return; a_write /sys/power/wake_unlock asoft_session
a_write /proc/$$/oom_score_adj -1000; a_write /sys/fs/cgroup/cgroup.procs $$; a_write /x/y "one
two"'
  assert_rc 0
  assert_eq asoft_return "$(cat "$T/sys/power/wake_lock")" "wake_lock after the unlock"
  assert_trace_order '^WRITE /sys/power/wake_lock asoft_session$' '^WRITE /sys/power/wake_lock asoft_return$' \
    '^WRITE /sys/power/wake_unlock asoft_session$' '^WRITE /proc/self/oom_score_adj -1000$' \
    '^WRITE /sys/fs/cgroup/cgroup.procs SELF$' '^WRITE /x/y one\\ntwo$'
  # a phone that refuses the lock
  true > "$T/sys/power/wake_lock"
  true > "$TD/no_wakelock_effect"
  lay 'a_write /sys/power/wake_lock asoft_session'
  assert_eq 0 "$(wc -c < "$T/sys/power/wake_lock" | tr -d ' ')"
  # write_fail makes one path fail (still traced), write_through really writes an existing node
  rm -f "$TD/no_wakelock_effect"
  printf '/sys/a\n' > "$TD/write_fail"
  lay 'a_write /sys/a 1 && echo wrote || echo failed; a_write /sys/b 1 && echo wrote2'
  assert_eq "failed${EOL}wrote2" "$OUT"
  true > "$TD/write_through"
  printf 'old' > "$T/sys/b"
  lay 'a_write /sys/b 123'
  assert_eq 123 "$(cat "$T/sys/b")"
  # a write whose redirection cannot work fails without stopping the script
  rm -f "$TD/write_through"
}
reg L-02 layer_write

test_L03() {
  _layer_phone
  add_proc 700 a a; add_proc 701 b b; add_proc 702 c c; add_proc 703 d d
  mkdir -p "$TD/immortal" "$TD/mortal_on_term"
  true > "$TD/immortal/701"
  true > "$TD/mortal_on_term/703"
  lay 'a_signal KILL 700; a_signal KILL 701; a_signal TERM 702; a_signal TERM 703; a_signal KILL -702; a_signal KILL $$; a_signal KILL abc || echo bad1; a_signal KILL "" || echo bad2; a_signal KILL "-" || echo bad3
a_signal KILL 0 || echo bad4; a_signal KILL 1 || echo bad5; a_signal KILL -0 || echo bad6; a_signal KILL -1 || echo bad7; a_signal KILL 001 || echo bad8
a_signal KILL 12345678 || echo bad9; a_signal KILL -12345678 || echo bad10; a_signal KILL 007 || echo bad11; a_signal KILL --5 || echo bad12
a_signal KILL 4294967297 || echo bad13; a_signal KILL 1234567 && echo ok1; a_signal KILL -1234567 && echo ok2'
  assert_eq "bad1${EOL}bad2${EOL}bad3${EOL}bad4${EOL}bad5${EOL}bad6${EOL}bad7${EOL}bad8${EOL}bad9${EOL}bad10${EOL}bad11${EOL}bad12${EOL}bad13${EOL}ok1${EOL}ok2" "$OUT"
  assert_nofile "$T/proc/700"
  assert_dir "$T/proc/701"
  assert_nofile "$T/proc/703"
  assert_nofile "$T/proc/702"
  assert_trace_order '^SIGNAL KILL 700$' '^SIGNAL KILL 701$' '^SIGNAL TERM 702$' '^SIGNAL TERM 703$' '^SIGNAL KILL -702$' '^SIGNAL KILL SELF$'
  # only the valid targets are traced: 1 to 7 digits, no leading zero, above 1; nothing for the refused ones
  assert_trace_count '^SIGNAL' 8
  assert_trace_order '^SIGNAL KILL SELF$' '^SIGNAL KILL 1234567$' '^SIGNAL KILL -1234567$'
}
reg L-03 layer_signal

test_L04() {
  _layer_phone
  lay 'a_mount --make-rprivate /; a_mount -t tmpfs -o mode=0755 tmpfs /x/view
a_mount --bind /a /b; a_mount -o remount,bind,ro /b /b; a_mount --move /x/view /data && echo moved'
  assert_eq moved "$OUT"
  assert_trace_order '^MOUNT --make-rprivate /$' '^MOUNT -t tmpfs -o mode=0755 tmpfs /x/view$' '^MOUNT --bind /a /b$' \
    '^MOUNT -o remount,bind,ro /b /b$' '^MOUNT --move /x/view /data$'
  for _n in runtime image data session; do
    [ -L "$TD/view/$_n" ] || fail "view/$_n is not a link"
  done
  assert_eq "$STAGE/runtime" "$(readlink "$TD/view/runtime")"
  assert_eq "$STAGE/session" "$(readlink "$TD/view/session")"
  assert_eq "data image runtime session" "$(ls "$TD/view" | tr '\n' ' ' | sed 's/ $//')"
  # view_leak adds empty entries; move_fail makes only --move fail; --rbind is the second way
  rm -rf "$TD/view"
  printf 'system\nadb\n' > "$TD/view_leak"
  true > "$TD/move_fail"
  lay 'a_mount --move /x/view /data || echo failed; a_mount --rbind /x/view /data && echo rbound
echo "path=$(cover_path /data/runtime) top=$(cover_path /data)"'
  assert_eq "failed${EOL}rbound${EOL}path=$TD/view/runtime top=$TD/view" "$OUT"
  assert_eq "adb data image runtime session system" "$(ls "$TD/view" | tr '\n' ' ' | sed 's/ $//')"
  assert_trace_order '^MOUNT --move /x/view /data$' '^MOUNT --rbind /x/view /data$'
  # a mount that is not the cover builds nothing
  rm -rf "$TD/view"
  lay 'a_mount --bind /a /data/x'
  assert_nofile "$TD/view"
  # the read-only probe
  lay 'a_ro_probe /data/runtime && echo ro1; a_ro_probe /data/image && echo ro2'
  assert_eq "ro1${EOL}ro2" "$OUT"
  printf 'runtime\n' > "$TD/view_rw"
  lay 'a_ro_probe /data/runtime || echo rw1; a_ro_probe /data/image && echo ro2'
  assert_eq "rw1${EOL}ro2" "$OUT"
  trace_has '^RUN ro-probe /data/runtime$' || fail "no ro-probe line"
}
reg L-04 layer_mount

test_L05() {
  _layer_phone
  _snip='a_spawn watcher -o "$STAGE/return.log" -- /bb setsid /sh /stage/bin/s.sh --watch 600; echo "w=$SPAWN_PID"
a_spawn keys -- /bb setsid /sh s --keys /dev/input/event2 tok; echo "k1=$SPAWN_PID"
a_spawn keys -- /bb setsid /sh s --keys /dev/input/event3 tok; echo "k2=$SPAWN_PID"
a_spawn poll -- /bb x; a_spawn stop-loop -- /bb x; a_spawn feeder -- /bb x; a_spawn usb-watch -- /bb x
a_spawn inner -o "$STAGE/session/xnuhost.log" -- /bb setsid /bb unshare -m /sh s --inner e full; echo "i=$SPAWN_PID"
a_spawn display -- /bb display; a_spawn bootscreen -v CLASSPATH=/apk -- /bb app; a_spawn guard -- /bb g
a_spawn session -I -v PATH=/system/bin -v ASOFT_APP=1 -- /bb nsenter -- /sh s --session'
  lay "$_snip"
  assert_rc 0
  assert_eq "w=20000${EOL}k1=20001${EOL}k2=20002${EOL}i=20007" "$OUT"
  assert_trace_order '^SPAWN watcher 20000 /bb setsid /sh /stage/bin/s.sh --watch 600$' '^SPAWN keys 20001 ' '^SPAWN keys 20002 ' \
    '^SPAWN poll 20003 /bb x$' '^SPAWN stop-loop 20004 ' '^SPAWN feeder 20005 ' '^SPAWN usb-watch 20006 ' \
    '^SPAWN inner 20007 /bb setsid /bb unshare -m /sh s --inner e full$' '^SPAWN display 20008 /bb display$' \
    '^SPAWN bootscreen 20009 CLASSPATH=/apk /bb app$' '^SPAWN guard 20010 /bb g$' \
    '^SPAWN session 20011 env -i PATH=/system/bin ASOFT_APP=1 /bb nsenter -- /sh s --session$'
  assert_eq 20000 "$(cat "$STAGE/control/watcher.pid")"
  assert_eq "20001${EOL}20002${EOL}20003" "$(cat "$STAGE/control/keys/pids")"
  assert_eq 20004 "$(cat "$STAGE/control/stop-loop.pid")"
  assert_eq 20005 "$(cat "$STAGE/control/feeder.pid")"
  assert_eq 20006 "$(cat "$STAGE/control/usb-watch.pid")"
  assert_eq 20007 "$(cat "$STAGE/control/inner.pid")"
  assert_eq 20007 "$(cat "$STAGE/session/xnuhost.pid")"
  assert_eq 'mnt:[4026539999]' "$(readlink "$T/proc/20007/ns/mnt")"
  assert_eq 'mnt:[4026531841]' "$(readlink "$T/proc/20000/ns/mnt")"
  assert_eq '/bb setsid /sh /stage/bin/s.sh --watch 600' "$(cat "$T/proc/20000/cmdline")"
  assert_nofile "$STAGE/control/display.pid"
  assert_eq starting "$(cat "$STAGE/control/state")" "the session spawn starts a control/state"
  assert_eq "$(cat "$T/proc/sys/kernel/random/boot_id")" "$(cat "$STAGE/control/boot")"
  # a helper that "died": traced, but no process and no pid file
  rm -rf "$STAGE/control" "$T/proc/2000"*
  mkdir -p "$STAGE/control/keys" "$TD/spawn_fail"
  : > "$TD/trace"
  rm -f "$TD/next_pid"
  true > "$TD/spawn_fail/watcher"
  lay 'a_spawn watcher -- /bb w; a_spawn keys -- /bb k'
  assert_nofile "$STAGE/control/watcher.pid"
  assert_nofile "$T/proc/20000"
  assert_eq 20001 "$(cat "$STAGE/control/keys/pids")"
  assert_trace_count '^SPAWN' 2
  # inner_fail only for the inner
  true > "$TD/inner_fail"
  rm -f "$STAGE/session/xnuhost.pid"
  lay 'a_spawn inner -- /bb i'
  assert_nofile "$STAGE/session/xnuhost.pid"
  assert_nofile "$STAGE/control/inner.pid"
  # the busybox copy
  put_file "$T/data/adb/ksu/bin/busybox" "bb"
  lay 'a_copy_busybox "$TR/data/adb/ksu/bin/busybox" "$STAGE/bin/busybox" && echo copied'
  assert_eq copied "$OUT"
  assert_mode "$STAGE/bin/busybox" 700
  assert_trace_has_line() { trace_has "^SPAWN busybox-copy [0-9]+ $T/data/adb/ksu/bin/busybox $STAGE/bin/busybox\$" || fail "no busybox-copy line"; }
  assert_trace_has_line
  true > "$TD/spawn_fail/busybox-copy"
  rm -f "$STAGE/bin/busybox"
  lay 'a_copy_busybox "$TR/data/adb/ksu/bin/busybox" "$STAGE/bin/busybox" || echo copyfail'
  assert_eq copyfail "$OUT"
  assert_nofile "$STAGE/bin/busybox"
}
reg L-05 layer_spawn

test_L06() {
  _layer_phone
  lay 'cd /tmp; a_exec ONEIOS_B=2 PATH=/system/bin ONEIOS_A=1 -- /data/runtime/bin/xnuhost --mode takeover; echo "not reached"'
  assert_rc 0
  assert_eq '' "$OUT"
  assert_trace_order '^EXEC /data/runtime/bin/xnuhost --mode takeover ENV ONEIOS_A=1 ONEIOS_B=2 PATH=/system/bin$'
}
reg L-06 layer_exec

test_L07() {
  _layer_phone
  lay 'nap 0.5; nap 2; echo "now=$(now)"; nap 1; echo "now=$(now)"'
  assert_eq "now=1700000002${EOL}now=1700000003" "$OUT"
  assert_eq 1700000003500 "$(clock_ms)"
  assert_eq '1 1700000000000 SLEEP 0.5' "$(sed -n 1p "$TD/trace")"
  assert_eq '2 1700000000500 SLEEP 2' "$(sed -n 2p "$TD/trace")"
  # on_nap sees the new time; on_act sees the trace line after it was written
  set_clock 1700000000000
  : > "$TD/trace"
  hook_nap 'echo "$1" >> "$ASOFT_TEST_ROOT/.asoft/naps"'
  hook_act 'echo "$1" >> "$ASOFT_TEST_ROOT/.asoft/acts"; wc -l < "$ASOFT_TEST_ROOT/.asoft/trace" >> "$ASOFT_TEST_ROOT/.asoft/acts"'
  lay 'nap 1; a_setprop a b'
  assert_eq 1700000001000 "$(cat "$TD/naps")"
  assert_eq "1 1700000000000 SLEEP 1${EOL}1${EOL}2 1700000001000 PROP a b${EOL}2" "$(cat "$TD/acts")"
  # hook_nap_after runs once
  rm -f "$TD/on_nap" "$TD/on_act" "$TD/naps"
  hook_nap_after 3 'echo fired >> "$ASOFT_TEST_ROOT/.asoft/fired"'
  lay 'nap 1; nap 1; nap 1; nap 1; nap 1'
  assert_eq fired "$(cat "$TD/fired")"
  # the time limit
  rm -f "$TD/on_nap"
  set_clock 1700000000000
  printf '1700000002500\n' > "$TD/max_ms"
  lay 'while :; do nap 1; done'
  assert_rc 99
  assert_contains "$OUT" 'TEST TIME LIMIT'
  assert_eq 1700000003000 "$(clock_ms)"
}
reg L-07 layer_time_and_hooks

test_L08() {
  _layer_phone
  ph_tools
  lay 'find_tools; BB=$BUSYBOX; a_reboot asoft-return-failsafe'
  assert_rc 1
  assert_trace_order '^RUN sync$' '^PROP sys.powerctl reboot,asoft-return-failsafe$' '^SLEEP 20$' '^RUN sync$' \
    '^RUN /system/bin/reboot asoft-return-failsafe$' '^SLEEP 5$' "^RUN $T/data/adb/ksu/bin/busybox reboot -f\$" '^SLEEP 5$' \
    '^WRITE /proc/sys/kernel/sysrq 1$' '^WRITE /proc/sysrq-trigger s$' '^SLEEP 2$' '^WRITE /proc/sysrq-trigger b$'
  assert_eq 12 "$(wc -l < "$TD/trace" | tr -d ' ')" "exactly these lines"
  # no /system/bin/reboot and no busybox
  rm -f "$T/system/bin/reboot" "$T/data/adb/ksu/bin/busybox"
  : > "$TD/trace"
  lay 'find_tools; a_reboot w'
  assert_rc 1
  assert_no_trace '^RUN /system/bin/reboot'
  assert_no_trace 'reboot -f'
  assert_eq 10 "$(wc -l < "$TD/trace" | tr -d ' ')"
  # a sync that never ends is polled for 25 rounds only
  : > "$TD/trace"
  true > "$TD/sync_hang"
  lay 'a_sync'
  assert_trace_count '^SLEEP 0.2$' 25
  assert_trace_count '^RUN sync$' 1
}
reg L-08 layer_reboot_procedure

test_L09() {
  _layer_phone
  cat > "$TW/ret.sh" <<'EOF'
#!/bin/sh
echo "stub return got $1"
exit 5
EOF
  # without a stub the real return script of the stage runs (here: a script that answers)
  cat > "$STAGE/bin/asoft_return.sh" <<'EOF'
#!/system/bin/sh
echo "staged return got $1"
exit 3
EOF
  lay 'a_return keys-direct; echo "rc=$?"'
  assert_eq "staged return got keys-direct${EOL}rc=3" "$OUT"
  assert_trace_order '^RUN return keys-direct$'
  cp "$TW/ret.sh" "$TD/return_stub"
  lay 'a_return watcher; echo "rc=$?"'
  assert_eq "stub return got watcher${EOL}rc=5" "$OUT"
}
reg L-09 layer_return_child

test_L10() {
  _layer_phone
  add_proc 800 xnuhost "/data/runtime/bin/xnuhost --x"
  add_proc 801 sh "sh /stage/bin/asoft_session.sh --keys /dev/input/event2 tok"
  add_proc 802 sh "sh /stage/bin/asoft_session.sh --watch 600"
  printf '800\n801\n802\nnotapid\n999\n' > "$TW/pids"
  lay 'kill_by_file "$TW_PIDS" "asoft_session.sh --keys" group; echo done'
  : > "$TD/trace"
  RUN_ENV="TW_PIDS=$TW/pids"
  lay 'kill_by_file "$TW_PIDS" "asoft_session.sh --keys" group; echo done'
  assert_eq done "$OUT"
  assert_dir "$T/proc/800"
  assert_dir "$T/proc/802"
  assert_nofile "$T/proc/801"
  assert_trace_order '^SIGNAL KILL -801$' '^SIGNAL KILL 801$'
  assert_trace_count '^SIGNAL' 2
  RUN_ENV=
  # is_roots, numbers, calc, read_state, rd1
  printf 'x\n' > "$TW/f"
  chmod 600 "$TW/f"
  lay 'is_roots "$ASOFT_TEST_ROOT/.asoft/enforce" && echo r1; chmod 660 "$ASOFT_TEST_ROOT/.asoft/enforce"; is_roots "$ASOFT_TEST_ROOT/.asoft/enforce" || echo r2
chmod 602 "$ASOFT_TEST_ROOT/.asoft/enforce"; is_roots "$ASOFT_TEST_ROOT/.asoft/enforce" || echo r3; ln -s /x "$ASOFT_TEST_ROOT/lnk"; is_roots "$ASOFT_TEST_ROOT/lnk" || echo r4; is_roots "$ASOFT_TEST_ROOT/nonexistent" || echo r5
is_uint 12 && echo u1; is_uint "" || echo u2; is_uint 1a || echo u3; is_int -5 && echo i1; is_int - || echo i2
num_ge 2147483648 2147483647 && echo g1; num_gt 3000000000 4294967296 || echo g2; num_lt 2 10 && echo l1
calc 3000000 x 4096; calc 5 - 7; calc 2147483647 + 1; calc 8 / 2'
  assert_eq "r1${EOL}r2${EOL}r3${EOL}r4${EOL}r5${EOL}u1${EOL}u2${EOL}u3${EOL}i1${EOL}i2${EOL}g1${EOL}g2${EOL}l1${EOL}12288000000${EOL}-2${EOL}2147483648${EOL}4" "$OUT"
}
reg L-10 layer_helpers

test_L11() {
  _layer_phone
  put_file "$STAGE/control/state" ""
  hook_nap_after 0.05 'echo running > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  lay 'read_state "$STAGE/control/state" && echo "got [$STATE]"'
  assert_eq 'got [running]' "$OUT"
  assert_trace_order '^SLEEP 0.1$'
  assert_trace_count '^SLEEP' 1
  # still empty after the second read: failure
  rm -f "$TD/on_nap"
  true > "$STAGE/control/state"
  lay 'read_state "$STAGE/control/state" || echo "failed [$STATE]"'
  assert_eq 'failed []' "$OUT"
  # a missing file: no wait
  : > "$TD/trace"
  lay 'read_state "$STAGE/control/none" || echo missing'
  assert_eq missing "$OUT"
  assert_trace_empty
  # rd1 and the process helpers
  printf 'first\nsecond\n' > "$TW/two"
  add_proc 900 foo "a b c" 'mnt:[7]'
  lay 'rd1 "$ASOFT_TEST_ROOT/proc/900/comm"; echo "[$RD]"; rd1 /nonexistent/x || echo norfile
pid_alive 900 && echo alive; pid_alive 901 || echo dead; echo "ns=$(ns_of 900)"; proc_has 900 "b c" && echo has; proc_has 900 "zz" || echo hasnot
echo "cmd=$(cmdline_of 900)"'
  assert_eq "[foo]${EOL}norfile${EOL}alive${EOL}dead${EOL}ns=mnt:[7]${EOL}has${EOL}hasnot${EOL}cmd=a b c" "$OUT"
  # a link and a FIFO are not read (a FIFO would block for ever), and the state of such a file is "missing"
  printf 'running\n' > "$TW/real"
  ln -s "$TW/real" "$TW/lnk"
  mkfifo "$TW/fifo"
  RUN_ENV="TW_D=$TW"
  lay 'rd1 "$TW_D/real" && echo "real=$RD"; rd1 "$TW_D/lnk" || echo nolink; rd1 "$TW_D/fifo" || echo nofifo
read_state "$TW_D/lnk" || echo nolinkstate; read_state "$TW_D/fifo" || echo nofifostate; read_state "$TW_D/real" && echo "state=$STATE"'
  RUN_ENV=
  assert_eq "real=running${EOL}nolink${EOL}nofifo${EOL}nolinkstate${EOL}nofifostate${EOL}state=running" "$OUT"
}
reg L-11 layer_read_state_and_process_helpers

test_L12() {
  # tools/apply-layer.sh: replaces the block, keeps the markers and the rest, keeps the mode, refuses bad files
  cat > "$TW/s.sh" <<'EOF'
#!/system/bin/sh
echo before
# LAYER-BEGIN
old block
# LAYER-END
echo after
EOF
  chmod 700 "$TW/s.sh"
  printf 'new one\nnew two\n' > "$TW/layer.test"
  ASOFT_LAYER=$TW/layer.test "$SH" "$TOOLS/apply-layer.sh" "$TW/s.sh"
  assert_eq "#!/system/bin/sh${EOL}echo before${EOL}# LAYER-BEGIN${EOL}new one${EOL}new two${EOL}# LAYER-END${EOL}echo after" "$(cat "$TW/s.sh")"
  assert_mode "$TW/s.sh" 700
  # idempotent
  cp "$TW/s.sh" "$TW/s.copy"
  ASOFT_LAYER=$TW/layer.test "$SH" "$TOOLS/apply-layer.sh" "$TW/s.sh"
  cmp -s "$TW/s.sh" "$TW/s.copy" || fail "not idempotent"
  # no markers, two begin lines, no file
  printf '#!/system/bin/sh\necho x\n' > "$TW/n.sh"
  if ASOFT_LAYER=$TW/layer.test "$SH" "$TOOLS/apply-layer.sh" "$TW/n.sh" 2> /dev/null; then fail "a script without markers was accepted"; fi
  assert_eq "#!/system/bin/sh${EOL}echo x" "$(cat "$TW/n.sh")"
  if "$SH" "$TOOLS/apply-layer.sh" "$TW/missing.sh" 2> /dev/null; then fail "a missing script was accepted"; fi
  # the real layer.inc is what sits in the root script
  if [ -n "${ASOFT_LAYER:-}" ] && [ -f "$ASOFT_LAYER" ]; then
    layer_text "$SCRIPTS/asoft_root.sh" > "$TW/inroot"
    cmp -s "$TW/inroot" "$ASOFT_LAYER" || fail "the root script's block is not layer.inc"
  fi
}
reg L-12 apply_layer_tool

test_L13() {
  # the commands that busybox ash would run as applets before PATH are routed to the fakes in test mode
  _layer_phone
  fake_uid 4711
  lay 'echo "uid=$MYUID owner=$OWNER_UID"; printf "1 4096\n" > /dev/null; echo "statfs=$(stat -f -c "%a %S" "$TR/data")"'
  assert_contains "$OUT" 'uid=4711 owner=4711'
  assert_contains "$OUT" 'statfs=3000000 4096'
  set_pids vold 410 411
  lay 'echo "pids=$(pidof vold)"; ps | head -1'
  assert_contains "$OUT" 'pids=410 411'
}
reg L-13 layer_fake_commands

# _bb_recorder: a busybox that records every call in $TD/bb.calls and runs the real awk for "awk"
_bb_recorder() {
  cat > "$T/data/adb/ksu/bin/busybox" <<'EOS'
#!/bin/sh
printf '%s\n' "$*" >> "$ASOFT_TEST_ROOT/.asoft/bb.calls"
if [ "$1" = awk ]; then shift; exec @AWK@ "$@"; fi
exit 0
EOS
  _ra=$(command -v awk)
  sed "s|@AWK@|$_ra|" "$T/data/adb/ksu/bin/busybox" > "$T/data/adb/ksu/bin/busybox.new"
  mv "$T/data/adb/ksu/bin/busybox.new" "$T/data/adb/ksu/bin/busybox"
  chmod 755 "$T/data/adb/ksu/bin/busybox"
}

test_L14() {
  # awk: the system's own when PATH has one; else a function running the busybox's; the layer's own awk calls
  # (clock, trace, number helpers) never use the function in test mode
  _layer_phone
  _bb_recorder
  lay 'find_tools; have_awk && echo have; _r=$(awk "BEGIN { print 40 + 2 }"); echo "r=$_r"'
  assert_eq "have${EOL}r=42" "$OUT" "a system awk is used"
  assert_nofile "$TD/bb.calls"
  # no_awk: PATH counts as having none, the busybox's awk takes over as a function
  true > "$TD/no_awk"
  lay 'find_tools; have_awk && echo have; _r=$(awk "BEGIN { print 40 + 2 }"); echo "r=$_r"'
  assert_eq "have${EOL}r=42" "$OUT" "the busybox's awk is used"
  assert_eq "awk BEGIN { print 6 * 7 }${EOL}awk BEGIN { print 40 + 2 }" "$(cat "$TD/bb.calls")" "the busybox proved itself, then ran the script's awk"
  # the layer's own calls do not go through it
  rm -f "$TD/bb.calls"
  lay 'find_tools; echo "now=$(now)"; nap 1; echo "now=$(now)"; a_setprop a b; a_write /x "1
2"; num_ge 3 2 && echo ge; calc 6 x 7'
  assert_eq "now=1700000000${EOL}now=1700000001${EOL}ge${EOL}42" "$OUT"
  assert_eq "awk BEGIN { print 6 * 7 }" "$(cat "$TD/bb.calls")" "only the probe went through the busybox, none of the layer's own calls"
  assert_trace_count '^PROP a b$' 1
  # a second find_tools forgets the function when awk is back
  lay 'find_tools; rm -f "$ASOFT_TEST_ROOT/.asoft/no_awk"; find_tools; _r=$(awk "BEGIN { print 1 + 1 }"); echo "r=$_r"'
  assert_eq "r=2" "$OUT"
  assert_eq "awk BEGIN { print 6 * 7 }${EOL}awk BEGIN { print 6 * 7 }" "$(cat "$TD/bb.calls")" "the second find_tools used the system awk (one probe more through the busybox, none after)"
  # an awk counts only when it runs (R-1.5): one that prints nothing is none, as a command and as a busybox applet
  rm -f "$TD/no_awk" "$TD/bb.calls"
  # (busybox ash runs its own awk applet before it looks at PATH, so a fake awk command cannot stand in there)
  if [ "${SH##*/}" != ash ]; then
  write_fake awk <<'EOS'
#!/bin/sh
exit 0
EOS
  lay 'find_tools; have_awk && echo have; _r=$(awk "BEGIN { print 40 + 2 }"); echo "r=$_r"'
  assert_eq "have${EOL}r=42" "$OUT" "a command awk that does nothing hands over to the busybox's"
  assert_eq "awk BEGIN { print 6 * 7 }${EOL}awk BEGIN { print 40 + 2 }" "$(cat "$TD/bb.calls")"
  cat > "$T/data/adb/ksu/bin/busybox" <<'EOS'
#!/bin/sh
exit 0
EOS
  lay 'find_tools; have_awk || echo none; type awk 2>&1 | grep -qi function && echo "a function is left"'
  assert_eq "none" "$OUT" "neither awk runs: no awk, and no function of the dead busybox is left"
  rm -f "$T/bin/awk"
  fi
  # no_awk and no busybox: have_awk fails, the layer still works
  true > "$TD/no_awk"
  rm -f "$T/data/adb/ksu/bin/busybox"
  set_clock 1700000000000
  lay 'find_tools; have_awk || echo none; echo "now=$(now)"; nap 2; echo "now=$(now)"'
  assert_eq "none${EOL}now=1700000000${EOL}now=1700000002" "$OUT"
  # before find_tools nothing is known
  rm -f "$TD/no_awk"
  lay 'have_awk || echo unknown'
  assert_eq unknown "$OUT"
}
reg L-14 layer_awk_fallback

test_L15() {
  _layer_phone
  lay 'a_mkdir /sys/fs/cgroup/asoft_session && echo made; a_mkdir /sys/fs/cgroup/asoft_session || echo exists
a_mkdir /sys/nodir/x || echo noparent'
  assert_eq "made${EOL}exists${EOL}noparent" "$OUT"
  assert_dir "$T/sys/fs/cgroup/asoft_session"
  assert_trace_order '^RUN mkdir /sys/fs/cgroup/asoft_session$' '^RUN mkdir /sys/fs/cgroup/asoft_session$' '^RUN mkdir /sys/nodir/x$'
  assert_trace_count '^RUN' 3
  # a folder holding its control files is removed whole, like a cgroup; a missing one fails
  printf '1\n' > "$T/sys/fs/cgroup/asoft_session/cgroup.procs"
  : > "$TD/trace"
  lay 'a_rmdir /sys/fs/cgroup/asoft_session && echo gone; a_rmdir /sys/fs/cgroup/asoft_session || echo nodir'
  assert_eq "gone${EOL}nodir" "$OUT"
  assert_nofile "$T/sys/fs/cgroup/asoft_session"
  assert_trace_order '^RUN rmdir /sys/fs/cgroup/asoft_session$' '^RUN rmdir /sys/fs/cgroup/asoft_session$'
  assert_trace_count '^RUN' 2
}
reg L-15 layer_mkdir_rmdir

test_L16() {
  # every traced "--bind <source> <stage>/view/<name>" links $TD/view/<name> to the prefixed source at once,
  # and view_path says where the view is read from (R-6.31 step 7a)
  _layer_phone
  lay 'view_path runtime; echo; a_mount --bind /data/adb/asoft-ios/runtime /data/adb/asoft-ios/view/runtime
a_mount --bind /data/adb/asoft-ios/session /data/adb/asoft-ios/view/session
a_mount -o remount,bind,ro /data/adb/asoft-ios/view/runtime /data/adb/asoft-ios/view/runtime
a_mount --bind /a /b; a_mount --bind /a /data/adb/asoft-ios/view/x/y; a_mount --bind /a /data/adb/asoft-ios/viewx/z
view_path session; echo'
  assert_eq "$TD/view/runtime${EOL}$TD/view/session" "$OUT"
  assert_eq "$STAGE/runtime" "$(readlink "$TD/view/runtime")"
  assert_eq "$STAGE/session" "$(readlink "$TD/view/session")"
  assert_eq "runtime session" "$(ls "$TD/view" | tr '\n' ' ' | sed 's/ $//')" "only the two binds into the view"
  # reading through the link shows the real folder
  put_file "$STAGE/runtime/probe.txt" seen
  assert_eq seen "$(cat "$TD/view/runtime/probe.txt")"
  # a bind of the same name again replaces the link; the cover then completes the view with the entries no bind
  # made, and never replaces one a bind made: a session that binds a wrong source stays wrong after the cover
  mkdir -p "$T/other"
  lay 'a_mount --bind /data/adb/other /data/adb/asoft-ios/view/runtime'
  assert_eq "$T/data/adb/other" "$(readlink "$TD/view/runtime")"
  lay 'a_mount --move /data/adb/asoft-ios/view /data'
  assert_eq "$T/data/adb/other" "$(readlink "$TD/view/runtime")" "a wrong bind stays wrong after the cover"
  assert_eq "$STAGE/session" "$(readlink "$TD/view/session")" "a bind that was right stays"
  assert_eq "$STAGE/image" "$(readlink "$TD/view/image")" "an entry no bind made is completed (no app_load: the stage)"
  assert_eq "$STAGE/data" "$(readlink "$TD/view/data")"
  assert_eq "data image runtime session" "$(ls "$TD/view" | tr '\n' ' ' | sed 's/ $//')"
  # on a phone the view is read from the stage's own folder
  lay 'TEST=0; STAGE=/data/adb/asoft-ios; view_path image'
  assert_eq /data/adb/asoft-ios/view/image "$OUT"
}
reg L-16 layer_view_binds

test_L17() {
  # the phone branch of a_spawn (test mode off): the env -i assembly, the redirections and the background job
  # run once for real, with harmless commands
  _env=$(command -v env) || skip "no env on this PC"
  [ -x /bin/sh ] || skip "no /bin/sh"
  {
    printf '#!/system/bin/sh\n'
    layer_text "$SCRIPTS/asoft_root.sh"
    cat <<'EOF'
a_spawn x -I -v A=1 -o "$1/o1" -- "$2"
a_spawn y -v B=2 -o "$1/o2" -- "$2"
a_spawn z -o "$1/o3" -e "$1/e3" -- /bin/sh -c 'echo out; echo err >&2; cat'
wait
a_spawn z -o "$1/o3" -- /bin/sh -c 'echo again'
wait
EOF
  } > "$TW/phone.sh"
  mkdir -p "$TW/o"
  run_notest "$TW/phone.sh" "$TW/o" "$_env"
  assert_rc 0
  assert_eq 'A=1' "$(cat "$TW/o/o1")" "env -i leaves exactly the given variables"
  assert_contains "$(cat "$TW/o/o2")" 'B=2'
  assert_contains "$(cat "$TW/o/o2")" 'PATH='
  assert_eq "out${EOL}again" "$(cat "$TW/o/o3")" "stdout is appended"
  assert_eq err "$(cat "$TW/o/e3")" "stderr goes to its own file"
}
reg L-17 layer_spawn_phone_branch
