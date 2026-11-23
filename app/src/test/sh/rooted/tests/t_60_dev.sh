# T-91 and T-92: the dev script (scripts/asoft_dev.sh, specification section 13).

_DEV_APK=/data/app/~~x==/com.asoft.ios.dev-y==/base.apk

# a fake app_process that records its environment and arguments and prints three lines
_fake_app_process() {
  put_file "$T/system/bin/app_process"
  cat > "$T/system/bin/app_process" <<'EOF'
#!/bin/sh
D=$ASOFT_TEST_ROOT/.asoft
{ echo "CLASSPATH=$CLASSPATH"; for a in "$@"; do echo "arg:$a"; done; } > "$D/ap.args"
echo "line one"
printf 'line two\r\n'
printf 'line\001three\tx\n'
exit 7
EOF
  chmod 755 "$T/system/bin/app_process"
}

# a fake timeout in $T/bin that records its first argument (the dev script uses it when there is one)
_fake_timeout() {
  write_fake timeout <<'EOF'
#!/bin/sh
echo "$1" > "$ASOFT_TEST_ROOT/.asoft/timeout.arg"
shift
exec "$@"
EOF
}

test_T91() {
  ph_procs
  put_file "$T$_DEV_APK" apk
  _fake_app_process
  _fake_timeout
  run_dev bootscreen "$_DEV_APK" 30
  assert_eq 45 "$(cat "$TD/timeout.arg")" "timeout is seconds + 15"
  assert_rc 0
  assert_eq "| line one${EOL}| line two${EOL}| linethree	x${EOL}@@OK bootscreen" "$OUT"
  check_answer
  assert_file "$TD/ap.args"
  assert_eq "CLASSPATH=$T$_DEV_APK${EOL}arg:/system/bin${EOL}arg:com.asoft.ios.RootedBootScreen${EOL}arg:$T$_DEV_APK${EOL}arg:$STAGE${EOL}arg:30${EOL}arg:alone" "$(cat "$TD/ap.args")"
  # the dev script writes nothing and reads nothing from the stage
  assert_nofile "$STAGE"
  # a long line is cut at 400 bytes, and at most 4000 rows come back
  cat > "$T/system/bin/app_process" <<'EOF'
#!/bin/sh
awk 'BEGIN { for (i = 0; i < 450; i++) printf "u"; printf "\n"; for (i = 0; i < 4500; i++) print "r" i }'
EOF
  run_dev bootscreen "$_DEV_APK" 10
  assert_rc 0
  assert_eq 25 "$(cat "$TD/timeout.arg")" "timeout is seconds + 15"
  assert_eq 4000 "$(grep -c '^| ' "$OUTF")"
  assert_eq 403 "$(sed -n 1p "$OUTF" | wc -c | tr -d ' ')" "first row: '| ' + 400 bytes + LF"
  assert_closing '@@OK bootscreen'
}
reg T-91 dev_bootscreen

test_T92() {
  ph_procs
  put_file "$T$_DEV_APK" apk
  _fake_app_process
  _u="@@REFUSED usage: bootscreen <apk> <seconds>"
  _no_run() { [ ! -e "$TD/ap.args" ] || fail "the fake app_process ran: $1"; }
  _usage() {
    rm -f "$TD/ap.args"
    run_dev "$@"
    assert_rc 3 "args: $*"
    assert_eq "$_u" "$OUT" "args: $*"
    _no_run "$*"
  }
  _refused() {
    rm -f "$TD/ap.args"
    run_dev "$@"
    assert_rc 2 "args: $*"
    assert_match '^@@REFUSED ' "$OUT" "args: $*"
    _no_run "$*"
  }
  _usage bootscreen "$_DEV_APK" 9
  _usage bootscreen "$_DEV_APK" 61
  _usage bootscreen "$_DEV_APK" abc
  _usage bootscreen "$_DEV_APK" 070
  _usage bootscreen "$_DEV_APK"
  _usage bootscreen
  _usage bootscreen "$_DEV_APK" 30 extra
  _usage bootscreen "/data/app/~~x==/com.asoft.ios.dev-y==/../base.apk" 30
  _usage bootscreen "/data/app/~~x==/com.asoft.ios.dev y==/base.apk" 30
  _usage bootscreen "/data/app/~~x==/com.other-y==/base.apk" 30
  _usage bootscreen "/data/app/~~x==/com.asoft.ios.dev-y==/split.apk" 30
  _usage bootscreen "relative/base.apk" 30
  _usage unknownverb
  _usage
  # a missing file, a link, a directory
  _refused bootscreen "/data/app/~~x==/com.asoft.ios-missing==/base.apk" 30
  mkdir -p "$T/data/app/~~x==/com.asoft.ios-link=="
  ln -s "$T$_DEV_APK" "$T/data/app/~~x==/com.asoft.ios-link==/base.apk"
  _refused bootscreen "/data/app/~~x==/com.asoft.ios-link==/base.apk" 30
  mkdir -p "$T/data/app/~~x==/com.asoft.ios-dir==/base.apk"
  _refused bootscreen "/data/app/~~x==/com.asoft.ios-dir==/base.apk" 30
  # an open session (rule a), and rule b
  _boot=$(cat "$T/proc/sys/kernel/random/boot_id")
  mkdir -p "$STAGE/control"
  printf '%s\n' "$_boot" > "$STAGE/control/boot"
  printf 'running\n' > "$STAGE/control/state"
  _refused bootscreen "$_DEV_APK" 30
  assert_contains "$OUT" session
  printf 'returned\n' > "$STAGE/control/state"
  run_dev bootscreen "$_DEV_APK" 30
  assert_rc 0 "a returned session is not open"
  add_proc 4242 xnuhost xnuhost 'mnt:[4026539999]'
  printf '4242\n' > "$STAGE/control/xnuhost.pid"
  printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
  _refused bootscreen "$_DEV_APK" 30
  rm -rf "$STAGE/control"
  # no app_process
  rm -f "$T/system/bin/app_process"
  _refused bootscreen "$_DEV_APK" 30
  assert_contains "$OUT" app_process
  # test variable as root
  _fake_app_process
  fake_uid 0
  _usage_root() { rm -f "$TD/ap.args"; run_dev bootscreen "$_DEV_APK" 30; assert_rc 3; assert_contains "$OUT" 'ASOFT_TEST_ROOT is refused under uid 0'; _no_run root; }
  _usage_root
}
reg T-92 dev_refusals
