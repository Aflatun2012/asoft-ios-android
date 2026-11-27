# The hosted XNU mode's iOS 27 image set, the part that is made on the phone: the Data seed (data.seed) and the files
# of overlay/. What OneiOS's build.sh does between "the images are ready" and "the manifest": copy the OS volume's
# /private/var out of a read-only apfs-fuse mount, run userland/image-hook (roottweak) on the copy, pack the copy as a
# deterministic pax tar. Only OneiOS's own files and Apple's OS volume go in; nothing is fetched (the VM has no network).
# One file is ours: the device name (step 2b), so the seed is OneiOS's build plus a folder and a file.
#
# In: d0 = os.img, the OS volume's raw APFS container, read-only (the runner links it at /work/os.img);
#     kit/ = the kit tar unpacked (oneios/userland/..., oneios/scripts/image/imagetool.py, bin/helpers, bin/NativeAdrenoMetal.*);
#     kit.sums (optional) = "sha256  path" lines for the kit's files, checked when it is there;
#     scratch folder seedwork (.job/scratch names it): the 1.2 GB copy and the 1.27 GB seed are too big for /work (RAM).
# Out (the runner lists them in .job/out): seedwork/data.seed, seed.json, hook-info.json, sums.txt, overlay (a folder);
#     tweaks.json too if the runner wants it (what build.sh gives manifest --tweaks).
# Placeholders the runner fills: BUILD (24A446), EPOCH (the profile's [data] epoch), SCALE (2 or 3), ROOTTWEAK_ARGS (empty,
#     or --no-awake), ENTRIES (what tree-copy must report: 20798), COMMIT (the OneiOS commit the kit is from).
# Exit codes (the runner decides on a retry by them): 3 = an input is not what the pins say (nothing to retry: the
#     same files give the same answer under TCG); 2 = the job itself is not set up right (a tool, a placeholder or a kit
#     file is missing); 4 = apfs-fuse, tree-copy or seed-pack failed, 5 = the hook failed, 6 = an output is wrong. Any
#     other code is a tool's own, as it left. Every failure first prints one line "ASOFT: hosted27-fail ...".
#
# What this does not assume:
#  - the script's folder or sys.path: python3 runs with -I (no PYTHON* variables, no user site, no script folder on
#    sys.path). image-hook puts its own folder on sys.path before it imports roottweak, and imagetool.py imports only the
#    standard library, so -I loses nothing and a stray PYTHONPATH or a module in the working folder cannot change the
#    result (tested on the PC and in the helper VM: the seed equals the PC build's, which ran without -I). -B: no .pyc next to the kit (init sets
#    PYTHONDONTWRITEBYTECODE, which -I ignores). -X utf8: file names are UTF-8 whatever the locale (they end up in the tar).
#  - a clock, git, zstd, xz, curl, perl, jq or the network: none of them is used.
#  - that os.img is a file: it is a symlink to /dev/vdX, so no stat on its size and no .dmg name (apfs-fuse reads a
#    name ending in .dmg as UDIF, the raw container is read as it is).
#  - that seedwork is a folder: it is a symlink to /scratch/seedwork (prelude.sh), and the scratch disk is ext4, which
#    keeps the case-sensitive names the iOS 27 volume has; /work is RAM and holds only the 37 MB kit.
#  - an empty seedwork: a rerun in the same VM or on the PC starts by removing what an earlier run left.
set -euo pipefail

BUILD={BUILD}
EPOCH={EPOCH}
SCALE={SCALE}
ROOTTWEAK_ARGS='{ROOTTWEAK_ARGS}'
ENTRIES={ENTRIES}
COMMIT='{COMMIT}'
VERSION=27.0.1
STAGED_APPS=52
# what iOS shows as the device's name, and the same without spaces for the host names (Bonjour, DHCP)
DEVICE_NAME='ASoftware iPhone'
HOST_NAME='ASoftware-iPhone'

PY="python3 -I -B -X utf8"
K=$A/kit
SW=$A/seedwork
MNT=$A/mnt-os
R=$MNT/root
stage=start
watch_pid=
dying=

