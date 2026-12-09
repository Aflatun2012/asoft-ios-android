#!/bin/sh
# t_return_e_zygote.sh: T-126 and T-127, the phone's zygote restart triggers at a return in place (R-7.25a): the
# actions of every `on property:init.svc.zygote=restarting` of the phone's init files are done before zygote starts,
# as init does them when zygote restarts; what the return does itself, other commands and triggers with more
# conditions are left out and named.

# _zt_rc <path> <lines...>: an init file of the phone, one argument a line
_zt_rc() {
  _zf=$T$1
  shift
  mkdir -p "${_zf%/*}"
  printf '%s\n' "$@" > "$_zf"
}

# _zt_running <names...>: the services ran at the switch (base/props)
_zt_running() {
  for _zn in "$@"; do
    printf '[init.svc.%s]: [running]\n' "$_zn" >> "$STAGE/control/base/props"
  done
}

# _zt_s25: the triggers of the S25 Ultra's One UI (2026-12-09), each in its own file as there
_zt_s25() {
  _zt_rc /vendor/etc/init/hyper-default-sec.rc \
    'service vendor.samsung.hardware.hyper-default /vendor/bin/hw/vendor.samsung.hardware.hyper-service' \
    '    class hal' \
    '    user system' \
    '    onrestart restart vendor.acme.onrestart' \
    '' \
    'on property:init.svc.zygote=restarting' \
    '    restart vendor.samsung.hardware.hyper-default'
  # this one with CR LF line ends
  printf 'on property:init.svc.zygote=restarting\r\n\trestart vendor.samsung.power-default\r\n' > "$T/vendor/etc/init/power-default-sec.rc"
  _zt_rc /vendor/etc/init/vendor.samsung.hardware.thermal-default.rc \
    '# the thermal HAL' \
    'on property:init.svc.zygote=restarting' \
    '    restart   vendor.samsung.hardware.thermal-default' \
    '' \
    'on boot' \
    '    restart vendor.acme.onboot'
  _zt_rc /system/etc/init/perfsdkserver.rc 'on property:init.svc.zygote=restarting' '    restart perfsdkserver'
  _zt_rc /vendor/etc/init/emservice.rc 'on property:init.svc.zygote=restarting' '    restart emservice'
  _zt_rc /vendor/etc/init/vendor.samsung.hardware.tlc.payment-service.rc \
    'on property:init.svc.zygote=restarting' '    stop vendor.samsung.hardware.tlc.payment-default'
  _zt_rc /system/etc/init/bootchecker.rc 'on property:init.svc.zygote=restarting' \
    '    write /dev/freezer/olaf/freezer.state THAWED' \
    '    write /dev/freezer/frozen/freezer.state THAWED'
  mkdir -p "$T/dev/freezer/olaf"
  printf 'FROZEN\n' > "$T/dev/freezer/olaf/freezer.state"
  _zt_running vendor.samsung.hardware.hyper-default vendor.samsung.power-default vendor.samsung.hardware.thermal-default \
    perfsdkserver emservice vendor.samsung.hardware.tlc.payment-default vendor.acme.onrestart vendor.acme.onboot
}

test_T126() {
  # the S25's triggers: five restarts, one stop and the write whose file is there, before zygote starts
  ret_session
  _zt_s25
  ret_run app
  assert_inplace
  for _zn in vendor.samsung.hardware.hyper-default vendor.samsung.power-default vendor.samsung.hardware.thermal-default \
    perfsdkserver emservice; do
    assert_trace_count "^PROP ctl.restart $_zn\$" 1
    assert_trace_order '^PROP ctl.restart media.tuner$' "^PROP ctl.restart $_zn\$" '^PROP ctl.restart netd$'
  done
  assert_trace_count '^PROP ctl.stop vendor.samsung.hardware.tlc.payment-default$' 1
  assert_trace_count '^WRITE /dev/freezer/olaf/freezer.state THAWED$' 1
  assert_trace_order '^PROP ctl.restart media.tuner$' '^WRITE /dev/freezer/olaf/freezer.state THAWED$' '^PROP ctl.restart netd$'
  # a service's onrestart and another trigger are not zygote's
  assert_no_trace 'vendor.acme.onrestart'
  assert_no_trace 'vendor.acme.onboot'
  assert_out_contains "zygote restart trigger (/vendor/etc/init/hyper-default-sec.rc): restart vendor.samsung.hardware.hyper-default"
  assert_out_contains "zygote restart trigger (/system/etc/init/bootchecker.rc): write /dev/freezer/olaf/freezer.state THAWED"
  assert_out_contains "zygote restart trigger left out (/system/etc/init/bootchecker.rc): 'write /dev/freezer/frozen/freezer.state THAWED': the file is not there"
  assert_out_contains "zygote restart triggers: 7 done, 1 left out, from 7 init files"
  # the partitions' other folders count too
  ret_reset
  ret_session
  _zt_rc /odm/etc/init/acme.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.odm'
  _zt_rc /system_ext/etc/init/acme.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.ext'
  _zt_rc /product/etc/init/acme.rc 'on property:init.svc.zygote=restarting' '    start vendor.acme.product'
  _zt_rc /vendor/etc/init/hw/init.acme.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.hw'
  _zt_running vendor.acme.odm vendor.acme.ext vendor.acme.product vendor.acme.hw
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor.acme.odm$' 1
  assert_trace_count '^PROP ctl.restart vendor.acme.ext$' 1
  assert_trace_count '^PROP ctl.start vendor.acme.product$' 1
  assert_trace_count '^PROP ctl.restart vendor.acme.hw$' 1
  assert_out_contains "zygote restart triggers: 4 done, 0 left out, from 4 init files"
  # no trigger anywhere: one line, nothing done
  ret_reset
  ret_session
  _zt_rc /vendor/etc/init/acme.rc 'on property:init.svc.zygote=running' '    restart vendor.acme.running'
  _zt_rc /vendor/etc/init/sub/acme.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.sub'
  _zt_rc /data/acme.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.data'
  _zt_running vendor.acme.running vendor.acme.sub vendor.acme.data
  ret_run app
  assert_inplace
  assert_no_trace 'vendor.acme'
  assert_out_contains "zygote restart triggers: none in the phone's init files"
}
reg T-126 return_zygote_triggers

