# T-14 to T-24: the root script's format, usage, status, setup and put.
# They run the staged root script on a good phone; the session and return scripts are the real ones when
# scripts/ has them, else the stubs of tests/stubs/.

test_T14() {
  good_phone
  cp "$TESTS/stubs/stub_session.sh" "$TW/new_script.sh"
  _sz=$(size_of "$TW/new_script.sh")
  _sum=$(sha_of "$TW/new_script.sh")
  for _v in "status" "setup" "preflight bin/xnuhost 1 full" "return" "logs" "logfile session 0 1000" \
    "logfile start 0 1000" "bogus" "start 100 1 bin/xnuhost 1 full 600" "return" "logs" "logfile start 0 100" \
    "status" "put asoft_session.sh $_sz $_sum" "preflight bin/xnuhost 1 fast"; do
    RUN_IN=$TW/new_script.sh
    # shellcheck disable=SC2086
    run_root $_v
    check_answer
    case $RC in 0|2|3|4) ;; *) fail "verb $_v: exit code $RC" ;; esac
  done
  # the rows of one answer never pass 4000 and every closing line is the last: checked by check_answer
}
reg T-14 answers_have_the_wire_format

test_T15() {
  good_phone
  _h=$(printf '%064d' 1)
  _hu=$(printf 'A%063d' 1)
  _h63=$(printf '%063d' 1)
  _usage_case() {
    # shellcheck disable=SC2068
    run_root "$@"
    assert_rc 3 "args: $*"
    assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "one line for $*"
    assert_match '^@@REFUSED usage: ' "$OUT" "args: $*"
  }
  _usage_case
  _usage_case bogus
  _usage_case status extra
  _usage_case setup x
  _usage_case logs x
  _usage_case return x
  _usage_case put
  _usage_case put asoft_session.sh 10
  _usage_case put asoft_session.sh 10 "$_h" extra
  _usage_case put other.sh 10 "$_h"
  _usage_case put asoft_session.sh 0 "$_h"
  _usage_case put asoft_session.sh 1048577 "$_h"
  _usage_case put asoft_session.sh abc "$_h"
  _usage_case put asoft_session.sh -5 "$_h"
  _usage_case put asoft_session.sh 10 "$_hu"
  _usage_case put asoft_session.sh 10 "$_h63"
  _usage_case put boot.path 0 "$_h"
  _usage_case put boot.path 513 "$_h"
  _usage_case preflight
  _usage_case preflight bin/xnuhost 1
  _usage_case preflight /bin/xnuhost 1 full
  _usage_case preflight bin/../xnuhost 1 full
  _usage_case preflight "bin/xnu host" 1 full
  _usage_case preflight bin/xnuhost 12345 full
  _usage_case preflight bin/xnuhost x full
  _usage_case preflight bin/xnuhost 1 half
  _usage_case preflight bin/xnuhost 1 full extra
  _usage_case start 100 1 bin/xnuhost 1 full 29
  _usage_case start 100 1 bin/xnuhost 1 full 601
  _usage_case start 100 1 bin/xnuhost 1 full abc
  _usage_case start 100 1 bin/xnuhost 1 full ''
  _usage_case start 100 2 bin/xnuhost 1 full 600
  _usage_case start 12345678901 1 bin/xnuhost 1 full 600
  _usage_case start x 1 bin/xnuhost 1 full 600
  _usage_case start 100 1 bin/xnuhost 1 half 600
  _usage_case start 100 1 bin/xnuhost 1 full
  _usage_case logfile
  _usage_case logfile session 0
  _usage_case logfile session 0 0
  _usage_case logfile session 0 1048577
  _usage_case logfile session 1234567890123456789 100
  _usage_case logfile xnuhost- 0 100
  _usage_case logfile xnuhost-1234567890123456789 0 100
  _usage_case logfile other 0 100
  _usage_case logfile session x 100
  # the limits that are fine: shapes pass (the answers are then something else than usage)
  run_root start 100 1 bin/xnuhost 1 full 30
  assert_not_contains "$OUT" 'usage:'
  run_root logfile session 0 1048576
  assert_not_contains "$OUT" 'usage:'
}
reg T-15 usage_errors