# die CODE TEXT: the one line the runner shows, then the code
die() {
	local code=$1
	shift
	dying=1
	echo "ASOFT: hosted27-fail $stage: $*"
	exit "$code"
}
# the mount goes whatever happens; an unexpected failure (set -e) still says where it was
cleanup() {
	local rc=$?
	[ -z "$watch_pid" ] || kill "$watch_pid" 2> /dev/null || true
	if mountpoint -q "$MNT" 2> /dev/null; then
		fusermount -u "$MNT" 2> /dev/null || umount "$MNT" 2> /dev/null || echo "ASOFT: hosted27-warn $MNT stays mounted"
	fi
	if [ "$rc" != 0 ] && [ -z "$dying" ]; then
		echo "ASOFT: hosted27-fail $stage: exit $rc"
	fi
}
trap cleanup EXIT
# timing LABEL: the seconds since the last call, for the one real measurement of this job on a phone
last=0
timing() {
	echo "ASOFT: hosted27-time $1 $((SECONDS - last)) s"
	last=$SECONDS
}
# watch LO HI WANT TEXT COMMAND...: progress lines from LO to HI percent while COMMAND (which prints a byte count)
# goes towards WANT bytes; the copy and the pack are one call each and print nothing while they run
watch() {
	local lo=$1 hi=$2 want=$3 text=$4 n pct
	shift 4
	# (the sleep's output goes nowhere: when the caller kills this loop, the sleep that is left must not hold the
	# console's pipe open for the rest of its 15 s)
	while sleep 15 > /dev/null 2>&1; do
		n=$("$@" 2> /dev/null) || continue
		case $n in '' | *[!0-9]*) continue ;; esac
		pct=$((lo + n * (hi - lo) / want))
		[ "$pct" -le "$hi" ] || pct=$hi
		echo "ASOFT: progress $pct $text ($((n / 1048576)) MB so far)"
	done
}
fs_used() { df -B1 --output=used "$SW/" | tail -1 | tr -d ' '; }
seed_size() { stat -c %s "$SW/data.seed"; }

# ---- the job itself: placeholders, tools, kit
stage=inputs
progress 1 "Checking the inputs"
case "$BUILD$EPOCH$SCALE$ENTRIES$COMMIT$ROOTTWEAK_ARGS" in
*'{'* | *'}'*) die 2 "a placeholder of the job script was not filled in" ;;
esac
[[ $BUILD =~ ^[0-9]+[A-Z][0-9]+[a-z]?$ ]] || die 2 "build '$BUILD' is not a build number"
[[ $EPOCH =~ ^[0-9]+$ && $ENTRIES =~ ^[0-9]+$ ]] || die 2 "epoch '$EPOCH' or entries '$ENTRIES' is not a number"
[[ $SCALE == 2 || $SCALE == 3 ]] || die 2 "scale '$SCALE' is not 2 or 3"
[[ $COMMIT =~ ^[0-9a-f]{40}$ ]] || die 2 "commit '$COMMIT' is not a full commit hash"
# the one switch the app has (the SpringBoard keys that keep the guest's display awake): not an open argument line
case "$ROOTTWEAK_ARGS" in '' | --no-awake) ;; *) die 2 "roottweak arguments '$ROOTTWEAK_ARGS' are not ones this job knows" ;; esac
for t in apfs-fuse python3 tar sha256sum fusermount mountpoint df find xargs; do
	command -v "$t" > /dev/null || die 2 "the helper VM has no $t"
done
$PY -c 'import sys; sys.exit(sys.version_info < (3, 11))' || die 2 "python3 is older than 3.11 (tomllib)"
echo "ASOFT: hosted27 python $($PY -c 'import sys; print(sys.version.split()[0])')," \
	"apfs-fuse sha256 $(sha256sum "$(command -v apfs-fuse)" | cut -c1-16), $(tar --version | head -1)"
while read -r f; do
	[ -f "$K/$f" ] || die 2 "the kit has no $f"
