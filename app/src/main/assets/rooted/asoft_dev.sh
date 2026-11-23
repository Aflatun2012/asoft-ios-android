#!/system/bin/sh
# ASoftware iOS, rooted mode: the development helper. Written for this app; no line of it is taken from OneOS, OneLineage
# or OneiOS (the other three scripts in this folder are adapted from OneOS; this one is not).
#
# Run as root by a debuggable build only (RootedDev: this file's text after a `set --` line, as one `su -c`). It is never
# staged and never left on the phone. It starts no session, stops nothing and writes no file. Not run on a phone yet.
#
#   bootscreen <apk> <seconds>   shows the rooted mode's boot screen by itself over whatever is on the display for
#                                <seconds> (10 to 60), then its layer is gone. <apk> is the path of this app's apk.
#
# The answer is the root script's wire format (RootedReply): "@@STEP <text>", rows "| <text>" (what the boot screen printed),
# and a closing "@@OK bootscreen", or "@@REFUSED <why>" (exit 2; a usage error is "@@REFUSED usage: ..." with exit 3) or
# "@@FAILED <why>" (exit 4, not used for now).
T="${ONEIOS_TEST_ROOT:-}"
if [ -n "$T" ] && [ "$(id -u)" = 0 ]; then
    echo "@@REFUSED ONEIOS_TEST_ROOT is for tests, never as root"
    exit 3
fi
STAGE="$T/data/local/tmp/oneios"

no_use() { echo "@@REFUSED usage: $*"; exit 3; }
no_go() { echo "@@REFUSED $*"; exit 2; }

[ "${1:-}" = bootscreen ] && [ $# -eq 3 ] || no_use "bootscreen <apk> <seconds>"
apk=$2
secs=$3
case "$secs" in
    ''|*[!0-9]*) no_use "bootscreen seconds '$secs'" ;;
esac
[ ${#secs} -le 2 ] && [ "$secs" -ge 10 ] && [ "$secs" -le 60 ] || no_use "bootscreen seconds '$secs' (10 to 60)"
# The same rule the root script applies to the boot screen's path: a plain path of an apk of this app.
case "$apk" in
    ''|*..*|*[!A-Za-z0-9._/=~+-]*) no_use "bootscreen apk '$apk'" ;;
esac
[ ${#apk} -le 300 ] || no_use "bootscreen apk is too long"
case "$apk" in
    /data/app/*/com.asoft.ios*/base.apk) ;;
    *) no_use "bootscreen apk '$apk' is not the path of this app's apk" ;;
esac

[ -n "$T" ] || [ "$(id -u)" = 0 ] || no_go "not root"
{ [ -f "$T$apk" ] && [ ! -L "$T$apk" ]; } || no_go "$apk is not a plain file"

# An iOS session of this boot that has not returned owns the display: not now.
boot_now=$(cat "$T/proc/sys/kernel/random/boot_id" 2>/dev/null)
if [ -n "$boot_now" ] && [ "$(cat "$STAGE/control/boot" 2>/dev/null)" = "$boot_now" ]; then
    case "$(cat "$STAGE/control/state" 2>/dev/null)" in
        starting|running|returning) no_go "an iOS session is open: its screen is not this tool's" ;;
    esac
fi

ap=$(command -v app_process 2>/dev/null)
[ -n "$ap" ] || no_go "no app_process on this phone"

echo "@@STEP Showing the boot screen for $secs s"
# A boot screen that hangs must not keep its layer over Android: where there is a timeout, it ends the process.
if tmo=$(command -v timeout 2>/dev/null) && [ -n "$tmo" ]; then
    set -- "$tmo" $((secs + 15)) "$ap"
else
    set -- "$ap"
fi
CLASSPATH="$T$apk" "$@" /system/bin com.asoft.ios.RootedBootScreen "$T$apk" "$STAGE" "$secs" alone </dev/null 2>&1 |
    while IFS= read -r line || [ -n "$line" ]; do
        echo "| $line"
    done
echo "@@OK bootscreen"