test_T16() {
  good_phone
  fake_uid 0
  for _f in $(script_files); do
    case $_f in
      */asoft_root.sh) run_sc "$_f" status; assert_rc 3 root; assert_match '^@@REFUSED ASOFT_TEST_ROOT is refused under uid 0' "$OUT" ;;
      */asoft_dev.sh) run_sc "$_f" bootscreen /data/app/a/com.asoft.ios/base.apk 30; assert_rc 3 dev
        assert_match '^@@REFUSED ' "$OUT" ;;
      */asoft_session.sh) run_sc "$_f" --preflight bin/xnuhost 1 full; assert_rc 3 session ;;
      */asoft_return.sh) rm -f "$T/system/build.prop"; run_sc "$_f" app; assert_rc 3 return ;;
    esac
  done
}
reg T-16 test_variable_as_root_is_refused

test_T17() {
  good_phone
  fake_uid 1000
  RUN_IN=/dev/null
  for _f in $(script_files); do
    case $_f in
      */asoft_root.sh) run_notest "$_f" status; assert_rc 2 root; assert_match '^@@REFUSED .*not root' "$OUT" ;;
      */asoft_dev.sh) run_notest "$_f" bootscreen /data/app/a/com.asoft.ios/base.apk 30; assert_rc 2 dev
        assert_match '^@@REFUSED .*not root' "$OUT" ;;
    esac
  done
}
reg T-17 not_root_is_refused

_status_expect() {
  _sess=$(sha_of "$STAGE/bin/asoft_session.sh")
  _ret=$(sha_of "$STAGE/bin/asoft_return.sh")
  _bp=$(sha_of "$STAGE/bin/boot.path")
  _ap=$(sha_of "$STAGE/bin/app.path")
  _pc=$(sha_of "$STAGE/bin/port.conf")
  _rj=$STAGE/runtime/runtime.json
  _mj=$IMG/manifest.json
  cat <<EOF
@@RESULT stage present
@@RESULT script asoft_session.sh $_sess
@@RESULT script asoft_return.sh $_ret
@@RESULT script boot.path $_bp
@@RESULT script app.path $_ap
@@RESULT script port.conf $_pc
@@RESULT tools busybox /data/adb/ksu/bin/busybox resetprop /data/adb/ksu/bin/resetprop
@@RESULT device SM-S938B pa3q SM8750
@@RESULT runtime present
@@RESULT runtime-list $(sha_of "$STAGE/runtime.sha256")
@@RESULT image present
@@RESULT image-lists present
@@RESULT json runtime.json $(size_of "$_rj")
| runtime.json $(tr '\n' ' ' < "$_rj")
@@RESULT json manifest.json $(size_of "$_mj")
| manifest.json $(tr '\n' ' ' < "$_mj")
@@RESULT session none never
@@RESULT store none
@@RESULT outcome none
@@RESULT cause none
@@OK status
EOF
}

test_T18() {
  good_phone
  snap before
  run_root status
  assert_rc 0
  _exp=$(_status_expect)
  assert_eq "$_exp" "$OUT" "the status rows"
  assert_snap_same before
  assert_trace_empty
  # a script that is not root's is reported as none; no busybox and no resetprop
  chmod 770 "$STAGE/bin/asoft_return.sh"
  rm -f "$T/data/adb/ksu/bin/busybox" "$T/data/adb/ksu/bin/resetprop"
  rm -f "$STAGE/bin/boot.path"
  set_prop ro.soc.model ""
  del_prop ro.product.device
  run_root status
  assert_out_line "@@RESULT script asoft_return.sh none"
  assert_out_line "@@RESULT script boot.path none"
  assert_out_line "@@RESULT tools busybox none resetprop none"
  assert_out_line "@@RESULT device SM-S938B unknown unknown"
  # the second busybox place is taken when the first has none
  put_file "$T/data/adb/ap/bin/busybox"
  chmod 755 "$T/data/adb/ap/bin/busybox"
  run_root status
  assert_out_line "@@RESULT tools busybox /data/adb/ap/bin/busybox resetprop none"
}
reg T-18 status_rows

