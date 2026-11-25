# T-100 to T-104: the port file (port.conf) in the root script and in the layer's reader (spec section 15).
# The reader runs in a throw-away script made of the layer block plus a snippet (pc_lay, lib_port.sh), in the shell
# under test, on the fake phone.

# _rep <char> <n>: n copies of the character
_rep() {
  awk -v c="$1" -v n="$2" 'BEGIN { for (i = 0; i < n; i++) printf "%s", c }'
}

# _pr_case <label> <expected status> <words the message must hold> <printf format of the file's text>:
# the reader on that text; after a refusal nothing of it is kept
_pr_case() {
  # shellcheck disable=SC2059
  printf "$4" > "$TW/pr.conf"
  pc_lay 'port_load "$1"; _rc=$?; printf "rc=%s err=[%s] has=%s\n" "$_rc" "$PORT_ERR" "$(port_has a.b && echo y || echo n)"' "$TW/pr.conf"
  assert_eq "rc=$2" "${OUT%% err=*}" "$1: status ($OUT)"
  case $3 in '') ;; *) assert_contains "$OUT" "err=[$3" "$1: message" ;; esac
  if [ "$2" != 0 ]; then assert_contains "$OUT" "has=n" "$1: nothing is kept"; fi
}

test_T100() {
  good_phone
  # the S25's golden file: every key reads back as written, the text is kept whole
  cat > "$TW/snip" <<'EOF'
port_load "$1"
echo "rc=$? err=[$PORT_ERR]"
echo "id=$(port_get port.id)"
echo "skin=$(port_get thermal.skin)"
echo "skin_hyst=$(port_get thermal.skin_hyst)"
echo "launcher=$(port_get back.launcher)"
echo "has_skin=$(port_has thermal.skin && echo y || echo n)"
echo "has_none=$(port_has thermal.nothing && echo y || echo n)"
echo "get_none=[$(port_get thermal.nothing)]"
echo "wd=$(port_list watchdog.devices | tr '\n' ' ')"
echo "composer=$(port_list back.composer | tr '\n' ' ')"
port_dump | cmp -s - "$1" && echo dump=same || echo dump=DIFFERENT
EOF
  pc_lay "$(cat "$TW/snip")" "$STAGE/bin/port.conf"
  assert_rc 0
  assert_contains "$OUT" "rc=0 err=[]"
  assert_contains "$OUT" "id=samsung/pa3q"
  assert_contains "$OUT" "skin=430,450,470,500,540"
  assert_contains "$OUT" "skin_hyst=20"
  assert_contains "$OUT" "launcher=com.sec.android.app.launcher"
  assert_contains "$OUT" "has_skin=y"
  assert_contains "$OUT" "has_none=n"
  assert_contains "$OUT" "get_none=[]"
  assert_contains "$OUT" "wd=/dev/watchdog /dev/softdog "
  assert_contains "$OUT" "composer=vendor.qti.hardware.display.composer vendor.hwcomposer-3 "
  assert_contains "$OUT" "dump=same"
  # an empty value is there and empty; a key is never another key's prefix; an empty list item is left out
  pc_file pr.conf 'a.one=' 'a.one_more=x' 'b.two=x1,,x2' 'c.three=Az09_./:@+,-'
  cat > "$TW/snip" <<'EOF'
port_load "$1"
echo "rc=$?"
echo "has_one=$(port_has a.one && echo y || echo n) [$(port_get a.one)]"
echo "has_on=$(port_has a.on && echo y || echo n)"
echo "more=$(port_get a.one_more)"
echo "list=$(port_list b.two | tr '\n' '+')"
echo "empty_list=[$(port_list a.one)]"
echo "chars=$(port_get c.three)"
EOF
  pc_lay "$(cat "$TW/snip")" "$TW/pr.conf"
  assert_contains "$OUT" "rc=0"
  assert_contains "$OUT" "has_one=y []"
  assert_contains "$OUT" "has_on=n"
  assert_contains "$OUT" "more=x"
  assert_contains "$OUT" "list=x1+x2+"
  assert_contains "$OUT" "empty_list=[]"
  assert_contains "$OUT" "chars=Az09_./:@+,-"
  # the limits are inclusive: 120 lines, a value of 600 characters, a line of 650, a file of 8192 bytes
  awk 'BEGIN { for (i = 1; i <= 120; i++) printf "t.k%d=v%d\n", i, i }' > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$? err=[$PORT_ERR] last=$(port_get t.k120)"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=0 err=[] last=v120"
  printf 'a.b=%s\n' "$(_rep x 600)" > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$?"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=0"
  _k49=t.$(_rep a 47)
  printf '%s=%s\n' "$_k49" "$(_rep x 600)" > "$TW/pr.conf"
  assert_eq 651 "$(size_of "$TW/pr.conf")" "a line of 650 characters and its LF"
  pc_lay 'port_load "$1"; echo "rc=$?"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=0"
  {
    _i=1
    while [ $_i -le 12 ]; do
      printf '%s%02d=%s\n' "t.$(_rep a 45)" $_i "$(_rep x 600)"
      _i=$((_i + 1))
    done
    printf 't.z=%s\n' "$(_rep y 375)"
  } > "$TW/pr.conf"
  assert_eq 8192 "$(size_of "$TW/pr.conf")" "a file of exactly 8192 bytes"
  pc_lay 'port_load "$1"; echo "rc=$? err=[$PORT_ERR]"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=0 err=[]"
  # a later good load replaces an earlier one; a refusal in between keeps nothing of either
  pc_file pr1.conf 'a.b=first'
  pc_file pr2.conf 'a.b=second'
  pc_file pr3.conf 'a.b=third' 'bad'
  pc_lay 'port_load "$1"; port_load "$2"; echo "now=$(port_get a.b)"; port_load "$3"; echo "rc=$? after=[$(port_get a.b)]"' "$TW/pr1.conf" "$TW/pr2.conf" "$TW/pr3.conf"
  assert_contains "$OUT" "now=second"
  assert_contains "$OUT" "rc=2 after=[]"
}
reg T-100 port_reader_accepts

