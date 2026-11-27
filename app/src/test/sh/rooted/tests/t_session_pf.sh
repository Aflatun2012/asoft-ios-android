# T-06, T-25 to T-27: the session script's preflight (section 5).
# Each fault test builds a fresh good phone per case (pf_fresh) and names the failing case in its message.

test_T25() {
  good_phone
  snap before
  run_pf
  assert_rc 0
  check_answer
  assert_eq "@@RESULT preflight model SM-S938B device pa3q soc SM8750
@@RESULT preflight runtime 2 hashed
@@RESULT preflight image 2 checked 2 rehashed
@@RESULT preflight busybox /data/adb/ksu/bin/busybox
@@RESULT preflight selinux Enforcing
@@RESULT preflight battery 80 250
@@RESULT preflight free 11718
@@RESULT preflight render full
@@RESULT preflight keys /dev/input/event2
@@OK preflight" "$OUT"
  assert_snap_same before
  assert_trace_empty
  # the other supported phone, and the fast render size
  good_phone s24
  PF_ARGS="bin/xnuhost 1 fast"
  run_pf
  assert_rc 0
  assert_contains "$OUT" "@@RESULT preflight model SM-S928B"
  # the whole screen word: its row says it; a word out of order is refused
  pf_fresh
  PF_ARGS="bin/xnuhost 1 fast,hz60,fps,cell"
  run_pf
  assert_rc 0
  assert_contains "$OUT" "@@RESULT preflight render fast,hz60,fps,cell"
  pf_fresh
  PF_ARGS="bin/xnuhost 1 full,cell,fps"
  run_pf
  assert_rc 2
  assert_contains "$OUT" "render size"
  pf_fresh
  PF_ARGS="bin/xnuhost 1 fast,fps,hz60"
  run_pf
  assert_rc 2
  assert_contains "$OUT" "render size"
  pf_fresh
  ph_props s24
  ph_port s24
  run_pf
  assert_rc 0
  assert_contains "$OUT" "device e3q soc SM8650"
  # a refusal prints one line and no rows
  pf_fresh
  pf_fault model
  run_pf
  assert_rc 2
  assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')"
  # shape errors are usage errors
  pf_fresh
  run_session --preflight bin/xnuhost 1
  assert_rc 3
  assert_match '^@@REFUSED usage: ' "$OUT"
  run_session --preflight ../bin/xnuhost 1 full
  assert_rc 3
  run_session --preflight bin/xnuhost x full
  assert_rc 3
}
reg T-25 preflight_good_phone_and_no_writes

