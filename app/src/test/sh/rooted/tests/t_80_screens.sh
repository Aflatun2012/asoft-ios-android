# t_80_screens.sh: T-S1 to T-S4, the return's screen (R-7.14a).

_S_APK=/data/app/~~x==/com.asoft.ios-y==/base.apk

# _s_session: the open session of the return tests, with this app's apk named in bin/boot.path and app_process there
_s_session() {
  ret_session
  ph_bootpath
  ph_app_process
}

# _s_spawn_re: the trace line of the return's screen's start
_s_spawn_re() {
  printf '^SPAWN bootscreen [0-9]+ CLASSPATH=%s %s setsid %s /system/bin com.asoft.ios.RootedBootScreen %s %s 300 back$' \
    "$T$_S_APK" "$T/data/adb/ksu/bin/busybox" "$T/system/bin/app_process" "$T$_S_APK" "$STAGE"
}

test_TS1() {
  _s_session
  RUN_ENV="BOOTCLASSPATH=/apex/a.jar:/system/b.jar ANDROID_ROOT=/system"
  ret_run keys-direct
  assert_inplace
  assert_trace_count '^SPAWN bootscreen ' 1
  _sp=$(cat "$STAGE/control/backscreen.pid")
  case $_sp in '' | *[!0-9]*) fail "backscreen.pid holds '$_sp'" ;; esac
  assert_out_contains "the return's screen started (pid hint $_sp, log control/backscreen.log)"
  # started at step 1, before the session's processes are ended; asked to leave and killed before the composer restart
  assert_trace_order "$(_s_spawn_re)" '^SIGNAL KILL -20002$' '^SIGNAL TERM 20009$' "^SIGNAL KILL $_sp\$" \
    '^PROP ctl.restart vendor.qti.hardware.display.composer$' '^PROP ctl.start zygote$'
  assert_file "$STAGE/control/backscreen.stop"
  # the session's boot screen is ended as before, by its own files
  assert_file "$STAGE/control/bootscreen.stop"
  assert_trace_count '^SIGNAL KILL 20014$' 1
}
reg T-S1 return_screen_from_step_1_to_the_composer

test_TS2() {
  # no screen, one line each, and the return goes on in place
  _s_check() {
    assert_inplace "$1"
    assert_trace_count '^SPAWN bootscreen ' 0 "$1"
    assert_out_contains "no screen during the return: $2"
    assert_nofile "$STAGE/control/backscreen.pid"
    assert_nofile "$STAGE/control/backscreen.stop"
  }
  _s_session
  RUN_ENV="ANDROID_ROOT=/system"
  ret_run keys-direct
  _s_check "no runtime variables" "Android's runtime variables (BOOTCLASSPATH and the rest) are not set"
  _s_session
  RUN_ENV="ASOFT_BOOTSCREEN=0 BOOTCLASSPATH=/apex/a.jar"
  ret_run keys-direct
  _s_check "switched off" "it is switched off (ASOFT_BOOTSCREEN=0)"
  _s_session
  rm -f "$STAGE/bin/boot.path"
  RUN_ENV="BOOTCLASSPATH=/apex/a.jar"
  ret_run keys-direct
  _s_check "no boot.path" "bin/boot.path is missing or not root's"
  _s_session
  printf '%s\n' /data/app/~~x==/com.other-y==/base.apk > "$STAGE/bin/boot.path"
  ret_run keys-direct
  _s_check "another apk" "bin/boot.path is not this app's apk"
  _s_session
  printf '%s\n' '/data/app/~~x==/../com.asoft.ios-y==/base.apk' > "$STAGE/bin/boot.path"
  ret_run keys-direct
  _s_check "dots" "bin/boot.path has .. in it"
  _s_session
  rm -f "$T$_S_APK"
  ret_run keys-direct
  _s_check "no apk" "the apk is not a regular file"
  _s_session
  rm -f "$T/system/bin/app_process"
  ret_run keys-direct
  _s_check "no app_process" "app_process was not found"
}
reg T-S2 return_screen_not_started

test_TS3() {
  # a restart instead of the way back in place: the return's screen is ended with the boot screen
  _s_session
  ret_break_F5
  RUN_ENV="BOOTCLASSPATH=/apex/a.jar"
  ret_run keys-direct
  assert_reboot_procedure asoft-return-failsafe
  _sp=$(cat "$STAGE/control/backscreen.pid")
  assert_file "$STAGE/control/backscreen.stop"
  assert_trace_order "$(_s_spawn_re)" "^SIGNAL KILL $_sp\$" '^PROP sys.powerctl reboot,'
}
reg T-S3 return_screen_ended_before_a_restart

test_TS4() {
  # the framework is running and the session never stopped it: no screen, nothing covers Android
  _s_session
  set_prop init.svc.zygote running
  rm -f "$STAGE/control/stopped"
  RUN_ENV="BOOTCLASSPATH=/apex/a.jar"
  ret_run keys-direct
  assert_trace_count '^SPAWN bootscreen ' 0
  assert_out_contains "no screen during the return: Android's framework is running"
}
reg T-S4 return_screen_never_over_a_running_android
