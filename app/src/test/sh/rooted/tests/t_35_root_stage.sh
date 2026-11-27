# S-01 to S-05: the root script and the stage's safety (R-2.3, R-4.2, R-4.3.4, R-4.5): the stage's parent, the tools,
# links and special files in the stage, files that must not block a verb, the length of answer lines.

# _timed_root <args...>: run_root with a bound of 20 s (a verb that blocks on a FIFO is killed: RC 124)
_timed_root() {
  OUTF=$TW/run.out
  ERRF=$TW/run.err
  timeout 20 env ASOFT_TEST_ROOT="$T" ASOFT_TEST_SH="$SH" $RUN_ENV "$SH" "$STAGE/bin/asoft_root.sh" "$@" < "$RUN_IN" > "$OUTF" 2> "$ERRF"
  RC=$?
  OUT=$(cat "$OUTF")
  ERR=$(cat "$ERRF")
}

# every verb with arguments that pass the shape checks (put gets its script on standard input)
_all_verbs() {
  printf '%s\n' "status" "setup" "logs" "return" "logfile session 0 100" "preflight bin/xnuhost 1 full" \
    "start 100 1 bin/xnuhost 1 full 600" "put asoft_session.sh $_sz $_sum"
}

test_S01() {
  # the stage's parent must be root's: every verb refuses when it is not (and nothing changes)
  good_phone
  cp "$TESTS/stubs/stub_session.sh" "$TW/new_script.sh"
  _sz=$(size_of "$TW/new_script.sh")
  _sum=$(sha_of "$TW/new_script.sh")
  for _case in groupw otherw other link; do
    case $_case in
      groupw) chmod 770 "$T/data/adb" ;;
      otherw) chmod 702 "$T/data/adb" ;;
      other)
        # owned by another uid: a stand-in stat says so for the parent folder only
        _rs=$(command -v stat)
        write_fake stat <<EOS
#!/bin/sh
case "\$*" in *data/adb) echo "1234 drwx------" ;; *) exec $_rs "\$@" ;; esac
EOS
        ;;
      link) chmod 700 "$T/data/adb"; mv "$T/data/adb" "$T/data/adb.real"; ln -s adb.real "$T/data/adb" ;;
    esac
    snap "s01$_case"
    _all_verbs > "$TW/verbs"
    while read -r _v; do
      RUN_IN=$TW/new_script.sh
      # shellcheck disable=SC2086
      run_root $_v
      assert_rc 2 "$_case: $_v"
      check_answer
      assert_contains "$OUT" 'parent' "$_case: $_v"
    done < "$TW/verbs"
    assert_snap_same "s01$_case"
    assert_trace_empty
    case $_case in
      link) rm -f "$T/data/adb"; mv "$T/data/adb.real" "$T/data/adb" ;;
      other) rm -f "$T/bin/stat" ;;
      *) chmod 700 "$T/data/adb" ;;
    esac
  done
  # a parent that is root's: everything answers again
  run_root status
  assert_rc 0
}
reg S-01 root_stage_parent_must_be_roots

# a busybox that records its calls in $TD/bb.calls and runs the real awk for "awk" (what find_tools gives awk to)
_bb_awk_recorder() {
  cat > "$T/data/adb/ksu/bin/busybox" <<'EOS'
#!/bin/sh
printf '%s\n' "$*" >> "$ASOFT_TEST_ROOT/.asoft/bb.calls"
if [ "$1" = --list ]; then for a in sh mount unshare nsenter setsid awk grep sed; do echo "$a"; done; exit 0; fi
if [ "$1" = awk ]; then shift; exec awk "$@"; fi
exit 0
EOS
  chmod 755 "$T/data/adb/ksu/bin/busybox"
}

test_S02() {
  # R-4.3.4: with no awk at all every verb refuses first (exit 2, one closing line), usage errors of an
  # unknown verb stay usage errors; with only the busybox's awk the verbs work through it
  good_phone
  cp "$TESTS/stubs/stub_session.sh" "$TW/new_script.sh"
  _sz=$(size_of "$TW/new_script.sh")
  _sum=$(sha_of "$TW/new_script.sh")
  _bb_awk_recorder
  true > "$TD/no_awk"
  run_root status
  assert_rc 0 "the busybox's awk takes over"
  assert_out_line '@@OK status'
  assert_file "$TD/bb.calls"
  assert_grep "$TD/bb.calls" '^awk '
  rm -f "$TD/bb.calls"
  rm -f "$T/data/adb/ksu/bin/busybox"
  snap noawk
  _all_verbs > "$TW/verbs"
  while read -r _v; do
    RUN_IN=$TW/new_script.sh
    # shellcheck disable=SC2086
    run_root $_v
    assert_rc 2 "no awk: $_v"
    check_answer
    assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "no awk: one line for $_v"
    assert_match '^@@REFUSED .*awk' "$OUT" "no awk: $_v"
  done < "$TW/verbs"
  run_root bogus
  assert_rc 3
  assert_snap_same noawk
  assert_trace_empty
}
reg S-02 root_no_awk_is_refused

