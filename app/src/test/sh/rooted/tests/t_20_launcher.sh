# T-07 to T-13 and T-90: the launcher (scripts/asoft_launcher.sh.in) against a fake layout.
# The launcher's placeholders are filled with the fake root's paths (lib.sh: launcher_text, launch).

# probe script: what the launcher starts in these tests (prints its arguments and its standard input)
_make_probe() { # file [tag]
  cat > "$1" <<EOF
#!/system/bin/sh
echo "probe${2:-} args: \$*"
cat
EOF
}

# a stage as the launcher wants it, holding the probe as the root script; LAUNCH_ROOT is the app's copy
_probe_stage() { # [tag]
  _make_probe "$TW/probe.sh" "${1:-}"
  LAUNCH_ROOT=$TW/probe.sh
  ph_procs
  ph_stage_dirs
  cp "$TW/probe.sh" "$STAGE/bin/asoft_root.sh"
  chmod 700 "$STAGE/bin/asoft_root.sh"
}

test_T07() {
  ph_procs
  _make_probe "$TW/probe.sh"
  LAUNCH_ROOT=$TW/probe.sh
  snap before
  launch status
  assert_rc 0
  assert_eq "@@RESULT stage none${EOL}@@OK status" "$OUT"
  assert_snap_same before
  assert_nofile "$STAGE"
}
reg T-07 launcher_status_without_stage

test_T08() {
  _probe_stage
  for _v in "status" "setup" "put boot.path 61 $(printf '%064d' 0)" "preflight bin/xnuhost 1 full" \
    "start 100 1 bin/xnuhost 1 full 600" "return" "logs" "logfile session 0 1000"; do
    printf 'stdin of the launcher\n' > "$TW/in"
    RUN_IN=$TW/in
    # shellcheck disable=SC2086
    launch $_v
    assert_rc 0 "verb $_v"
    assert_contains "$OUT" "probe args: $_v" "verb $_v"
    assert_contains "$OUT" 'stdin of the launcher' "stdin passed through for $_v"
  done
}
reg T-08 launcher_runs_pinned_script

test_T09() {
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh        # the app's copy is another script than the staged one
  snap before
  launch start 100 1 bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" '@@REFUSED'
  assert_not_contains "$OUT" probe
  assert_snap_same before
  for _v in status; do :; done
  RUN_IN=$LAUNCH_ROOT
  launch setup
  assert_rc 0
  assert_contains "$OUT" 'probe2 args: setup'
  assert_mode "$STAGE/bin/asoft_root.sh" 700
  assert_eq "$(sha_of "$TW/other.sh")" "$(sha_of "$STAGE/bin/asoft_root.sh")"
  # a refused verb other than setup and status: also a plain "start" with the new script now works
  RUN_IN=/dev/null
  launch start 100 1 bin/xnuhost 1 full 600
  assert_contains "$OUT" 'probe2 args: start'
}
reg T-09 launcher_other_hash

test_T10() {
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  # stdin carries a script of the same length but other bytes
  sed 's/probe/prXbe/' "$TW/other.sh" > "$TW/wrong.sh"
  RUN_IN=$TW/wrong.sh
  _old=$(sha_of "$STAGE/bin/asoft_root.sh")
  launch setup
  assert_rc 2
  assert_contains "$OUT" 'came in damaged or short'
  assert_nofile "$STAGE/bin/asoft_root.sh.new"
  assert_eq "$_old" "$(sha_of "$STAGE/bin/asoft_root.sh")" "the old script is untouched"
  # short stdin
  head -c 10 "$TW/other.sh" > "$TW/short.sh"
  RUN_IN=$TW/short.sh
  launch setup
  assert_rc 2
  assert_contains "$OUT" 'came in damaged or short'
  assert_nofile "$STAGE/bin/asoft_root.sh.new"
}
reg T-10 launcher_stdin_hashes_wrong

test_T11() {
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  put_file "$STAGE/bin/keep.txt" "left alone"
  _oldsum=$(sha_of "$STAGE/bin/asoft_root.sh")
  chmod 777 "$STAGE/bin"
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 0
  assert_contains "$OUT" 'probe2 args: setup'
  _old=$(ls -d "$STAGE"/bin.old-* 2>/dev/null)
  [ -n "$_old" ] || fail "no bin.old-* folder"
  case $_old in *bin.old-[0-9]*-[0-9]*) ;; *) fail "bad name of the old bin: $_old" ;; esac
  assert_mode "$STAGE/bin" 700
  assert_file "$STAGE/bin/asoft_root.sh"
  assert_mode "$STAGE/bin/asoft_root.sh" 700
  # the old bin was only renamed: nothing written into it, nothing changed in it
  assert_file_eq "$_old/keep.txt" "left alone"
  assert_eq "$_oldsum" "$(sha_of "$_old/asoft_root.sh")" "the old script"
  assert_eq "asoft_root.sh${EOL}keep.txt" "$(ls "$_old")" "nothing added to the old bin"
}
reg T-11 launcher_bin_writable_renamed

