# T-69: the USB watcher. USB debugging is on; repairs are off unless the baseline says repair=1. Every loop is bounded
# by a hook that creates usb-watch.off.

UDEV=a600000.dwc3

# hp_usb_phone [repair]: the baseline of a phone with adb on, and the live USB state matching it
hp_usb_phone() {
  hp_phone
  {
    printf 'adb=1\nconfig=mtp,adb\nstate=mtp,adb\npersist=mtp,adb\ncontroller=%s\nudc=%s\n' "$UDEV" "$UDEV"
    printf 'adbd=running\nconfigfs=1\nrepair=%s\n' "${1:-0}"
  } > "$STAGE/control/base/usb"
  set_prop sys.usb.config mtp,adb
  set_prop sys.usb.state mtp,adb
  set_prop init.svc.adbd running
  set_prop sys.usb.ffs.ready 1
  put_file "$T/config/usb_gadget/g1/UDC" "$UDEV"
  put_file "$T/sys/class/udc/$UDEV/state" configured
  put_file "$T/sys/class/power_supply/usb/online" 0
}

# hp_usb <seconds>: run the watcher until usb-watch.off appears after that much virtual time
hp_usb() {
  hp_mark_after "$1" usb-watch.off
  hp_limit 1000
  run_helper --usb-watch
}

# usb_udc_write <n>: the number of writes of the controller name into the gadget's UDC file
usb_udc_writes() {
  trace_count "^WRITE /config/usb_gadget/g1/UDC $UDEV\$"
}

test_T69() {
  # nothing wrong: nothing is done, the gadget line is logged once, the watcher says what it watches
  hp_usb_phone 1
  hp_usb 30
  assert_rc 0
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/usb-watch.pid")"
  assert_contains "$OUT" "usb: watching every 3 s"
  assert_contains "$OUT" "repairs on"
  assert_eq 1 "$(printf '%s\n' "$OUT" | grep -c 'usb: sys.usb.state=mtp,adb sys.usb.config=mtp,adb udc=a600000.dwc3/configured bound=.a600000.dwc3. adbd=running ffs.ready=1 cable=0')"
  assert_no_trace '^PROP'
  assert_no_trace '^WRITE'
  assert_trace_count '^SLEEP 3$' 10
  # a change shows as a new gadget line
  hp_usb_phone 1
  hook_nap_after 10 "printf '%s\\n' 1 > \"\$ASOFT_TEST_ROOT/.asoft/prop/sys.usb.ffs.ready\"; printf '%s\\n' 'mtp,adb,x' > \"\$ASOFT_TEST_ROOT/.asoft/prop/sys.usb.state\""
  hp_usb 20
  assert_eq 2 "$(printf '%s\n' "$OUT" | grep -c 'usb: sys.usb.state=')"
  assert_contains "$OUT" "usb: sys.usb.state=mtp,adb,x "
}
reg T-69 usb_watch_logging

test_T69a() {
  # repairs off: every fault is only logged, nothing is written; the text says where the marker is
  hp_usb_phone 0
  set_prop init.svc.adbd stopped
  set_prop sys.usb.config none
  : > "$T/config/usb_gadget/g1/UDC"
  put_file "$T/sys/class/power_supply/usb/online" 1
  put_file "$T/sys/class/udc/$UDEV/state" 'not attached'
  hp_usb 45
  assert_rc 0
  assert_contains "$OUT" "repairs off"
  assert_contains "$OUT" "repairs are off"
  assert_contains "$OUT" "usb-repair"
  assert_no_trace '^PROP'
  assert_no_trace '^WRITE'
  assert_no_trace '^SIGNAL'
  # one logged line per repair mark, 7 passes (21 s) apart: passes 0, 7 and 14 of the 15 in 45 s
  assert_eq 3 "$(printf '%s\n' "$OUT" | grep -c 'repairs are off')"
  # the same faults, repairs on, through the marker file of the stage
  hp_usb_phone 1
  set_prop init.svc.adbd stopped
  hp_usb 3
  assert_trace_count '^PROP ctl.start adbd$' 1
}
reg T-69a usb_watch_repairs_off