done << 'KIT'
oneios/userland/image-hook
oneios/userland/roottweak/__init__.py
oneios/userland/roottweak/bootcheck.py
oneios/userland/roottweak/cli.py
oneios/userland/roottweak/config.py
oneios/userland/roottweak/launchd.py
oneios/userland/roottweak/macho.py
oneios/userland/roottweak/tree.py
oneios/userland/roottweak/tweaks.py
oneios/userland/config/daemons.toml
oneios/userland/config/device-iphone18,2.toml
oneios/userland/config/prefs.toml
oneios/scripts/image/imagetool.py
bin/helpers/oneios-init
bin/helpers/oneios-bootstat
bin/helpers/oneios-mg
bin/helpers/oneios-thermal
bin/helpers/oneios-seed
bin/helpers/dash
bin/helpers/dropbear
bin/NativeAdrenoMetal.bundle/Info.plist
bin/NativeAdrenoMetal.bundle/NativeAdrenoMetal
bin/NativeAdrenoMetal.bundle/libvulkan_freedreno.dylib
bin/NativeAdrenoMetal.bundle/oneios-target
bin/NativeAdrenoMetal.build.json
KIT
# the Metal bundle is placed only when it says it was built for this guest (tweaks.py metal_plugin)
[ "$(cat "$K/bin/NativeAdrenoMetal.bundle/oneios-target")" = "iPhone18,2 $BUILD" ] \
	|| die 3 "the kit's Metal bundle is not built for iPhone18,2 $BUILD"
if [ -f "$A/kit.sums" ]; then
	(cd "$K" && sha256sum -c --quiet "$A/kit.sums") > /dev/null || die 3 "a kit file is not what kit.sums says"
	echo "ASOFT: hosted27 kit checked against kit.sums ($(wc -l < "$A/kit.sums") files)"
else
	echo "ASOFT: hosted27-warn no kit.sums: the kit files are not checked here"
fi
[ -e "$A/os.img" ] || die 2 "no os.img (disk d0)"
[ "$(head -c 36 "$A/os.img" | tail -c 4)" = NXSB ] || die 3 "os.img is not an APFS container"
timing inputs

# ---- the OS volume, read-only
stage=mount
progress 4 "Opening the iOS 27 volume"
mountpoint -q "$MNT" 2> /dev/null && fusermount -u "$MNT"
mkdir -p "$MNT"
# volume 0 (os.img has one), owners as stored; no -o allow_other: root reads it
apfs-fuse -o ro "$A/os.img" "$MNT" || die 4 "apfs-fuse cannot open os.img"
[ -d "$R" ] || die 4 "apfs-fuse mounted os.img but there is no volume folder $R"
vers=$($PY - "$R/System/Library/CoreServices/SystemVersion.plist" << 'PY'
import plistlib, sys
try:
    with open(sys.argv[1], 'rb') as f:
        p = plistlib.load(f)
    print(p.get('ProductVersion', '?'), p.get('ProductBuildVersion', '?'))
except Exception as e:
    print('unreadable', type(e).__name__)
PY
) || die 4 "SystemVersion.plist cannot be read"
[ "$vers" = "$VERSION $BUILD" ] || die 3 "os.img is '$vers', the pins say '$VERSION $BUILD'"
[ -d "$R/private/var/staged_system_apps" ] || die 3 "os.img has no private/var/staged_system_apps: it is not the iOS $VERSION OS volume"
apps=$(find "$R/private/var/staged_system_apps" -maxdepth 1 -name '*.app' | wc -l)
[ "$apps" = "$STAGED_APPS" ] || die 3 "staged_system_apps has $apps apps, the pins say $STAGED_APPS"
echo "ASOFT: hosted27 os.img is iOS $vers, $apps staged apps"
timing mount

# ---- start clean (a scratch folder may hold an earlier run's files)
stage=clean
for f in data data.meta.json overlay owners.tsv hook-info.json tweaks.json seed.json data.seed sums.txt; do
	rm -rf "${SW:?}/$f"
done
mkdir -p "$SW"

# ---- 1. the copy of /private/var
stage=tree-copy
progress 8 "Copying iOS's /private/var"
base=$(fs_used)
copied() { echo $(($(fs_used) - base)); }
watch 8 45 1300000000 "Copying iOS's /private/var" copied &
watch_pid=$!
copy=$($PY "$K/oneios/scripts/image/imagetool.py" tree-copy "$R/private/var" "$SW/data" "$SW/data.meta.json") \
	|| die 4 "tree-copy of /private/var failed"