test_S02b() {
  # an awk that does nothing is no awk (R-1.5): the busybox lists the applet, its awk prints nothing
  good_phone
  cp "$TESTS/stubs/stub_session.sh" "$TW/new_script.sh"
  fx_dead_awk
  snap deadawk
  _all_verbs > "$TW/verbs"
  while read -r _v; do
    RUN_IN=$TW/new_script.sh
    # shellcheck disable=SC2086
    run_root $_v
    assert_rc 2 "dead awk: $_v"
    check_answer
    assert_match '^@@REFUSED .*awk' "$OUT" "dead awk: $_v"
  done < "$TW/verbs"
  assert_snap_same deadawk
  assert_trace_empty
}
reg S-02b root_dead_awk_is_refused

test_S03() {
  # R-4.5: links and special files in the stage are refused by setup and start (named), never written through
  good_phone
  printf 'victim\n' > "$T/victim"
  for _f in start.log return.log return.outcome return.cause start.log.new return.log.new return.outcome.new; do
    for _kind in link dangling fifo hard; do
      rm -f "$STAGE/$_f"
      case $_kind in
        link) ln -s "$T/victim" "$STAGE/$_f" ;;
        dangling) ln -s "$T/nowhere" "$STAGE/$_f" ;;
        fifo) mkfifo "$STAGE/$_f" ;;
        hard) ln "$T/victim" "$STAGE/$_f" ;;
      esac
      _timed_root setup
      assert_rc 2 "setup: $_f as $_kind"
      assert_contains "$OUT" "$_f" "setup names $_f ($_kind)"
      check_answer
      assert_file_eq "$T/victim" victim "the target of $_f ($_kind) is untouched"
      case $_f in
        start.log|return.log|start.log.new|return.log.new)
          _timed_root start 100 1 bin/xnuhost 1 full 600
          assert_rc 2 "start: $_f as $_kind"
          assert_contains "$OUT" "$_f"
          assert_file_eq "$T/victim" victim "the target of $_f ($_kind) is untouched by start"
          assert_trace_empty
          assert_nofile "$STAGE/control/state"
          ;;
      esac
      rm -f "$STAGE/$_f"
    done
  done
  _timed_root setup
  assert_rc 0 "without those files setup is fine"
  # return: a bad return.log is not followed and does not stop the way back
  mkdir -p "$STAGE/control"
  cat "$T/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot"
  printf 'running\n' > "$STAGE/control/state"
  ln -s "$T/victim" "$STAGE/return.log"
  _timed_root return
  assert_rc 0
  assert_eq "@@RESULT return started${EOL}@@OK return started" "$OUT"
  assert_trace_count '^SPAWN return ' 1
  assert_file_eq "$T/victim" victim
  rm -f "$STAGE/return.log"
  # put: an old .new in any form is removed first and never written through
  for _kind in link fifo; do
    rm -f "$STAGE/bin/asoft_session.sh.new"
    case $_kind in
      link) ln -s "$T/victim" "$STAGE/bin/asoft_session.sh.new" ;;
      fifo) mkfifo "$STAGE/bin/asoft_session.sh.new" ;;
    esac
    printf '#!/system/bin/sh\necho x\n' > "$TW/good.sh"
    rm -rf "$STAGE/control"
    RUN_IN=$TW/good.sh
    _timed_root put asoft_session.sh "$(size_of "$TW/good.sh")" "$(sha_of "$TW/good.sh")"
    assert_rc 0 "put with an old .new ($_kind)"
    assert_file_eq "$T/victim" victim
    assert_nofile "$STAGE/bin/asoft_session.sh.new"
  done
}
reg S-03 root_stage_files_links_and_special_files