test_T26() {
  # <fault id>@<words the refusal must contain>
  cat > "$TW/faults" <<'EOF'
model@unsupported phone model
nomodel@model unknown
device@device e3q
soc@SoC SM8650
abi@session ABI 2
notlisted@not named in runtime.sha256
notexec@not executable
notelf@not an arm64 program
notarm@not an arm64 program
rtchanged@differs from its checksum
rtunlisted@does not list
rtlink@does not list
rtlistedlink@not a regular file
rtgroupw@not root's
rtnojson@does not list runtime.json
rtmalformed@bad lines
rtdirwrite@not root's
rtnolist@runtime.sha256
rtemptylist@not named
noruntime@no runtime installed
noimage@no iOS image set
setgroupw@not a real folder owned by root
datalink@Data store
imgid@changed since
imgsmall@differs from its checksum
imgunlisted@does not list
imgnoids@image.ids
imgnoid@changed since
nobb@no busybox
bbapplet@lacks the applets: awk
noresetprop@resetprop
nsdiffer@init's mount namespace
notboot@Android's framework is down
nozygote@Android's framework is down
nosystemserver@Android's framework is down
nosf@Android's framework is down
mountstage@session is open or never returned
mountset@session is open or never returned
mountroot@session is open or never returned
stateopen@session is open (state running)
staterecord@still runs in its mount namespace
cgroupleft@session cgroup
nogetevent@getevent is missing
novolup@volume up
novoldown@volume down
battlow@battery too low
battunread@battery is not readable
batttempbad@battery is not readable
temp420@battery too warm (42.0 degrees
free1@below the 2048 MiB a session needs
nolockw@wake_lock
notick@not confirmed
render@render size
EOF
  while read -r _line; do
    _id=${_line%%@*}
    _kw=${_line#*@}
    pf_fresh
    pf_fault "$_id" || fail "unknown fault $_id"
    run_pf
    assert_rc 2 "fault $_id"
    assert_match '^@@REFUSED ' "$OUT" "fault $_id"
    assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "fault $_id: one line"
    assert_contains "$OUT" "$_kw" "fault $_id"
    # a refusal changes nothing
    assert_trace_empty
  done < "$TW/faults"
  # the cases at the edge that must pass
  for _id in battcharging battfull batt30 temp419 tempneg free2 free3 tick; do
    pf_fresh
    pf_fault "$_id" || fail "unknown fault $_id"
    run_pf
    assert_rc 0 "edge case $_id must pass: $OUT"
  done
  # the 64 MiB limit of the image's rehash
  pf_fresh
  pf_big_image 67108864
  pf_keep_mtime "$IMG/os.img" pf_poke "$IMG/os.img" 5
  run_pf
  assert_rc 0 "a 67108864 byte image file is not rehashed: $OUT"
  assert_contains "$OUT" "image 2 checked 1 rehashed"
  RUN_ENV="ASOFT_VERIFY_IMAGE=1"
  run_pf
  assert_rc 2 "ASOFT_VERIFY_IMAGE=1 rehashes the big file"
  assert_contains "$OUT" "differs from its checksum"
  pf_fresh
  pf_big_image 67108863
  run_pf
  assert_rc 2 "a 67108863 byte image file is rehashed"
  assert_contains "$OUT" "differs from its checksum"
  # tick: with it the run passes and only then
  pf_fresh
  RUN_ENV="ASOFT_APP=1 ASOFT_ACK=0"
  run_pf
  assert_rc 2
  assert_contains "$OUT" "not confirmed"
  # a refused uid: a stand-in id that is not root's is not a test-mode failure, uid 0 is refused with exit 3 elsewhere (T-16)
}
reg T-26 preflight_each_fault

test_T27() {
  # <fault that must be reported>@<fault that comes later>@<words of the first refusal>
  cat > "$TW/pairs" <<'EOF'
abi@model@session ABI 2
model@noruntime@unsupported phone model
notexec@rtchanged@not executable
rtunlisted@imgid@does not list
imgid@noresetprop@changed since
nobb@nozygote@no busybox
nsdiffer@nozygote@init's mount namespace
nozygote@stateopen@Android's framework is down
stateopen@battlow@session is open
mountstage@nogetevent@session is open or never returned
battlow@free1@battery too low
nogetevent@nolockw@getevent is missing
free1@nolockw@below the 2048 MiB a session needs
nolockw@notick@wake_lock
notick@render@not confirmed
EOF
  while read -r _line; do
    _a=${_line%%@*}
    _rest=${_line#*@}
    _b=${_rest%%@*}
    _kw=${_rest#*@}
    pf_fresh
    pf_fault "$_a" || fail "unknown fault $_a"
    pf_fault "$_b" || fail "unknown fault $_b"
    run_pf
    assert_rc 2 "pair $_a + $_b"
    assert_contains "$OUT" "$_kw" "pair $_a + $_b: the first check in R-5 order must be reported"
  done < "$TW/pairs"
}
reg T-27 preflight_first_fault_wins

test_T06() {
  good_phone
  # a 3 GiB image file (sparse, never read: it is over the rehash limit) and 3000000 blocks of 4096 bytes free
  pf_big_image 3221225472
  printf '3000000 4096\n' > "$TD/statfs"
  run_pf
  assert_rc 0 "a 3 GiB file and 12 GB free must pass: $OUT"
  assert_contains "$OUT" "image 2 checked 1 rehashed"
  assert_contains "$OUT" "free 11718"
  # just below and at 2 GiB of free space, in blocks that make the product pass 2^31
  printf '524287 4096\n' > "$TD/statfs"
  run_pf
  assert_rc 2
  assert_contains "$OUT" "below the 2048 MiB a session needs"
  printf '524288 4096\n' > "$TD/statfs"
  run_pf
  assert_rc 0 "exactly 2 GiB passes: $OUT"
  printf '4294967296 4096\n' > "$TD/statfs"
  run_pf
  assert_rc 0 "a size of 2^44 bytes passes: $OUT"
}
reg T-06 preflight_big_numbers

# T-26 (R-1.6.21): the commands that can hang are run under timeout and a timeout counts as failure or empty answer.
# busybox ash runs its own timeout applet before it looks at PATH, so the fake cannot stand in there.
test_T26b() {
  if [ "${SH##*/}" = ash ]; then skip "busybox ash does not run a fake timeout"; fi
  # the one-shot getevent -pl: 5 s
  pf_fresh
  sess_fake_timeout
  run_pf
  assert_rc 0
  assert_grep "$TD/timeout_calls" '^5 getevent$'
  # ... and a getevent that hangs is a device list without the keys
  pf_fresh
  sess_fake_timeout
  printf 'getevent\n' > "$TD/timeout_hang"
  run_pf
  assert_rc 2
  assert_contains "$OUT" "volume up"
  # settings get in the baseline: 10 s; a hang is an empty answer, so adb stays 0
  sess_reset
  sess_phone
  sess_fake_timeout
  set_prop sys.usb.config mtp
  put_file "$TD/settings/adb_enabled" 1
  run_sess
  assert_rc 0
  assert_grep "$TD/timeout_calls" '^10 settings$'
  assert_grep "$STAGE/control/base/usb" '^adb=1$'
  sess_reset
  sess_phone
  sess_fake_timeout
  set_prop sys.usb.config mtp
  put_file "$TD/settings/adb_enabled" 1
  printf 'settings\n' > "$TD/timeout_hang"
  run_sess
  assert_rc 0
  assert_grep "$STAGE/control/base/usb" '^adb=0$'
  assert_no_trace '^SPAWN usb-watch'
}
reg T-26b preflight_commands_run_under_timeout

# R-1.5, R-5.9: an awk counts only when it runs, and the preflight refuses without one. R-6.31 7a / R-5.7 / R-5.8: a
# verification that gives no answer (here: the checksum function made to print nothing for one folder) is a
# difference, not a pass.
test_T26c() {
  pf_fresh
  fx_dead_awk
  run_pf
  assert_rc 2
  assert_contains "$OUT" "no awk that runs"
  for _what in runtime image; do
    pf_fresh
    sed -i "s|^verify_listed() {\$|verify_listed() { case \$1 in */$_what*) return 0 ;; esac|" "$STAGE/bin/asoft_session.sh"
    run_pf
    assert_rc 2 "$_what: $OUT"
    assert_contains "$OUT" "$_what: the check gave no answer"
  done
}
reg T-26c preflight_dead_awk_and_empty_verification
