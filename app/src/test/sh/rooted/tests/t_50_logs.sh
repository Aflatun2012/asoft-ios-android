# T-33 to T-35: the logs and logfile verbs.

# a log file with n numbered lines; make_lines comes from lib.sh
_mklog() { # path n [prefix]
  mkdir -p "$(dirname "$1")"
  make_lines "$1" "$2" "${3:-row }"
}

test_T33() {
  good_phone
  _mklog "$STAGE/session/xnuhost.log" 100 "engine "
  _mklog "$STAGE/start.log" 5 "start "
  _mklog "$STAGE/return.log" 5 "return "
  _mklog "$STAGE/control/display.log" 3 "display "
  _mklog "$STAGE/control/feeder.log" 3 "feeder "
  for _e in 1700000001 1700000002 1700000003 1700000004 1700000005 1700000006 1700000007; do
    _mklog "$STAGE/logs/xnuhost-$_e.log" 3 "old$_e "
  done
  # a short epoch is older than a long one
  _mklog "$STAGE/logs/xnuhost-99.log" 3 "old99 "
  put_file "$STAGE/logs/notalog.txt" x
  put_file "$STAGE/logs/xnuhost-abc.log" x
  run_root logs
  assert_rc 0
  check_answer
  _ids=$(grep '^@@RESULT log ' "$OUTF" | cut -d' ' -f3 | tr '\n' ' ')
  assert_eq "session start return display feeder xnuhost-1700000007 xnuhost-1700000006 xnuhost-1700000005 xnuhost-1700000004 xnuhost-1700000003 xnuhost-1700000002 xnuhost-1700000001 xnuhost-99 " "$_ids" "log ids in order"
  assert_eq '@@RESULT session none never' "$(sed -n 1p "$OUTF")" "first row"
  # size and mtime
  _row=$(grep '^@@RESULT log start ' "$OUTF")
  assert_eq "@@RESULT log start $(size_of "$STAGE/start.log") $(stat -c %Y "$STAGE/start.log")" "$_row"
  # at most 60 lines, the last 60
  assert_eq 60 "$(grep -c '^| session ' "$OUTF")"
  assert_eq '| session engine 100' "$(grep '^| session ' "$OUTF" | tail -n 1)"
  assert_eq '| session engine 41' "$(grep '^| session ' "$OUTF" | head -n 1)"
  assert_eq 5 "$(grep -c '^| start ' "$OUTF")"
  # every row of a log carries its id
  assert_eq 3 "$(grep -c '^| xnuhost-1700000007 ' "$OUTF")"
  _t33_extra
}
reg T-33 logs_order_limits_cleaning_links