test_T101() {
  good_phone
  # each rule of the file's syntax, by the line it names (rule 1 of the key contract)
  _pr_case no_equals 2 'line 2: not key=value' 'a.b=1\nx.y\n'
  _pr_case blank_line 2 'line 2: an empty line' 'a.b=1\n\nx.y=2\n'
  _pr_case blank_line_at_end 2 'line 2: an empty line' 'a.b=1\n\n'
  _pr_case comment 2 'line 1: not key=value' '# a comment\n'
  _pr_case comment_with_equals 2 'line 1: a character in the key' '#a=1\n'
  _pr_case space_after 2 'line 1: a character in the value' 'a.b= 1\n'
  _pr_case space_before 2 'line 1: a character in the key' 'a.b =1\n'
  _pr_case upper_key 2 'line 1: a character in the key' 'A.b=1\n'
  _pr_case dash_in_key 2 'line 1: a character in the key' 'a.b-c=1\n'
  _pr_case no_dot 2 'line 1: the key is not <table>.<name>' 'ab=1\n'
  _pr_case two_dots 2 'line 1: the key is not <table>.<name>' 'a.b.c=1\n'
  _pr_case dot_last 2 'line 1: the key is not <table>.<name>' 'a.=1\n'
  _pr_case dot_first 2 'line 1: ' '.b=1\n'
  _pr_case table_digit_first 2 'line 1: the key is not <table>.<name>' '1a.b=1\n'
  _pr_case name_digit_first 2 'line 1: the key is not <table>.<name>' 'a.1b=1\n'
  _pr_case empty_key 2 'line 1: ' '=1\n'
  _pr_case cr_at_the_end 2 'line 1: a character in the value' 'a.b=1\r\n'
  _pr_case cr_in_the_key 2 'line 2: a character in the key' 'a.b=1\nc\r.d=2\n'
  _pr_case nul_in_the_value 2 'line 1: a character in the value' 'a.b=x\000y\n'
  _pr_case nul_in_the_key 2 'line 2: a character in the key' 'a.b=1\nc\000.d=2\n'
  _pr_case twice 2 'line 3: the key a.b is there twice' 'a.b=1\nc.d=2\na.b=3\n'
  _pr_case twice_same_value 2 'line 2: the key a.b is there twice' 'a.b=1\na.b=1\n'
  _pr_case dots_in_value 2 'line 1: .. or // in the value' 'a.b=/x/../y\n'
  _pr_case slashes_in_value 2 'line 1: .. or // in the value' 'a.b=//x\n'
  _pr_case no_last_lf 2 'the last line does not end with a line feed' 'a.b=1'
  _pr_case empty_file 2 'the file is empty' ''
  _pr_case only_lf 2 'line 1: an empty line' '\n'
  _pr_case value_601 2 'line 1: the value is longer than 600' "a.b=$(_rep x 601)\\n"
  _pr_case line_651 2 'line 1: longer than 650 characters' "t.$(_rep a 48)=$(_rep x 600)\\n"
  # every character outside A-Z a-z 0-9 _ . / : @ + , - is refused in a value
  # (a space and a tab are written out; no line of the list is blank)
  for _c in ' ' "$(printf '\t')"; do
    printf '%s\n' "a.b=x${_c}y" > "$TW/pr.conf"
    pc_lay 'port_load "$1"; _rc=$?; printf "rc=%s err=[%s]\n" "$_rc" "$PORT_ERR"' "$TW/pr.conf"
    assert_contains "$OUT" "rc=2 err=[line 1: a character in the value" "the value character [$_c]"
  done
  while IFS= read -r _c; do
    printf '%s\n' "a.b=x${_c}y" > "$TW/pr.conf"
    pc_lay 'port_load "$1"; _rc=$?; printf "rc=%s err=[%s]\n" "$_rc" "$PORT_ERR"' "$TW/pr.conf"
    assert_contains "$OUT" "rc=2 err=[line 1: a character in the value" "the value character [$_c]"
  done <<'EOF'
"
'
$
`
;
|
&
*
?
\
<
>
(
)
#
!
=
%
{
}
[
]
~
^
EOF
  # the limits: 121 lines; a file of 8193 bytes
  awk 'BEGIN { for (i = 1; i <= 121; i++) printf "t.k%d=v%d\n", i, i }' > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$? err=[$PORT_ERR]"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=2 err=[line 121: more than 120 lines]"
  {
    _i=1
    while [ $_i -le 12 ]; do
      printf '%s%02d=%s\n' "t.$(_rep a 45)" $_i "$(_rep x 600)"
      _i=$((_i + 1))
    done
    printf 't.z=%s\n' "$(_rep y 376)"
  } > "$TW/pr.conf"
  assert_eq 8193 "$(size_of "$TW/pr.conf")" "a file of 8193 bytes"
  pc_lay 'port_load "$1"; echo "rc=$? err=[$PORT_ERR]"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=2 err=[the file is longer than 8192 bytes]"
  # a file much larger than the limit is refused without reading it all
  awk 'BEGIN { for (i = 1; i <= 20000; i++) printf "t.k%d=value%d\n", i, i }' > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$? err=[$PORT_ERR]"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=2 err=[the file is longer than 8192 bytes]"
  # not a regular file: status 1 (a missing file, a folder, a link, even to a good file)
  pc_file good.conf 'a.b=1'
  mkdir -p "$TW/adir"
  ln -s "$TW/good.conf" "$TW/link.conf"
  for _f in "$TW/none.conf" "$TW/adir" "$TW/link.conf"; do
    pc_lay 'port_load "$1"; echo "rc=$? has=$(port_has a.b && echo y || echo n)"' "$_f"
    assert_contains "$OUT" "rc=1 has=n" "not a regular file: $_f"
  done
  # nothing in the file is evaluated or run
  printf '%s\n' "a.b=\$(touch $TW/pwned)" > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$?"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=2"
  assert_nofile "$TW/pwned"
  printf '%s\n' 'a.b=`touch pwned`' > "$TW/pr.conf"
  pc_lay 'port_load "$1"; echo "rc=$?"' "$TW/pr.conf"
  assert_contains "$OUT" "rc=2"
  assert_nofile "$TW/pwned"
}
reg T-101 port_reader_refuses

# a good port file for the put verb, and the facts of the put tests
_pp_stage_before() {
  _pname=port.conf
  _bin_before=$(ls "$STAGE/bin" | tr '\n' ' ')
  _old_sum=$(sha_of "$STAGE/bin/$_pname")
}

test_T102() {
  good_phone
  _pp_stage_before
  # a good file goes in, 0600, and the old one is replaced
  pc_file new.conf 'port.format=1' 'port.id=acme/acme1' 'port.device=acme1' 'port.soc=AC100' 'clocks.cpu_limit_dir=/sys/devices/system/cpu/acme_limit' 'touch.wake_dir='
  _put port.conf "$TW/new.conf"
  assert_rc 0
  assert_eq "@@RESULT put port.conf $(size_of "$TW/new.conf") $(sha_of "$TW/new.conf")${EOL}@@OK put" "$OUT"
  assert_mode "$STAGE/bin/port.conf" 600
  assert_eq "$(sha_of "$TW/new.conf")" "$(sha_of "$STAGE/bin/port.conf")"
  assert_nofile "$STAGE/bin/port.conf.new"
  assert_eq "$_bin_before" "$(ls "$STAGE/bin" | tr '\n' ' ')" "no other file in bin/"
  # and the status names its checksum
  run_root status
  assert_out_line "@@RESULT script port.conf $(sha_of "$TW/new.conf")"
  # the golden file of the S25 goes in as it is
  _put port.conf "$TESTS/golden-s25.port.conf"
  assert_rc 0
  assert_eq "$(sha_of "$TESTS/golden-s25.port.conf")" "$(sha_of "$STAGE/bin/port.conf")"
  _pp_stage_before
  # the file as the stage had it stays when a put is refused, and nothing is left behind
  # wrong hash, short input, input longer than the claim
  _put port.conf "$TW/new.conf" "" "$(sha_of "$TESTS/golden-s25.port.conf")"
  _assert_put_refused "wrong hash"
  assert_contains "$OUT" 'damaged or short'
  _put port.conf "$TW/new.conf" "$(($(size_of "$TW/new.conf") + 5))" "$(sha_of "$TW/new.conf")"
  _assert_put_refused "short input"
  assert_contains "$OUT" 'damaged or short'
  _put port.conf "$TW/new.conf" 10 "$(sha_of "$TW/new.conf")"
  _assert_put_refused "long input"
  # the syntax of the whole file is checked before it can come in, and the refusal names the line
  pc_file bad.conf 'port.format=1' 'port.id=x/y' 'port.device = pa3q'
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "bad third line"
  assert_contains "$OUT" '@@REFUSED port.conf is refused: line 3: a character in the key'
  printf 'a.b=1\nc.d=2\na.b=3\n' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "twice"
  assert_contains "$OUT" 'line 3: the key a.b is there twice'
  printf 'a.b=1\r\nc.d=2\r\n' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "CR"
  assert_contains "$OUT" 'line 1:'
  printf 'a.b=1' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "no last line feed"
  assert_contains "$OUT" 'does not end with a line feed'
  printf 'a.b=x y\n' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "a space in the value"
  assert_contains "$OUT" 'line 1: a character in the value'
  printf 'a.b=x\000y\n' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "a NUL byte"
  awk 'BEGIN { for (i = 1; i <= 121; i++) printf "t.k%d=v\n", i }' > "$TW/bad.conf"
  _put port.conf "$TW/bad.conf"
  _assert_put_refused "121 lines"
  assert_contains "$OUT" 'line 121: more than 120 lines'
  # the size: 8192 bytes is the most; a file of 8193 bytes, an empty one and a claim of 0 are usage errors
  {
    _i=1
    while [ $_i -le 12 ]; do
      printf '%s%02d=%s\n' "t.$(_rep a 45)" $_i "$(_rep x 600)"
      _i=$((_i + 1))
    done
    printf 't.z=%s\n' "$(_rep y 375)"
  } > "$TW/max.conf"
  _put port.conf "$TW/max.conf"
  assert_rc 0 "8192 bytes"
  assert_eq "$(sha_of "$TW/max.conf")" "$(sha_of "$STAGE/bin/port.conf")"
  _put port.conf "$TESTS/golden-s25.port.conf"
  _pp_stage_before
  printf 't.z=%s\n' "$(_rep y 376)" >> "$TW/max.conf"
  _put port.conf "$TW/max.conf" 8193
  assert_rc 3 "8193 bytes"
  assert_match '^@@REFUSED usage: ' "$OUT"
  assert_eq "$_bin_before" "$(ls "$STAGE/bin" | tr '\n' ' ')"
  _put port.conf "$TW/new.conf" 0
  assert_rc 3 "a claim of 0 bytes"
  # an open session: the file is never replaced under it
  _ctl "$(cat "$T/proc/sys/kernel/random/boot_id")" running
  _put port.conf "$TW/new.conf"
  _assert_put_refused "open session"
  assert_contains "$OUT" session
  rm -rf "$STAGE/control"
  # bin/ not root's
  chmod 777 "$STAGE/bin"
  _put port.conf "$TW/new.conf"
  assert_rc 2
  assert_nofile "$STAGE/bin/port.conf.new"
  chmod 700 "$STAGE/bin"
  # an old .new from an earlier try does not matter
  put_file "$STAGE/bin/port.conf.new" junk
  _put port.conf "$TW/new.conf"
  assert_rc 0
  assert_nofile "$STAGE/bin/port.conf.new"
  # a name the verb does not know is a usage error as before
  _put other.conf "$TW/new.conf"
  assert_rc 3
}
reg T-102 put_port_conf

test_T103() {
  # the status verb: a fifth script row, the checksum when the file is root's, none when it is missing or not root's
  good_phone
  run_root status
  assert_rc 0
  assert_out_line "@@RESULT script port.conf $(sha_of "$STAGE/bin/port.conf")"
  assert_eq "script asoft_session.sh script asoft_return.sh script boot.path script app.path script port.conf " \
    "$(grep '^@@RESULT script ' "$OUTF" | awk '{ printf "%s %s ", $2, $3 }')" "the order of the script rows"
  chmod 660 "$STAGE/bin/port.conf"
  run_root status
  assert_out_line "@@RESULT script port.conf none"
  chmod 600 "$STAGE/bin/port.conf"
  rm -f "$STAGE/bin/port.conf"
  run_root status
  assert_out_line "@@RESULT script port.conf none"
  ln -s "$TESTS/golden-s25.port.conf" "$STAGE/bin/port.conf"
  run_root status
  assert_out_line "@@RESULT script port.conf none"
}
reg T-103 status_port_row

test_T119() {
  # the app's way in: the launcher passes the name and the file through to the root script
  good_phone
  rm -f "$STAGE/bin/port.conf"
  RUN_IN=$TESTS/golden-s25.port.conf
  launch put port.conf "$(size_of "$TESTS/golden-s25.port.conf")" "$(sha_of "$TESTS/golden-s25.port.conf")"
  assert_rc 0
  assert_contains "$OUT" "@@RESULT put port.conf "
  assert_contains "$OUT" "@@OK put"
  pc_golden_ok || fail "the staged file is not the golden file"
  assert_mode "$STAGE/bin/port.conf" 600
  # a bad file through the launcher is refused with the line number
  printf 'a.b=1\nbroken\n' > "$TW/bad.conf"
  RUN_IN=$TW/bad.conf
  launch put port.conf "$(size_of "$TW/bad.conf")" "$(sha_of "$TW/bad.conf")"
  assert_rc 2
  assert_contains "$OUT" "port.conf is refused: line 2: not key=value"
  pc_golden_ok || fail "the staged file changed"
}
reg T-119 put_port_conf_through_the_launcher