test_T127() {
  # what is left out, and said
  ret_session
  _zt_rc /vendor/etc/init/acme.rc \
    'on property:init.svc.zygote=restarting' \
    '    restart vendor.acme.idle' \
    '    restart audioserver' \
    '    restart zygote_secondary' \
    '    restart perfmond' \
    '    restart vendor.qti.hardware.display.composer' \
    '    stop vold' \
    '    restart x' \
    '    restart vendor.acme.one vendor.acme.two' \
    '    exec - root -- /system/bin/acme' \
    '    write /data/acme/state THAWED' \
    '    write /sys/acme/../state THAWED' \
    '    write /sys/acme/state ${ro.acme}' \
    '    write /sys/acme/state THAWED' \
    '    restart vendor.acme.twice' \
    '' \
    'on property:init.svc.zygote=restarting && property:ro.acme=1' \
    '    restart vendor.acme.cond'
  _zt_rc /vendor/etc/init/acme2.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.twice'
  mkdir -p "$T/sys/acme"
  printf 'x\n' > "$T/sys/acme/state"
  printf '[init.svc.vendor.acme.idle]: [stopped]\n' >> "$STAGE/control/base/props"
  _zt_running vendor.acme.twice vendor.acme.cond perfmond
  ret_run app
  assert_inplace
  assert_no_trace 'vendor.acme.idle'
  assert_out_contains "'restart vendor.acme.idle': it was not running at the switch"
  # the return's own services: once, by the return
  assert_no_trace '^PROP ctl.restart audioserver$'
  assert_out_contains "'restart audioserver': the return restarts it itself or leaves it alone"
  assert_no_trace 'zygote_secondary'
  assert_out_contains "'restart zygote_secondary': the return starts zygote itself"
  assert_trace_count '^PROP ctl.restart perfmond$' 1
  assert_trace_count '^PROP ctl.restart vendor.qti.hardware.display.composer$' 1
  assert_no_trace '^PROP ctl.stop vold$'
  assert_out_contains "'stop vold': the return restarts it itself or leaves it alone"
  assert_out_contains "'restart x': not one service name"
  assert_out_contains "'restart vendor.acme.one vendor.acme.two': not one service name"
  assert_out_contains "'exec - root -- /system/bin/acme': only restart, start, stop and write are done"
  assert_out_contains "'write /data/acme/state THAWED': only files under /dev and /sys are written"
  assert_out_contains "'write /sys/acme/../state THAWED': not a plain path"
  assert_out_contains "'write /sys/acme/state \${ro.acme}': not one plain word"
  assert_trace_count '^WRITE /sys/acme/state ' 1
  assert_trace_count '^WRITE /sys/acme/state THAWED$' 1
  assert_trace_count '^PROP ctl.restart vendor.acme.twice$' 1
  assert_out_contains "(/vendor/etc/init/acme2.rc): 'restart vendor.acme.twice': done already"
  assert_no_trace 'vendor.acme.cond'
  assert_out_contains "zygote restart trigger left out (/vendor/etc/init/acme.rc): 'on property:init.svc.zygote=restarting && property:ro.acme=1' has more conditions"
  assert_out_contains "zygote restart triggers: 2 done, 14 left out, from 2 init files"
  # at most 16 actions
  ret_reset
  ret_session
  _zl='on property:init.svc.zygote=restarting'
  _zi=1
  while [ $_zi -le 20 ]; do
    _zl="$_zl
    restart vendor.acme.s$_zi"
    _zt_running "vendor.acme.s$_zi"
    _zi=$((_zi + 1))
  done
  _zt_rc /vendor/etc/init/acme.rc "$_zl"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart vendor\.acme\.s[0-9]+$' 16
  assert_trace_count '^PROP ctl.restart vendor.acme.s16$' 1
  assert_no_trace '^PROP ctl.restart vendor.acme.s17$'
  assert_out_contains "'restart vendor.acme.s17': 16 actions were done already"
  assert_out_contains "zygote restart triggers: 16 done, 4 left out, from 1 init files"
}
reg T-127 return_zygote_triggers_left_out