kill "$watch_pid" 2> /dev/null || true
wait "$watch_pid" 2> /dev/null || true
watch_pid=
echo "$copy"
case $copy in
"copied $ENTRIES entries"*) ;;
*) die 3 "tree-copy said '$copy', the pins say 'copied $ENTRIES entries'" ;;
esac
timing tree-copy

# ---- 2. the hook, with the environment build.sh gives it. image-hook reads ONEIOS_HOOK_API, _BUILD, _OS_ROOT, _DATA,
# _OVERLAY, _OWNERS, _INFO, _HELPERS, _METAL_PLUGIN, _CAMERA_PLUGIN, _SCALE and _ROOTTWEAK_ARGS and nothing else, so
# build.sh's _PROFILE, _DEVICE, _BOARD, _INPUTS, _SYSTEMOS_ROOT, _APP_ROOT and _DATA_UUID stay unset here (and the two
# cryptex images are not mounted: the hook never opens them). _VERSION and _EPOCH are build.sh's too, unread. The helpers,
# the Metal bundle and the scale are named, not left to the hook's defaults (folders next to the hook, which are not
# there); the camera plug-in is pointed at nothing: the set has none.
stage=hook
progress 46 "Changing the copy for the hosted mode"
mkdir -p "$SW/overlay"
: > "$SW/owners.tsv"
: > "$SW/hook-info.json"
env ONEIOS_HOOK_API=1 ONEIOS_BUILD="$BUILD" ONEIOS_VERSION="$VERSION" ONEIOS_EPOCH="$EPOCH" \
	ONEIOS_OS_ROOT="$R" ONEIOS_DATA="$SW/data" ONEIOS_OVERLAY="$SW/overlay" ONEIOS_OWNERS="$SW/owners.tsv" \
	ONEIOS_INFO="$SW/hook-info.json" ONEIOS_HELPERS="$K/bin/helpers" ONEIOS_METAL_PLUGIN="$K/bin/NativeAdrenoMetal.bundle" \
	ONEIOS_CAMERA_PLUGIN="$K/no-camera-plugin" ONEIOS_SCALE="$SCALE" ONEIOS_ROOTTWEAK_ARGS="$ROOTTWEAK_ARGS" \
	$PY "$K/oneios/userland/image-hook" || {
	rc=$?
	die 5 "the userland hook failed (exit $rc)"
}
for f in boot-contract.json owner-trust.json report.json report.txt tweaks.manifest.json xnuhost.conf bin/oneios-seed; do
	[ -f "$SW/overlay/userland/$f" ] || die 6 "the hook left no overlay/userland/$f"
done
[ -s "$SW/hook-info.json" ] || die 6 "the hook wrote no hook-info.json"
# what build.sh passes to `manifest --tweaks` (its git lines are the commit the kit is from; "dirty" as the reference
# set's manifest has it: the kit's device-iphone18,2.toml is the working-tree file that set was made with)
$PY - "$K/oneios/userland/image-hook" "$SW/hook-info.json" "$COMMIT" > "$SW/tweaks.json" << 'PY' || die 6 "tweaks.json"
import hashlib, json, sys
hook, info, commit = sys.argv[1:4]
out = {'hook': 'userland/image-hook', 'hook_sha256': hashlib.sha256(open(hook, 'rb').read()).hexdigest(),
       'commit': commit, 'dirty': True}
with open(info) as f:
    out['info'] = json.load(f)
print(json.dumps(out))
PY
timing hook

