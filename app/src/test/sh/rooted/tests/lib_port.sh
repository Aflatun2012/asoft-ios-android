#!/bin/sh
# lib_port.sh: fixtures for the port file (port.conf) of the phone, and for fake phones that are not the S25.
# POSIX sh; loaded by run.sh after lib.sh. Names start with ph_port, pc_ or pcv_.

# ph_port [s24|s25]: bin/port.conf of the phone: the golden file of the S25 (tests/golden-s25.port.conf, the values the
# scripts used to have built in); for the s24 only its three id lines differ. Mode 0600, the invoking user's (= root's
# in test mode).
ph_port() {
  case ${1:-s25} in
    s24)
      sed -e 's|^port\.id=.*|port.id=samsung/e3q|' -e 's|^port\.device=.*|port.device=e3q|' -e 's|^port\.soc=.*|port.soc=SM8650|' \
        "$TESTS/golden-s25.port.conf" > "$STAGE/bin/port.conf"
      ;;
    *) cp "$TESTS/golden-s25.port.conf" "$STAGE/bin/port.conf" ;;
  esac
  chmod 600 "$STAGE/bin/port.conf"
}

# pc_set <key> <value> [file]: the stage's port.conf (or that file) with that key's value replaced (the key must be in
# the file); the value is written as it is, so a test can put a bad one
pc_set() {
  _pcf=${3:-$STAGE/bin/port.conf}
  awk -v k="$1" -v v="$2" 'BEGIN { FS = OFS = "=" } $1 == k { print k "=" v; next } { print }' "$_pcf" > "$_pcf.new"
  mv "$_pcf.new" "$_pcf"
  chmod 600 "$_pcf"
}

# pc_del <key> [file]: the stage's port.conf (or that file) without that key's line
pc_del() {
  _pcf=${2:-$STAGE/bin/port.conf}
  grep -v "^$1=" "$_pcf" > "$_pcf.new"
  mv "$_pcf.new" "$_pcf"
  chmod 600 "$_pcf"
}

# pc_lay <snippet> [args...]: run the snippet after the layer block (the reader and its helpers are in it), in test
# mode on the fake phone, with the arguments; sets OUT ERR RC
pc_lay() {
  _pcs=$1
  shift
  {
    printf '#!/system/bin/sh\n'
    layer_text "$SCRIPTS/asoft_root.sh"
    printf '%s\n' "$_pcs"
  } > "$TW/h.sh"
  run_sc "$TW/h.sh" "$@"
}

# pc_text <text>: the stage's port.conf is exactly this text (printf format: use \n for line feeds)
pc_text() {
  printf "$1" > "$STAGE/bin/port.conf"
  chmod 600 "$STAGE/bin/port.conf"
}

# pc_file <name> <text...>: a file of $TW with those lines (one argument per line)
pc_file() {
  _pcn=$1
  shift
  : > "$TW/$_pcn"
  for _pcl in "$@"; do printf '%s\n' "$_pcl" >> "$TW/$_pcn"; done
}

# pc_golden_ok: the stage's port.conf is the golden file of the S25
pc_golden_ok() {
  cmp -s "$STAGE/bin/port.conf" "$TESTS/golden-s25.port.conf"
}

# pcv_phone: a phone of a made-up make, "acme": its nodes have other names than the S25's. The S25's nodes are there as
# well (a session phone has them), so that a script that still used an S25 name would show it; port.conf names the
# made-up ones. The id lines match the phone's properties.
# Nodes: cpu limit folder  /sys/devices/system/cpu/acme_limit      (cpufreq_max_limit, cpufreq_min_limit)
#        gpu cap           /sys/kernel/acmegpu/cap_clock           (table /sys/kernel/acmegpu/cap_table)
#        gpu folder        /sys/class/acmegl/acmegl0               (max_gpuclk, gpu_available_frequencies, thermal_pwrlevel)
#        watchdogs         /dev/acmedog and /dev/watchdogx (both character devices)
pcv_phone() {
  sess_phone
  set_prop ro.product.model ACME-1
  set_prop ro.product.device acme1
  set_prop ro.soc.model AC100
  _cl=$T/sys/devices/system/cpu/acme_limit
  put_file "$_cl/cpufreq_max_limit" 2000000
  put_file "$_cl/cpufreq_min_limit" -1
  put_file "$_cl/limit_stat" "acme stat"
  put_file "$T/sys/kernel/acmegpu/cap_clock" 500
  put_file "$T/sys/kernel/acmegpu/cap_table" "200 400 800 500"
  _gd=$T/sys/class/acmegl/acmegl0
  put_file "$_gd/max_gpuclk" 600000000
  put_file "$_gd/gpu_available_frequencies" "200000000 1000000000 600000000"
  put_file "$_gd/thermal_pwrlevel" 3
  # system_server holds the S25's /dev/watchdog (fd 3, from sess_phone) and /dev/softdog as well as the made-up ones
  put_link /dev/softdog "$T/proc/1500/fd/4"
  put_link /dev/acmedog "$T/proc/1500/fd/5"
  put_link /dev/watchdogx "$T/proc/1500/fd/6"
  : > "$T/dev/acmedog"
  : > "$T/dev/watchdogx"
  printf '%s\n' /dev/watchdog /dev/softdog /dev/acmedog /dev/watchdogx > "$TD/chardevs"
  # the session script's whole port file, for the made-up phone
  sed -e 's|^port\.id=.*|port.id=acme/acme1|' -e 's|^port\.device=.*|port.device=acme1|' -e 's|^port\.soc=.*|port.soc=AC100|' \
      -e 's|^clocks\.cpu_limit_dir=.*|clocks.cpu_limit_dir=/sys/devices/system/cpu/acme_limit|' \
      -e 's|^clocks\.gpu_cap=.*|clocks.gpu_cap=/sys/kernel/acmegpu/cap_clock|' \
      -e 's|^clocks\.gpu_cap_table=.*|clocks.gpu_cap_table=/sys/kernel/acmegpu/cap_table|' \
      -e 's|^gpu\.sysfs=.*|gpu.sysfs=/sys/class/acmegl/acmegl0|' \
      -e 's|^watchdog\.devices=.*|watchdog.devices=/dev/acmedog,/dev/watchdogx|' \
      -e 's|^back\.composer=.*|back.composer=vendor.acme.composer|' \
      -e 's|^back\.restart_services=.*|back.restart_services=acmeperf,acmetune|' \
      -e 's|^back.zygote_extra=.*|back.zygote_extra=zygote_acme|' \
      -e 's|^back\.launcher=.*|back.launcher=com.acme.launcher|' \
      "$TESTS/golden-s25.port.conf" > "$STAGE/bin/port.conf"
  chmod 600 "$STAGE/bin/port.conf"
}