_t33_extra() {
  # control characters, long lines, bytes, links (on the same phone, logs replaced)
  rm -rf "$STAGE/session" "$STAGE/logs" "$STAGE/control" "$STAGE/start.log" "$STAGE/return.log"
  mkdir -p "$STAGE/logs" "$STAGE/control"
  printf 'plain\ta\001b\rc\000d\n' > "$STAGE/start.log"
  awk 'BEGIN { for (i = 0; i < 500; i++) printf "w"; printf "\n" }' >> "$STAGE/start.log"
  # a big log: 16384 bytes at most are taken from the end
  awk 'BEGIN { for (i = 1; i <= 100; i++) { printf "L%03d ", i; for (j = 0; j < 295; j++) printf "x"; printf "\n" } }' > "$STAGE/return.log"
  # a link as a log and a log with two links are left out
  _mklog "$T/other.log" 3 "target "
  ln -s "$T/other.log" "$STAGE/control/display.log"
  _mklog "$STAGE/control/feeder.log" 3 "feeder "
  ln "$STAGE/control/feeder.log" "$T/feeder.hard"
  mkdir -p "$T/realdir"
  _mklog "$T/realdir/xnuhost.log" 3 "indir "
  rm -rf "$STAGE/session"
  ln -s "$T/realdir" "$STAGE/session"
  run_root logs
  assert_rc 0
  check_answer
  assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' display '
  assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' feeder '
  assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' session '
  assert_contains "$OUT" '| start plain'
  # tab stays; the others are removed or turned into ?
  grep '^| start plain' "$OUTF" > "$TW/plainrow"
  [ "$(od -An -c "$TW/plainrow" | tr -d ' \n')" != "" ] || fail "no row"
  assert_no_grep "$TW/plainrow" "$(printf '\001')"
  # NUL and CR are gone from the whole answer
  assert_eq 0 "$(tr -cd '\000' < "$OUTF" | od -An -c | tr -d ' \n' | wc -c | tr -d ' ')" "a NUL in the answer"
  assert_eq 0 "$(tr -cd '\r' < "$OUTF" | od -An -c | tr -d ' \n' | wc -c | tr -d ' ')" "a CR in the answer"
  # the long line is cut at 400 bytes
  _w=$(grep '^| start w' "$OUTF")
  assert_eq $((8 + 400)) ${#_w} "a row of the long line: '| start ' and 400 bytes"
  # the return log: at most 16384 bytes taken from the end, whole lines, at most 60 rows
  _n=$(grep -c '^| return ' "$OUTF")
  [ "$_n" -le 55 ] || fail "$_n rows from 16384 bytes"
  assert_match '^\| return L100 x+' "$(grep '^| return ' "$OUTF" | tail -n 1)"
  assert_match '^\| return L[0-9]{3} x+' "$(grep '^| return ' "$OUTF" | head -n 1)"
  # a last line longer than the 16384 bytes taken from the tail: one cut row instead of nothing (with and without LF)
  rm -f "$STAGE/return.log"
  awk 'BEGIN { print "first"; for (i = 0; i < 20000; i++) printf "z"; printf "\n" }' > "$STAGE/return.log"
  run_root logs
  check_answer
  assert_eq 1 "$(grep -c '^| return ' "$OUTF")" "one row for a log whose last line alone is 20000 bytes"
  assert_eq $((10 + 400)) "$(grep '^| return ' "$OUTF" | head -n 1 | wc -c | tr -d ' ')" "a cut row: '| return ', 400 bytes, LF"
  awk 'BEGIN { print "first"; for (i = 0; i < 20000; i++) printf "z" }' > "$STAGE/return.log"
  run_root logs
  check_answer
  assert_eq 1 "$(grep -c '^| return ' "$OUTF")" "the same without a final LF"
  # a long last line after short ones: the short ones before it that fit in the bytes stay
  awk 'BEGIN { for (i = 0; i < 2000; i++) printf "s%04d\n", i; for (i = 0; i < 20000; i++) printf "z"; print "" }' > "$STAGE/return.log"
  run_root logs
  check_answer
  assert_eq 1 "$(grep -c '^| return ' "$OUTF")" "the long last line fills the window"
}



# page backwards through a log with logfile; the rows are collected into $TW/paged
_page_all() { # id bytes
  _end=0
  true > "$TW/paged"
  _guard=0
  while :; do
    run_root logfile "$1" "$_end" "$2"
    assert_rc 0 "logfile $1 $_end $2"
    check_answer
    _chunk=$(grep '^@@RESULT chunk ' "$OUTF")
    set -- "$1" "$2" $_chunk
    _start=$7
    _cend=$8
    grep '^| ' "$OUTF" | sed 's/^| //' > "$TW/rows"
    cat "$TW/rows" "$TW/paged" > "$TW/paged.new"
    mv "$TW/paged.new" "$TW/paged"
    [ "$_start" = 0 ] && break
    [ "$_start" = "$_end" ] && fail "no progress at end=$_end"
    _end=$_start
    _guard=$((_guard + 1))
    [ $_guard -lt 5000 ] || fail "too many pages"
  done
}

test_T34() {
  good_phone
  _mklog "$STAGE/session/xnuhost.log" 3000 "a line of the guest log number "
  _page_all session 5000
  cmp -s "$TW/paged" "$STAGE/session/xnuhost.log" || fail "the pages do not add up to the file ($(wc -l < "$TW/paged") lines)"
  _page_all session 777
  cmp -s "$TW/paged" "$STAGE/session/xnuhost.log" || fail "pages of 777 bytes do not add up to the file"
  # end 0 is the end; an end above the size is the size
  _size=$(size_of "$STAGE/session/xnuhost.log")
  run_root logfile session 0 100
  _c0=$(grep '^@@RESULT chunk ' "$OUTF")
  assert_match "^@@RESULT chunk session $_size [0-9]+ $_size\$" "$_c0"
  run_root logfile session $((_size + 1000)) 100
  assert_eq "$_c0" "$(grep '^@@RESULT chunk ' "$OUTF")"
  run_root logfile session 99999999999999 100
  assert_eq "$_c0" "$(grep '^@@RESULT chunk ' "$OUTF")"
  # a file without a final LF keeps its last line
  printf 'aaa\nbbb\nccc' > "$STAGE/start.log"
  run_root logfile start 0 100
  assert_rc 0
  assert_eq "@@RESULT chunk start 11 0 11${EOL}| aaa${EOL}| bbb${EOL}| ccc${EOL}@@OK logfile" "$OUT"
  # a window that starts inside a line drops the partial first line
  printf 'aaaa\nbbbb\ncccc\n' > "$STAGE/start.log"
  run_root logfile start 0 7
  assert_eq "@@RESULT chunk start 15 10 15${EOL}| cccc${EOL}@@OK logfile" "$OUT"
  # a window that starts exactly at a line start keeps that line
  run_root logfile start 0 5
  assert_eq "@@RESULT chunk start 15 10 15${EOL}| cccc${EOL}@@OK logfile" "$OUT"
  run_root logfile start 0 6
  assert_eq "@@RESULT chunk start 15 10 15${EOL}| cccc${EOL}@@OK logfile" "$OUT"
  run_root logfile start 0 10
  assert_eq "@@RESULT chunk start 15 5 15${EOL}| bbbb${EOL}| cccc${EOL}@@OK logfile" "$OUT"
  # an end in the middle of a line moves back to the last line end
  run_root logfile start 7 100
  assert_eq "@@RESULT chunk start 15 0 5${EOL}| aaaa${EOL}@@OK logfile" "$OUT"
  run_root logfile start 10 100
  assert_eq "@@RESULT chunk start 15 0 10${EOL}| aaaa${EOL}| bbbb${EOL}@@OK logfile" "$OUT"
  run_root logfile start 4 100
  assert_eq "@@RESULT chunk start 15 0 0${EOL}@@OK logfile" "$OUT"
  # an empty log
  true > "$STAGE/start.log"
  run_root logfile start 0 100
  assert_eq "@@RESULT chunk start 0 0 0${EOL}@@OK logfile" "$OUT"
  # a long first line: no lines fit, no loop of the window
  awk 'BEGIN { for (i = 0; i < 20000; i++) printf "z"; printf "\nend\n" }' > "$STAGE/start.log"
  run_root logfile start 0 100
  assert_contains "$OUT" '| end'
  # a window with no whole line: its bytes are one cut row, start is the window's first byte
  awk 'BEGIN { for (i = 0; i < 20000; i++) printf "z"; printf "\n" }' > "$STAGE/start.log"
  run_root logfile start 0 100
  check_answer
  assert_eq "@@RESULT chunk start 20001 19901 20001" "$(sed -n 1p "$OUTF")"
  assert_eq "| $(awk 'BEGIN { for (i = 0; i < 99; i++) printf "z" }')" "$(sed -n 2p "$OUTF")" "the window's bytes without the LF"
  # paging backwards through it reaches offset 0 and never repeats an offset
  awk 'BEGIN { for (i = 0; i < 20000; i++) printf "z"; printf "\nend\n" }' > "$STAGE/start.log"
  _end=0
  _seen=" "
  _pages=0
  while :; do
    run_root logfile start "$_end" 100
    assert_rc 0
    check_answer
    set -- $(grep '^@@RESULT chunk ' "$OUTF")
    _start=$5
    case $_seen in *" $_start "*) fail "offset $_start came twice" ;; esac
    _seen="$_seen$_start "
    _pages=$((_pages + 1))
    [ "$_start" != 0 ] || break
    _end=$_start
    [ $_pages -lt 50 ] || fail "too many pages"
  done
  [ $_pages -ge 2 ] || fail "the long line was not paged ($_pages pages)"
  # the very long line alone, with a bigger window: a window with one whole line is a normal chunk
  run_root logfile start 0 30000
  assert_eq "@@RESULT chunk start 20005 0 20005" "$(sed -n 1p "$OUTF")"
  assert_eq 2 "$(grep -c '^| ' "$OUTF")"
  assert_eq 2003 "$(sed -n 2p "$OUTF" | wc -c | tr -d ' ')" "the long line is cut at 2000 bytes"
  assert_eq '| end' "$(sed -n 3p "$OUTF")"

  # control characters and long lines in rows
  printf 'a\001b\rc\n' > "$STAGE/start.log"
  awk 'BEGIN { for (i = 0; i < 2500; i++) printf "v"; printf "\n" }' >> "$STAGE/start.log"
  run_root logfile start 0 10000
  check_answer
  assert_eq "| a?b?c" "$(sed -n 2p "$OUTF")"
  assert_eq 2003 "$(sed -n 3p "$OUTF" | wc -c | tr -d ' ')" "a row is cut at 2000 bytes ('| ', 2000 bytes, LF)"
}
reg T-34 logfile_paging