# the launcher setup case that must be refused and write nothing; $1 = a case name
_t12_case() {
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  case $1 in
    link)
      mkdir -p "$T/elsewhere"
      rm -rf "$STAGE"
      ln -s "$T/elsewhere" "$STAGE"
      ;;
    mount1) ph_mountinfo "300 22 0:60 / $STAGE/view rw - tmpfs tmpfs rw" ;;
    mount2) ph_mountinfo; echo "300 22 0:60 / $STAGE rw - tmpfs tmpfs rw" >> "$T/proc/self/mountinfo" ;;
    unreadable1) rm -f "$T/proc/1/mountinfo" ;;
    unreadable2) rm -f "$T/proc/self/mountinfo" ;;
  esac
  snap "t12$1"
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 2 "case $1"
  assert_contains "$OUT" '@@REFUSED' "case $1"
  assert_snap_same "t12$1"
}
test_T12() {
  for _c in link mount1 mount2 unreadable1 unreadable2; do
    _t12_case "$_c"
  done
}
reg T-12 launcher_setup_refused

# the launcher with a stand-in function in front of its text (a test's stat, mkdir, ...)
_launch_with() { # function-text verb args...
  LAUNCH_PRE=$1
  shift
  launch "$@"
  LAUNCH_PRE=
}

# the stage's parent folder must be root's: group-writable, another owner (a stand-in stat), a link
_t12_parent() { # case
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  _pre=
  case $1 in
    groupw) chmod 770 "$T/data/adb" ;;
    other) _pre='stat() { case "$*" in *data/adb) echo "1234 drwx------" ;; *) command stat "$@" ;; esac; }' ;;
    link) mv "$T/data/adb" "$T/data/adb.real"; ln -s adb.real "$T/data/adb" ;;
  esac
  snap "t12p$1"
  RUN_IN=$TW/other.sh
  _launch_with "$_pre" setup
  assert_rc 2 "setup, parent: $1"
  assert_contains "$OUT" '@@REFUSED' "setup, parent: $1"
  assert_contains "$OUT" 'parent' "setup, parent: $1"
  assert_snap_same "t12p$1"
  # nothing of the stage runs either: not the script that is there, not a verb, not status
  _launch_with "$_pre" logs
  assert_rc 2 "logs, parent: $1"
  assert_not_contains "$OUT" probe
  _launch_with "$_pre" status
  assert_rc 2 "status, parent: $1"
  assert_not_contains "$OUT" probe
  assert_snap_same "t12p$1"
}
test_T12bgroupw() { _t12_parent groupw; }
test_T12bother() { _t12_parent other; }
test_T12blink() { _t12_parent link; }
reg T-12b-groupw launcher_parent_group_writable
reg T-12b-other launcher_parent_other_owner
reg T-12b-link launcher_parent_is_a_link

# no stage at all and a parent that is not root's: `setup` makes nothing and refuses, `status` still says "stage none"
_t12_nostage() { # case
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  rm -rf "$STAGE"
  _pre=
  case $1 in
    groupw) chmod 770 "$T/data/adb" ;;
    other) _pre='stat() { case "$*" in *data/adb) echo "1234 drwx------" ;; *) command stat "$@" ;; esac; }' ;;
  esac
  snap "t12n$1"
  RUN_IN=$TW/other.sh
  _launch_with "$_pre" setup
  assert_rc 2 "setup, no stage, parent: $1"
  assert_contains "$OUT" '@@REFUSED' "setup, no stage, parent: $1"
  assert_contains "$OUT" 'parent' "setup, no stage, parent: $1"
  assert_nofile "$STAGE" "setup made the stage in a parent that is not root's"
  assert_snap_same "t12n$1"
  _launch_with "$_pre" status
  assert_rc 0 "status, no stage, parent: $1"
  assert_eq "@@RESULT stage none${EOL}@@OK status" "$OUT" "status, no stage, parent: $1"
  assert_snap_same "t12n$1"
}
test_T12agroupw() { _t12_nostage groupw; }
test_T12aother() { _t12_nostage other; }
reg T-12a-groupw launcher_no_stage_parent_group_writable
reg T-12a-other launcher_no_stage_parent_other_owner

test_T12c() {
  # a stage that is a regular file: refused, untouched
  _probe_stage
  _make_probe "$TW/other.sh"
  LAUNCH_ROOT=$TW/other.sh
  rm -rf "$STAGE"
  printf 'not a folder\n' > "$STAGE"
  snap file
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 2
  assert_contains "$OUT" '@@REFUSED'
  assert_snap_same file
}
reg T-12c launcher_stage_is_a_file