test_T19() {
  good_phone
  _rj=$STAGE/runtime/runtime.json
  # too large
  awk 'BEGIN { s = "x"; for (i = 0; i < 70000; i++) printf "y" }' > "$_rj"
  run_root status
  assert_out_line "@@RESULT json runtime.json toolarge 70000"
  assert_no_grep "$OUTF" '^\| runtime.json'
  # exactly 65536 is still passed on, in 66 rows
  awk 'BEGIN { for (i = 0; i < 65536; i++) printf "z" }' > "$_rj"
  run_root status
  assert_out_line "@@RESULT json runtime.json 65536"
  assert_eq 66 "$(grep -c '^| runtime.json ' "$OUTF")" "rows of a 65536-byte file"
  # LF, CR, tab and bytes above 127
  awk 'BEGIN { for (i = 0; i < 300; i++) printf "ab\ncd\tef\r\n\303\251gh%d", i }' > "$_rj"
  head -c 2500 "$_rj" > "$_rj.cut"
  mv "$_rj.cut" "$_rj"
  assert_eq 2500 "$(size_of "$_rj")"
  run_root status
  assert_out_line "@@RESULT json runtime.json 2500"
  grep '^| runtime.json ' "$OUTF" | sed 's/^| runtime.json //' > "$TW/chunks"
  assert_eq 3 "$(wc -l < "$TW/chunks" | tr -d ' ')" "number of chunks"
  _longest=$(awk '{ if (length($0) > m) m = length($0) } END { print m }' "$TW/chunks")
  [ "$_longest" -le 1000 ] || fail "a chunk of $_longest bytes"
  tr -d '\n' < "$TW/chunks" > "$TW/joined"
  tr '\n\r\t' '   ' < "$_rj" | LC_ALL=C tr -c ' -~' '?' > "$TW/expected"
  cmp -s "$TW/joined" "$TW/expected" || fail "the chunks do not add up to the file with LF, CR, tab and high bytes replaced"
  # group-writable: untrusted
  chmod 660 "$_rj"
  run_root status
  assert_out_line "@@RESULT json runtime.json untrusted"
  assert_no_grep "$OUTF" '^\| runtime.json'
  # absent
  rm -f "$_rj"
  run_root status
  assert_out_line "@@RESULT json runtime.json none"
  assert_out_line "@@RESULT runtime none"
  assert_out_line "@@RESULT image present"
  # the manifest: the same words
  rm -f "$IMG/manifest.json"
  run_root status
  assert_out_line "@@RESULT json manifest.json none"
  assert_out_line "@@RESULT image none"
}
reg T-19 json_pass_through