test_T35() {
  good_phone
  # 5000 lines in about 1 MiB
  mkdir -p "$STAGE/session"
  awk 'BEGIN { for (i = 1; i <= 5000; i++) { printf "%05d ", i; for (j = 0; j < 203; j++) printf "k"; printf "\n" } }' > "$STAGE/session/xnuhost.log"
  _size=$(size_of "$STAGE/session/xnuhost.log")
  [ "$_size" -gt 1000000 ] || fail "fixture size $_size"
  run_root logfile session 0 1048576
  assert_rc 0
  check_answer
  assert_eq 4000 "$(grep -c '^| ' "$OUTF")"
  _c=$(grep '^@@RESULT chunk ' "$OUTF")
  set -- $_c
  _start=$5
  _end=$6
  assert_eq "$_size" "$_end"
  assert_eq "$_size" "$4"
  # start is the offset of the first returned line
  _first=$(tail -c +$((_start + 1)) "$STAGE/session/xnuhost.log" | head -n 1)
  assert_eq "| $_first" "$(grep '^| ' "$OUTF" | head -n 1)"
  assert_match '^\| 01001 ' "$(grep '^| ' "$OUTF" | head -n 1)"
  # a bad id and a missing file
  run_root logfile feeder 0 100
  assert_rc 2
  assert_contains "$OUT" 'no such log'
  run_root logfile xnuhost-123 0 100
  assert_rc 2
  assert_contains "$OUT" 'no such log'
  # a link and a file with two links are not logs
  ln -s "$STAGE/session/xnuhost.log" "$STAGE/start.log"
  run_root logfile start 0 100
  assert_rc 2
  ln "$STAGE/session/xnuhost.log" "$STAGE/return.log"
  run_root logfile return 0 100
  assert_rc 2
}
reg T-35 logfile_limits