# ---- 2b. the device name. iOS shows configd's System/System/ComputerName (Settings > General > About > Name); lockdownd
# reads it at its start and takes the family name "iPhone" when there is none. The OS volume's /private/var has no
# preferences/SystemConfiguration (iOS makes it at the first boot, and configd adds the rest to a preferences.plist that
# is there), so a Data store made from this seed starts as "ASoftware iPhone", the name our iOS 16 has had since its
# first installer; it can be renamed in iOS like any name. Written as text, byte for byte, so the seed is the same
# wherever the job runs; root's, like the folder it is in (the owner rules say so too).
stage=name
sc=$SW/data/preferences/SystemConfiguration
[ -d "$SW/data/preferences" ] || die 3 "the copy of /private/var has no preferences folder"
[ ! -e "$sc" ] && [ ! -L "$sc" ] || die 3 "the copy already has preferences/SystemConfiguration, the pins say iOS $VERSION ships none"
mkdir "$sc" || die 6 "preferences/SystemConfiguration could not be made"
cat > "$sc/preferences.plist" << PLIST || die 6 "preferences.plist could not be written"
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>System</key>
	<dict>
		<key>Network</key>
		<dict>
			<key>HostNames</key>
			<dict>
				<key>LocalHostName</key>
				<string>$HOST_NAME</string>
			</dict>
		</dict>
		<key>System</key>
		<dict>
			<key>ComputerName</key>
			<string>$DEVICE_NAME</string>
			<key>ComputerNameEncoding</key>
			<integer>134217984</integer>
			<key>HostName</key>
			<string>$HOST_NAME</string>
		</dict>
	</dict>
</dict>
</plist>
PLIST
chmod 755 "$sc" && chmod 644 "$sc/preferences.plist" || die 6 "the modes of preferences/SystemConfiguration could not be set"
# read back as iOS will read it: the three names and the encoding (UTF-8), nothing else
$PY - "$sc/preferences.plist" "$DEVICE_NAME" "$HOST_NAME" << 'PY' || die 6 "preferences.plist does not read back as written"
import plistlib, sys
path, name, host = sys.argv[1:4]
with open(path, 'rb') as f:
    p = plistlib.load(f)
assert p == {'System': {'Network': {'HostNames': {'LocalHostName': host}},
                        'System': {'ComputerName': name, 'ComputerNameEncoding': 0x08000100, 'HostName': host}}}, p
PY
# (the hook's rules come first; a last line of its that has no line end must not run into ours)
[ -z "$(tail -c 1 "$SW/owners.tsv")" ] || echo >> "$SW/owners.tsv"
printf '%s\t0\t0\t755\n%s\t0\t0\t644\n' preferences/SystemConfiguration preferences/SystemConfiguration/preferences.plist \
	>> "$SW/owners.tsv" || die 6 "the owner rules of the device name could not be added"
echo "ASOFT: hosted27 device name '$DEVICE_NAME' (host $HOST_NAME)"
timing name

# ---- 3. the seed
stage=seed-pack
progress 56 "Packing the Data seed"
watch 56 85 1268551680 "Packing the Data seed" seed_size &
watch_pid=$!
$PY "$K/oneios/scripts/image/imagetool.py" seed-pack "$SW/data" "$SW/data.meta.json" "$SW/data.seed" \
	--epoch "$EPOCH" --owners "$SW/owners.tsv" > "$SW/seed.json" || die 4 "seed-pack failed"
kill "$watch_pid" 2> /dev/null || true
wait "$watch_pid" 2> /dev/null || true
watch_pid=
cat "$SW/seed.json"
$PY - "$SW/seed.json" "$ENTRIES" << 'PY' || die 6 "seed.json is not what seed-pack prints"
import json, sys
with open(sys.argv[1]) as f:
    s = json.load(f)
assert s['format'] == 'tar' and s['root'] == '/private/var', s
assert all(isinstance(s[k], int) and s[k] >= 0 for k in ('entries', 'added', 'changed')), s
# the copy's entries are all in the seed unless the hook removed some; the hook added some, and the name two
assert s['entries'] > int(sys.argv[2]) - 100 and s['added'] > 2, s
PY
[ -s "$SW/data.seed" ] || die 6 "seed-pack made no data.seed"
timing seed-pack

# ---- 4. what the runner checks after the unpack
stage=sums
progress 86 "Hashing the seed"
(cd "$SW" && {
	echo data.seed
	find overlay -type f | LC_ALL=C sort
} | xargs -d '\n' sha256sum) > "$SW/sums.txt" || die 6 "sums.txt"
cat "$SW/sums.txt"
timing sums

stage=done
progress 100 "Done"
echo "ASOFT: hosted27 ok: data.seed $(stat -c %s "$SW/data.seed") bytes, $(cut -c1-16 "$SW/sums.txt" | head -1), $(tr -d '\n' < "$SW/seed.json")"