_outcome_row() { # file content -> the outcome row of status
  printf '%s\n' "$1" > "$STAGE/return.outcome"
  run_root status
  grep '^@@RESULT outcome ' "$OUTF"
}
test_T20() {
  good_phone
  assert_eq "@@RESULT outcome inplace 1 x" "$(_outcome_row 'inplace 1 x')"
  assert_eq "@@RESULT outcome failsafe 2 y" "$(_outcome_row 'failsafe 2 y')"
  assert_eq "@@RESULT outcome reboot 3 asked" "$(_outcome_row 'reboot 3 asked')"
  assert_eq "@@RESULT outcome none" "$(_outcome_row 'garbage')"
  assert_eq "@@RESULT outcome none" "$(_outcome_row 'inplacex 1')"
  _long=$(awk 'BEGIN { printf "inplace "; for (i = 0; i < 392; i++) printf "q" }')
  _row=$(_outcome_row "$_long")
  assert_eq 400 ${#_long}
  assert_eq $((17 + 200)) ${#_row} "the row is the tag, outcome and 200 characters"
  # only the first line counts
  printf 'inplace 5 first\nsecond line\n' > "$STAGE/return.outcome"
  run_root status
  assert_out_line "@@RESULT outcome inplace 5 first"
  # an empty file and a missing file
  true > "$STAGE/return.outcome"
  run_root status
  assert_out_line "@@RESULT outcome none"
  rm -f "$STAGE/return.outcome"
  run_root status
  assert_out_line "@@RESULT outcome none"
  # a link is not trusted
  printf 'inplace 9 link\n' > "$T/elsewhere"
  ln -s "$T/elsewhere" "$STAGE/return.outcome"
  run_root status
  assert_out_line "@@RESULT outcome none"
}
reg T-20 outcome_row

_cause_row() { # file content -> the cause row of status
  printf '%s\n' "$1" > "$STAGE/return.cause"
  run_root status
  grep '^@@RESULT cause ' "$OUTF"
}

# R-4.4 item 9: the line of return.cause, only with one of the nine cause words
test_T20c() {
  good_phone
  run_root status
  assert_out_line "@@RESULT cause none"
  for _c in keys guest asked app engine noready nostart failed manual; do
    assert_eq "@@RESULT cause $_c 7 booted" "$(_cause_row "$_c 7 booted")"
  done
  assert_eq "@@RESULT cause noready 9 notbooted 600" "$(_cause_row 'noready 9 notbooted 600')"
  assert_eq "@@RESULT cause asked 9 booted a test asked" "$(_cause_row 'asked 9 booted a test asked')"
  assert_eq "@@RESULT cause none" "$(_cause_row 'garbage')"
  assert_eq "@@RESULT cause none" "$(_cause_row 'keys')"
  assert_eq "@@RESULT cause none" "$(_cause_row 'keysx 1 booted')"
  assert_eq "@@RESULT cause none" "$(_cause_row 'inplace 1 x')"
  _long=$(awk 'BEGIN { printf "asked 1 booted "; for (i = 0; i < 385; i++) printf "q" }')
  _row=$(_cause_row "$_long")
  assert_eq 400 ${#_long}
  assert_eq $((15 + 200)) ${#_row} "the row is the tag, cause and 200 characters"
  # only the first line counts; the outcome row is still there, before it
  printf 'keys 5 booted\nsecond line\n' > "$STAGE/return.cause"
  printf 'inplace 5 first\n' > "$STAGE/return.outcome"
  run_root status
  assert_out_line "@@RESULT cause keys 5 booted"
  assert_eq "@@RESULT outcome inplace 5 first|@@RESULT cause keys 5 booted|@@OK status" "$(tail -n 3 "$OUTF" | tr '\n' '|' | sed 's/|$//')"
  # an empty file, a missing file, a link
  true > "$STAGE/return.cause"
  run_root status
  assert_out_line "@@RESULT cause none"
  rm -f "$STAGE/return.cause"
  run_root status
  assert_out_line "@@RESULT cause none"
  printf 'keys 9 booted\n' > "$T/elsewhere"
  ln -s "$T/elsewhere" "$STAGE/return.cause"
  run_root status
  assert_out_line "@@RESULT cause none"
}
reg T-20c cause_row

# make control files: <boot id> <state>
_ctl() {
  mkdir -p "$STAGE/control"
  printf '%s\n' "$1" > "$STAGE/control/boot"
  printf '%s\n' "$2" > "$STAGE/control/state"
}
test_T21() {
  good_phone
  _boot=$(cat "$T/proc/sys/kernel/random/boot_id")
  _row_is() { # expected row
    run_root status
    assert_out_line "@@RESULT session $1" "status"
    run_root logs
    assert_out_line "@@RESULT session $1" "logs"
  }
  _row_is "none never"
  _ctl "$_boot" running;  _row_is "open running"
  _ctl "$_boot" starting; _row_is "open starting"
  _ctl "$_boot" returning; _row_is "open returning"
  _ctl "$_boot" failed;   _row_is "none failed"
  _ctl "$_boot" returned; _row_is "none returned"
  _ctl "other-boot" starting; _row_is "none never"
  _ctl "other-boot" returning; _row_is "none never"
  # an empty state word of this boot is read twice (a short wait) and is then not open
  _ctl "$_boot" ""; _row_is "none unknown"
  # rule b: the recorded engine pid still has the recorded namespace
  _ctl "$_boot" returned
  add_proc 4242 xnuhost xnuhost 'mnt:[4026539999]'
  printf '4242\n' > "$STAGE/control/xnuhost.pid"
  printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
  _row_is "open unknown"
  # another namespace: not open
  printf 'mnt:[4026531000]\n' > "$STAGE/control/mntns"
  _row_is "none returned"
  # the engine is gone
  printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
  rm_proc 4242 xnuhost
  _row_is "none returned"
  # rule a wins when both hold
  _ctl "$_boot" running
  add_proc 4242 xnuhost xnuhost 'mnt:[4026539999]'
  _row_is "open running"
  rm -rf "$STAGE/control"
  _row_is "none never"
}
reg T-21 session_open_rule

test_T22() {
  good_phone
  rm -rf "$STAGE/logs" "$STAGE/view"
  run_root setup
  assert_rc 0
  assert_eq "@@RESULT stage present${EOL}@@OK setup" "$OUT"
  assert_dir "$STAGE/logs"
  assert_dir "$STAGE/view"
  assert_mode "$STAGE/logs" 700
  assert_mode "$STAGE/view" 700
  snap before
  run_root setup
  assert_rc 0
  assert_snap_same before
  # content is not touched
  put_file "$STAGE/logs/keep.txt" keep
  run_root setup
  assert_file "$STAGE/logs/keep.txt"
  # view is a link: refused, and it is not followed
  rm -rf "$STAGE/view"
  mkdir -p "$T/elsewhere"
  ln -s "$T/elsewhere" "$STAGE/view"
  run_root setup
  assert_rc 2
  assert_contains "$OUT" '@@REFUSED'
  assert_contains "$OUT" view
  assert_eq 0 "$(ls "$T/elsewhere" | wc -l | tr -d ' ')" "nothing written through the link"
  rm -f "$STAGE/view"
  mkdir "$STAGE/view"
  chmod 700 "$STAGE/view"
  # logs is a file
  rm -rf "$STAGE/logs"
  put_file "$STAGE/logs" x
  run_root setup
  assert_rc 2
  assert_contains "$OUT" logs
  rm -f "$STAGE/logs"
  mkdir "$STAGE/logs"
  chmod 700 "$STAGE/logs"
  # control or session as a link
  ln -s "$T/elsewhere" "$STAGE/control"
  run_root setup
  assert_rc 2
  assert_contains "$OUT" control
  rm -f "$STAGE/control"
  ln -s "$T/elsewhere" "$STAGE/session"
  run_root setup
  assert_rc 2
  assert_contains "$OUT" session
  rm -f "$STAGE/session"
  # bin not root's
  chmod 777 "$STAGE/bin"
  run_root setup
  assert_rc 2
  assert_contains "$OUT" bin
  chmod 700 "$STAGE/bin"
  run_root setup
  assert_rc 0
}
reg T-22 setup_folders

# put <name> <file> [claimed bytes [claimed sha]]: run put with the file on stdin
_put() {
  _pn=$1
  _pf=$2
  RUN_IN=$_pf
  run_root put "$_pn" "${3:-$(size_of "$_pf")}" "${4:-$(sha_of "$_pf")}"
}
_assert_put_refused() { # case-name; no .new left, the old file as it was
  assert_rc 2 "$1"
  assert_contains "$OUT" '@@REFUSED' "$1"
  assert_eq "$_bin_before" "$(ls "$STAGE/bin" | tr '\n' ' ')" "$1: files in bin/"
  assert_eq "$_old_sum" "$(sha_of "$STAGE/bin/$_pname")" "$1: the old file"
}
test_T23() {
  good_phone
  _pname=asoft_session.sh
  _bin_before=$(ls "$STAGE/bin" | tr '\n' ' ')
  _old_sum=$(sha_of "$STAGE/bin/$_pname")
  # a good script
  printf '#!/system/bin/sh\necho new script\n' > "$TW/good.sh"
  _put "$_pname" "$TW/good.sh"
  assert_rc 0
  assert_eq "@@RESULT put $_pname $(size_of "$TW/good.sh") $(sha_of "$TW/good.sh")${EOL}@@OK put" "$OUT"
  assert_mode "$STAGE/bin/$_pname" 700
  assert_eq "$(sha_of "$TW/good.sh")" "$(sha_of "$STAGE/bin/$_pname")"
  assert_nofile "$STAGE/bin/$_pname.new"
  _old_sum=$(sha_of "$STAGE/bin/$_pname")
  _bin_before=$(ls "$STAGE/bin" | tr '\n' ' ')
  # the return script as well
  _put asoft_return.sh "$TW/good.sh"
  assert_rc 0
  assert_mode "$STAGE/bin/asoft_return.sh" 700
  # wrong hash
  printf '#!/system/bin/sh\necho other\n' > "$TW/other.sh"
  _put "$_pname" "$TW/other.sh" "" "$(sha_of "$TW/good.sh")"
  _assert_put_refused "wrong hash"
  assert_contains "$OUT" 'damaged or short'
  # short stdin
  _put "$_pname" "$TW/good.sh" "$(($(size_of "$TW/good.sh") + 5))" "$(sha_of "$TW/good.sh")"
  _assert_put_refused "short stdin"
  assert_contains "$OUT" 'damaged or short'
  # stdin longer than the claim: only the claimed bytes count, and then the hash differs
  _put "$_pname" "$TW/good.sh" 10 "$(sha_of "$TW/good.sh")"
  _assert_put_refused "long stdin"
  # a CR byte
  printf '#!/system/bin/sh\r\necho x\n' > "$TW/cr.sh"
  _put "$_pname" "$TW/cr.sh"
  _assert_put_refused "CR"
  printf '#!/system/bin/sh\necho x\r\n' > "$TW/cr2.sh"
  _put "$_pname" "$TW/cr2.sh"
  _assert_put_refused "CR at the end"
  # no shebang
  printf 'echo x\n' > "$TW/noshebang.sh"
  _put "$_pname" "$TW/noshebang.sh"
  _assert_put_refused "no shebang"
  printf '#!/bin/sh\necho x\n' > "$TW/binsh.sh"
  _put "$_pname" "$TW/binsh.sh"
  _assert_put_refused "other shebang"
  # no final LF
  printf '#!/system/bin/sh\necho x' > "$TW/nolf.sh"
  _put "$_pname" "$TW/nolf.sh"
  _assert_put_refused "no final LF"
  # an open session
  _ctl "$(cat "$T/proc/sys/kernel/random/boot_id")" running
  _put "$_pname" "$TW/good.sh"
  _assert_put_refused "open session"
  assert_contains "$OUT" session
  rm -rf "$STAGE/control"
  # bin not root's
  chmod 777 "$STAGE/bin"
  _put "$_pname" "$TW/good.sh"
  assert_rc 2
  assert_nofile "$STAGE/bin/$_pname.new"
  chmod 700 "$STAGE/bin"
  # an old .new from an earlier try does not matter and is replaced
  put_file "$STAGE/bin/$_pname.new" junk
  _put "$_pname" "$TW/good.sh"
  assert_rc 0
  assert_nofile "$STAGE/bin/$_pname.new"
}
reg T-23 put_script

test_T24() {
  good_phone
  _pname=boot.path
  CR=$(printf "\r")
  _bin_before=$(ls "$STAGE/bin" | tr '\n' ' ')
  _old_sum=$(sha_of "$STAGE/bin/$_pname")
  _apk=/data/app/~~abc==/com.asoft.ios.dev-xyz==/base.apk
  printf '%s\n' "$_apk" > "$TW/bp"
  _put "$_pname" "$TW/bp"
  assert_rc 0
  assert_mode "$STAGE/bin/$_pname" 600
  assert_eq "$_apk" "$(cat "$STAGE/bin/$_pname")"
  assert_eq "@@RESULT put boot.path $(size_of "$TW/bp") $(sha_of "$TW/bp")${EOL}@@OK put" "$OUT"
  # without the final LF too
  printf '%s' "$_apk" > "$TW/bp2"
  _put "$_pname" "$TW/bp2"
  assert_rc 0
  _old_sum=$(sha_of "$STAGE/bin/$_pname")
  _bin_before=$(ls "$STAGE/bin" | tr '\n' ' ')
  _try() { # case text
    printf '%s' "$2" > "$TW/bad"
    _put "$_pname" "$TW/bad"
    _assert_put_refused "$1"
  }
  _try "dotdot" "/data/app/~~a==/com.asoft.ios-b==/../base.apk
"
  _try "bad character" "/data/app/a b/com.asoft.ios-b==/base.apk
"
  _try "bad character 2" '/data/app/a;b/com.asoft.ios-b==/base.apk
'
  _try "not this app" "/data/app/~~a==/com.other.app-b==/base.apk
"
  _try "not an apk" "/data/app/~~a==/com.asoft.ios-b==/split.apk
"
  _try "not under data/app" "/system/app/com.asoft.ios/base.apk
"
  _try "relative" "data/app/~~a==/com.asoft.ios-b==/base.apk
"
  _try "two lines" "/data/app/~~a==/com.asoft.ios-b==/base.apk
/data/app/~~a==/com.asoft.ios-c==/base.apk
"
  _try "empty line first" "
/data/app/~~a==/com.asoft.ios-b==/base.apk
"
  _try "CR" "/data/app/~~a==/com.asoft.ios-b==/base.apk$CR"
  # 513 bytes (over the largest accepted shape): a usage error
  awk 'BEGIN { for (i = 0; i < 512; i++) printf "a"; printf "\n" }' > "$TW/big"
  _put "$_pname" "$TW/big"
  assert_rc 3
  # 300+ characters of path
  awk 'BEGIN { printf "/data/app/~~"; for (i = 0; i < 300; i++) printf "a"; printf "==/com.asoft.ios-b==/base.apk\n" }' > "$TW/long"
  _put "$_pname" "$TW/long"
  _assert_put_refused "long path"
}
reg T-24 put_boot_path