# T-33b / T-34b (R-2.4): the guest writes session/, so every read of its log runs under timeout 2 and takes a bounded
# number of bytes (never cat), and a log that is a FIFO neither blocks a verb nor shows up. The fake timeout notes
# "<bound> <command>"; busybox ash runs its own timeout applet first, so there only the FIFO part is checked.
test_T33b() {
  good_phone
  _mklog "$STAGE/session/xnuhost.log" 100 "engine "
  _mklog "$STAGE/start.log" 5 "start "
  sess_fake_timeout
  run_root logs
  assert_rc 0
  check_answer
  assert_eq 60 "$(grep -c '^| session ' "$OUTF")"
  if [ "${SH##*/}" != ash ]; then
    assert_grep "$TD/timeout_calls" '^2 head$' "a small log is read with timeout 2 head -c"
    # a big log: its tail only
    rm -f "$TD/timeout_calls"
    awk 'BEGIN { for (i = 1; i <= 3000; i++) printf "line %05d of a big log\n", i }' > "$STAGE/session/xnuhost.log"
    run_root logs
    assert_rc 0
    assert_grep "$TD/timeout_calls" '^2 tail$' "a big log is read with timeout 2 tail -c"
    assert_eq '| session line 03000 of a big log' "$(grep '^| session ' "$OUTF" | tail -n 1)"
  fi
  # a log that is a FIFO: left out, and the verb answers at once
  rm -f "$STAGE/session/xnuhost.log" "$TD/timeout_calls"
  mkfifo "$STAGE/session/xnuhost.log"
  _timed_root logs
  assert_rc 0 "logs with a FIFO as the session log: $OUT"
  check_answer
  assert_not_contains "$(grep '^@@RESULT log ' "$OUTF")" ' session '
  assert_contains "$(grep '^@@RESULT log ' "$OUTF")" ' start '
}
reg T-33b logs_session_log_bounded_reads

test_T34b() {
  good_phone
  mkdir -p "$STAGE/session"
  awk 'BEGIN { for (i = 1; i <= 3000; i++) printf "line %05d of a log\n", i }' > "$STAGE/session/xnuhost.log"
  sess_fake_timeout
  run_root logfile session 0 4096
  assert_rc 0
  check_answer
  assert_eq '| line 03000 of a log' "$(grep '^| ' "$OUTF" | tail -n 1)"
  if [ "${SH##*/}" != ash ]; then
    assert_grep "$TD/timeout_calls" '^2 tail$' "logfile reads the session log with timeout 2 tail -c"
    # a window that ends before the file's end looks at the byte before it: bounded as well
    rm -f "$TD/timeout_calls"
    run_root logfile session 20000 4096
    assert_rc 0
    check_answer
    assert_no_grep "$TD/timeout_calls" '^[^2]'
  fi
  # a FIFO in place of the log: refused as no such log, at once
  rm -f "$STAGE/session/xnuhost.log"
  mkfifo "$STAGE/session/xnuhost.log"
  _timed_root logfile session 0 4096
  assert_rc 2 "logfile with a FIFO as the session log: $OUT"
  assert_contains "$OUT" "no such log"
  check_answer
}
reg T-34b logfile_session_log_bounded_reads