test_T69b() {
  # (a) adbd is not running: ctl.start adbd, then again after 7 passes (21 s) while it stays down
  hp_usb_phone 1
  set_prop init.svc.adbd stopped
  hp_usb 45
  assert_rc 0
  assert_trace_count '^PROP ctl.start adbd$' 3
  _ms=$(awk '/ PROP ctl.start adbd$/ { print $2 }' "$TD/trace" | tr '\n' ' ')
  _a=${_ms%% *}
  _r=${_ms#* }
  _b=${_r%% *}
  assert_eq 21000 "$((_b - _a))" "the repairs are 7 passes apart"
  # (b) adb is not in sys.usb.config: the recorded configuration comes back, once
  hp_usb_phone 1
  set_prop sys.usb.config mtp
  hp_usb 45
  assert_trace_count '^PROP sys.usb.config mtp,adb$' 1
  assert_no_trace '^PROP ctl.start'
  # the configuration to keep: persist when config has no adb, else adb
  hp_usb_phone 1
  printf 'adb=1\nconfig=mtp\nstate=mtp\npersist=ptp,adb\ncontroller=%s\nudc=%s\nadbd=running\nconfigfs=1\nrepair=1\n' "$UDEV" "$UDEV" > "$STAGE/control/base/usb"
  set_prop sys.usb.config none
  hp_usb 3
  assert_trace_count '^PROP sys.usb.config ptp,adb$' 1
  hp_usb_phone 1
  printf 'adb=1\nconfig=mtp\nstate=mtp\npersist=mtp\ncontroller=%s\nudc=%s\nadbd=running\nconfigfs=1\nrepair=1\n' "$UDEV" "$UDEV" > "$STAGE/control/base/usb"
  set_prop sys.usb.config none
  hp_usb 3
  assert_trace_count '^PROP sys.usb.config adb$' 1
  # (c) the gadget lost its controller: its name is written back; not when it was unbound at the baseline
  hp_usb_phone 1
  : > "$T/config/usb_gadget/g1/UDC"
  hp_usb 45
  assert_eq 3 "$(usb_udc_writes)"
  hp_usb_phone 1
  printf 'adb=1\nconfig=mtp,adb\nstate=mtp,adb\npersist=mtp,adb\ncontroller=%s\nudc=none\nadbd=running\nconfigfs=1\nrepair=1\n' "$UDEV" > "$STAGE/control/base/usb"
  : > "$T/config/usb_gadget/g1/UDC"
  hp_usb 45
  assert_eq 0 "$(usb_udc_writes)"
  # a refused UDC write is logged
  hp_usb_phone 1
  : > "$T/config/usb_gadget/g1/UDC"
  printf '/config/usb_gadget/g1/UDC\n' > "$TD/write_fail"
  hp_usb 3
  assert_contains "$OUT" "into the UDC file was refused"
  # an unknown controller: nothing to write
  hp_usb_phone 1
  printf 'adb=1\nconfig=mtp,adb\nstate=mtp,adb\npersist=mtp,adb\ncontroller=\nudc=x\nadbd=running\nconfigfs=1\nrepair=1\n' > "$STAGE/control/base/usb"
  : > "$T/config/usb_gadget/g1/UDC"
  hp_usb 30
  assert_no_trace '^WRITE'
  # the first matching branch only: adbd down wins over the lost controller
  hp_usb_phone 1
  set_prop init.svc.adbd stopped
  : > "$T/config/usb_gadget/g1/UDC"
  hp_usb 3
  assert_trace_count '^PROP ctl.start adbd$' 1
  assert_eq 0 "$(usb_udc_writes)"
}
reg T-69b usb_watch_repairs_a_b_c

# usb_replugs: the number of times the configuration was taken away
usb_replugs() {
  trace_count '^PROP sys.usb.config none$'
}

test_T69c() {
  # (d) the cable is in and the gadget does not attach: after 15 s, twice per plug-in, 21 s apart
  hp_usb_phone 1
  put_file "$T/sys/class/power_supply/usb/online" 1
  put_file "$T/sys/class/udc/$UDEV/state" 'not attached'
  hp_usb 90
  assert_rc 0
  assert_eq 2 "$(usb_replugs)" "two tries per plug-in"
  assert_trace_order '^PROP sys.usb.config none$' '^SLEEP 1$' '^PROP sys.usb.config mtp,adb$' '^SLEEP 2$'
  _start=$(awk 'NR == 1 { print $2 }' "$TD/trace")
  _ms=$(awk '/ PROP sys.usb.config none$/ { print $2 }' "$TD/trace" | tr '\n' ' ')
  _a=${_ms%% *}
  _r=${_ms#* }
  _b=${_r%% *}
  [ "$((_a - _start))" -ge 15000 ] || fail "the first try came after $((_a - _start)) ms, before 15 s"
  [ "$((_b - _a))" -ge 21000 ] || fail "the second try came $((_b - _a)) ms after the first, before 21 s"
  # the other states that count, and one that does not
  for _s in attached powered; do
    hp_usb_phone 1
    put_file "$T/sys/class/power_supply/usb/online" 1
    put_file "$T/sys/class/udc/$UDEV/state" "$_s"
    hp_usb 20
    assert_eq 1 "$(usb_replugs)" "state $_s"
  done
  for _s in configured 'not attached x' ''; do
    hp_usb_phone 1
    put_file "$T/sys/class/power_supply/usb/online" 1
    put_file "$T/sys/class/udc/$UDEV/state" "$_s"
    hp_usb 60
    assert_eq 0 "$(usb_replugs)" "state '$_s'"
  done
  # no cable: no try
  hp_usb_phone 1
  put_file "$T/sys/class/udc/$UDEV/state" 'not attached'
  hp_usb 60
  assert_eq 0 "$(usb_replugs)"
  # a new plug-in gives two more tries
  hp_usb_phone 1
  put_file "$T/sys/class/power_supply/usb/online" 1
  put_file "$T/sys/class/udc/$UDEV/state" 'not attached'
  hook_nap_after 45 "printf '%s\\n' 0 > \"\$ASOFT_TEST_ROOT/sys/class/power_supply/usb/online\""
  hook_nap_after 51 "printf '%s\\n' 1 > \"\$ASOFT_TEST_ROOT/sys/class/power_supply/usb/online\""
  hp_usb 130
  assert_eq 4 "$(usb_replugs)" "two tries per plug-in, two plug-ins"
  # the replug puts the controller back when the gadget ends up unbound
  hp_usb_phone 1
  put_file "$T/sys/class/power_supply/usb/online" 1
  put_file "$T/sys/class/udc/$UDEV/state" 'not attached'
  hook_act_on '*PROP\ sys.usb.config\ none' ": > \"\$ASOFT_TEST_ROOT/config/usb_gadget/g1/UDC\""
  hp_usb 20
  assert_eq 1 "$(usb_replugs)"
  assert_trace_order '^PROP sys.usb.config none$' '^PROP sys.usb.config mtp,adb$' "^WRITE /config/usb_gadget/g1/UDC $UDEV\$"
}
reg T-69c usb_watch_repair_d

test_T69d() {
  # ends at the mark and on the session's last words
  hp_usb_phone 1
  hp_usb 9
  assert_rc 0
  assert_trace_count '^SLEEP 3$' 3
  for _w in returning returned failed; do
    hp_usb_phone 1
    hp_state_after 4 "$_w"
    hp_usb 600
    assert_rc 0
    assert_contains "$OUT" "state is '$_w'"
    assert_trace_count '^SLEEP 3$' 2
  done
  # a mark that is there from the start: not a single pass
  hp_usb_phone 1
  true > "$STAGE/control/usb-watch.off"
  hp_limit 100
  run_helper --usb-watch
  assert_rc 0
  assert_trace_count '^SLEEP' 0
  # no baseline, or adb off in it: nothing to watch
  hp_usb_phone 1
  rm -f "$STAGE/control/base/usb"
  run_helper --usb-watch
  assert_rc 0
  assert_contains "$OUT" "nothing to watch"
  assert_trace_count '^SLEEP' 0
  hp_usb_phone 1
  sed 's/^adb=1/adb=0/' "$STAGE/control/base/usb" > "$TW/u"
  cat "$TW/u" > "$STAGE/control/base/usb"
  run_helper --usb-watch
  assert_rc 0
  assert_contains "$OUT" "nothing to watch"
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/usb-watch.pid")"
  assert_trace_count '^SLEEP' 0
}
reg T-69d usb_watch_ends