test_T12d() {
  # bin a regular file: moved aside, its content unchanged, never written into
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  rm -rf "$STAGE/bin"
  printf 'plain file\n' > "$STAGE/bin"
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 0
  _old=$(ls -d "$STAGE"/bin.old-*)
  assert_file_eq "$_old" "plain file"
  assert_file "$STAGE/bin/asoft_root.sh"
  assert_dir "$STAGE/bin"
  # bin a link: the link is moved aside and what it points to is not touched
  rm -rf "$STAGE/bin" "$STAGE"/bin.old-*
  mkdir -p "$T/elsewhere"
  put_file "$T/elsewhere/keep" kept
  ln -s "$T/elsewhere" "$STAGE/bin"
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 0
  assert_eq keep "$(ls "$T/elsewhere")" "nothing written through the link"
  [ -L "$(ls -d "$STAGE"/bin.old-*)" ] || fail "the old link was not moved aside as it was"
  [ ! -L "$STAGE/bin" ] || fail "bin is still a link"
  assert_file "$STAGE/bin/asoft_root.sh"
}
reg T-12d launcher_bin_file_or_link_moved_aside

test_T12e() {
  # a mount point that only shares the stage's name as a prefix is no refusal
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  ph_mountinfo "300 22 0:60 / ${STAGE}2 rw - tmpfs tmpfs rw" "301 22 0:61 / ${STAGE}2/view rw - tmpfs tmpfs rw"
  RUN_IN=$TW/other.sh
  launch setup
  assert_rc 0
  assert_contains "$OUT" 'probe2 args: setup'
}
reg T-12e launcher_prefix_mount_is_no_refusal

test_T12f() {
  # status installs the script when the stage exists (R-3.4); a verb other than setup and status does not
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  RUN_IN=$TW/other.sh
  launch status
  assert_rc 0
  assert_contains "$OUT" 'probe2 args: status'
  assert_eq "$(sha_of "$TW/other.sh")" "$(sha_of "$STAGE/bin/asoft_root.sh")"
  assert_mode "$STAGE/bin/asoft_root.sh" 700
  _probe_stage
  LAUNCH_ROOT=$TW/other.sh
  RUN_IN=$TW/other.sh
  launch logs
  assert_rc 2
  assert_not_contains "$OUT" probe
  assert_ne "$(sha_of "$TW/other.sh")" "$(sha_of "$STAGE/bin/asoft_root.sh")" "logs installs nothing"
}
reg T-12f launcher_status_installs

test_T12g() {
  # the @@FAILED branches (exit 4): a stage that cannot be made, a bin that cannot be made
  _probe_stage
  _make_probe "$TW/other.sh" 2
  LAUNCH_ROOT=$TW/other.sh
  rm -rf "$STAGE"
  RUN_IN=$TW/other.sh
  _launch_with 'mkdir() { return 1; }' setup
  assert_rc 4
  assert_contains "$OUT" '@@FAILED'
  assert_contains "$OUT" 'stage'
  assert_nofile "$STAGE"
  _probe_stage
  rm -rf "$STAGE/bin"
  RUN_IN=$TW/other.sh
  _launch_with 'mkdir() { return 1; }' setup
  assert_rc 4
  assert_contains "$OUT" '@@FAILED'
  assert_contains "$OUT" 'bin'
  assert_nofile "$STAGE/bin"
  assert_eq 1 "$(printf '%s\n' "$OUT" | wc -l | tr -d ' ')" "one closing line"
}
reg T-12g launcher_failed_branches

test_T13() {
  _make_probe "$TW/probe.sh"
  LAUNCH_ROOT=$TW/probe.sh
  launcher_text status > /dev/null || fail "a plain verb must build"
  launcher_text put boot.path 61 abc123 > /dev/null || fail "plain arguments must build"
  launcher_text logfile xnuhost-123 0 1000 > /dev/null || fail "plain arguments must build"
  for _bad in 'a b' 'a;b' "a'b" 'a$b' '$(x)' '-x' '.a' '/abs' 'a|b' 'a`b' 'a"b' 'a&b' 'a>b' 'a\b' '' 'a
b'; do
    if launcher_text status "$_bad" > /dev/null 2>&1; then fail "the launcher text was built with the argument [$_bad]"; fi
  done
  _long=$(awk 'BEGIN { s = "a"; for (i = 0; i < 200; i++) s = s "a"; print s }')
  if launcher_text status "$_long" > /dev/null 2>&1; then fail "a 201-character argument was accepted"; fi
}
reg T-13 launcher_rejects_bad_arguments portable

test_T90() {
  _f=$SCRIPTS/asoft_launcher.sh.in
  assert_file "$_f"
  if tr -d '\r' < "$_f" | cmp -s - "$_f"; then :; else fail "CR in the launcher text"; fi
  assert_ne '#!' "$(head -c 2 "$_f")" "no #! line"
  _last=$(tail -c 1 "$_f" | od -An -tx1)
  _last=$(printf '%s' $_last)
  assert_eq 0a "$_last" "final LF"
  # every @NAME@ token is one of the eight, and each of the eight appears
  _found=$(grep -Eo '@[A-Za-z_][A-Za-z0-9_]*@' "$_f" | LC_ALL=C sort -u | tr '\n' ' ')
  assert_eq '@ARGS@ @BYTES@ @OWNER@ @PROC@ @SH@ @SHA256@ @STAGE@ @UID@ ' "$_found" "the placeholders"
  assert_eq 'umask 077' "$(head -n 1 "$_f")" "the launcher starts with umask 077"
}
reg T-90 launcher_delivery_form portable