# one fake phone per FIFO case: <what> names the control or stage file that is a FIFO
_fifo_case() { # file-relative-to-stage
  new_phone_fresh
  _boot=$(cat "$T/proc/sys/kernel/random/boot_id")
  mkdir -p "$STAGE/control" "$STAGE/session"
  printf '%s\n' "$_boot" > "$STAGE/control/boot"
  printf 'running\n' > "$STAGE/control/state"
  printf '4242\n' > "$STAGE/control/xnuhost.pid"
  printf 'mnt:[4026539999]\n' > "$STAGE/control/mntns"
  printf 'inplace 1 x\n' > "$STAGE/return.outcome"
  printf 'a log line\n' > "$STAGE/start.log"
  printf 'a log line\n' > "$STAGE/session/xnuhost.log"
  rm -f "$STAGE/$1"
  mkfifo "$STAGE/$1"
  printf '#!/system/bin/sh\necho x\n' > "$TW/good.sh"
  for _v in status logs return "logfile start 0 100" "logfile session 0 100" "put asoft_session.sh $(size_of "$TW/good.sh") $(sha_of "$TW/good.sh")"; do
    RUN_IN=$TW/good.sh
    # shellcheck disable=SC2086
    _timed_root $_v
    [ "$RC" != 124 ] || fail "verb $_v blocked on the FIFO $1"
    check_answer
  done
  # the rows that depended on the FIFO read as absent
  _timed_root status
  case $1 in
    control/boot|control/state) assert_out_line "@@RESULT session none never" ;;
    return.outcome) assert_out_line "@@RESULT outcome none" ;;
  esac
  _timed_root logs
  case $1 in
    start.log) assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' start ' ;;
    session/xnuhost.log) assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' session ' ;;
  esac
}
# new_phone_fresh: an empty fake phone with the good phone's content (every FIFO case starts clean)
new_phone_fresh() {
  rm -rf "$T"
  mkdir -p "$T"
  new_phone
  good_phone
}
test_S04() {
  for _w in control/boot control/state control/xnuhost.pid control/mntns return.outcome start.log session/xnuhost.log; do
    _fifo_case "$_w"
  done
}
reg S-04 root_fifo_never_blocks

test_S05() {
  # R-4.2: @@STEP, @@RESULT and the closing line carry at most 500 bytes of text after the tag
  use_stub_session
  good_phone
  _long=$(awk 'BEGIN { for (i = 0; i < 700; i++) printf "x" }')
  printf 'refuse %s\n' "$_long" > "$TD/stub_preflight"
  run_root preflight bin/xnuhost 1 full
  assert_rc 2
  assert_eq $((10 + 500)) ${#OUT} "@@REFUSED and 500 bytes"
  check_answer
  printf 'failed %s\n' "$_long" > "$TD/stub_preflight"
  run_root preflight bin/xnuhost 1 full
  assert_rc 4
  assert_eq $((9 + 500)) ${#OUT} "@@FAILED and 500 bytes"
  printf 'long\n' > "$TD/stub_preflight"
  run_root preflight bin/xnuhost 1 full
  assert_rc 0
  check_answer
  assert_eq 508 "$(sed -n 1p "$OUTF" | wc -c | tr -d ' ')" "the @@STEP line: 7 + 500 + LF"
  assert_eq 510 "$(sed -n 2p "$OUTF" | wc -c | tr -d ' ')" "the @@RESULT line: 9 + 500 + LF"
  assert_eq 506 "$(sed -n 3p "$OUTF" | wc -c | tr -d ' ')" "the @@OK line: 5 + 500 + LF"
}
reg S-05 root_answer_lines_are_cut

# R-4.3.2: the answer of the second run of the root script (the re-entry through the busybox's nsenter, which only a
# phone does) is passed on with the exit code its closing line stands for; no closing line is the re-entry's failure.
# The function's text is taken out of the script and run by itself.
test_S06() {
  awk '/^reentered_answer\(\) \{$/ { f = 1 } f { print } f && /^}$/ { exit }' "$SCRIPTS/asoft_root.sh" > "$TW/fn.sh"
  [ -s "$TW/fn.sh" ] || fail "reentered_answer is not in the root script"
  {
    printf '#!/system/bin/sh\n'
    printf 'fail() { printf "@@FAILED %%.500s\n" "$1"; exit 4; }\n'
    cat "$TW/fn.sh"
    printf 'reentered_answer "$1"\n'
  } > "$TW/ra.sh"
  _ra_case() { # expected-rc text what
    OUT=$("$SH" "$TW/ra.sh" "$2")
    RC=$?
    assert_rc "$1" "$3"
  }
  _ra_case 0 "@@STEP going${EOL}@@RESULT done 1${EOL}@@OK status" "an @@OK answer"
  assert_eq "@@STEP going${EOL}@@RESULT done 1${EOL}@@OK status" "$OUT" "the answer is passed on whole"
  _ra_case 3 "@@REFUSED usage: status" "a usage refusal"
  assert_eq "@@REFUSED usage: status" "$OUT"
  _ra_case 2 "@@STEP x${EOL}@@REFUSED not now" "a refusal"
  _ra_case 4 "@@FAILED it broke" "a failure"
  assert_eq "@@FAILED it broke" "$OUT"
  _ra_case 4 "" "an empty answer"
  assert_eq "@@FAILED could not enter init's mount namespace" "$OUT"
  _ra_case 4 "some text${EOL}with no closing line" "text with no closing line"
  assert_eq "@@FAILED could not enter init's mount namespace" "$OUT" "the text of the second run is not passed on"
}
reg S-06 root_reentered_answer portable
