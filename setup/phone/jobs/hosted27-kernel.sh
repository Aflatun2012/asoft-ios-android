# The hosted XNU mode's kernel collection (kernel.kc), made on the phone: what OneiOS's kernel/prelink/build.sh does with
# the hosted kernel (xnu.macho, built without any corecrypto: the kit's stand-in provider) and Apple's own kernelcache.
# Apple's kexts are read from the IPSW's kernelcache that the setup fetched, so kernel.kc holds Apple's code and is made
# here, never shipped. Nothing of Apple's corecrypto source, objects or compiled code is in the kit or in the kernel:
# the collection carries Apple's own com.apple.kec.corecrypto, which the kernel starts as the only crypto provider.
#
# In: inputs/kernelcache.im4p = the IPSW member (an IM4P, LZFSE inside), 23,390,449 bytes for 24A446;
#     kit/ = the kit tar unpacked: bin/oneios-tool (aarch64 Linux, static), kernel/xnu.macho, oneios/kernel/prelink/*.json,
#     oneios/kernel/unixnu/profiles/os/ios-27.0.1-24A446/profile.toml, oneios/external/XnuPrelink/{3 .py files, fixtures/*.json};
#     kit.sums = "sha256  path" lines for the kit's files, checked before anything runs (the job stops with exit 2 without it);
#     scratch folder kwork (.job/scratch names it): the decoded kernelcache, the pairing maps and the 94 MB collection are too
#     big for /work (RAM).
# Out (the runner lists them in .job/out): kwork/kernel.kc, kwork/kernel.kc.hashes, kwork/kernel.kc.binds.summary, kwork/sums.txt.
# Placeholders the runner fills: BUILD (24A446), KERNELCACHE_SHA256 (the decoded kernelcache the profile pins: 349c4692...).
# Exit codes (the runner decides on a retry by them): 3 = an input is not what the pins say (nothing to retry); 2 = the job is
#     not set up right (a tool, a placeholder or a kit file is missing); 4 = a prelink step failed (the audit included),
#     6 = an output is wrong. Any other code is a tool's own. Every failure first prints one line "ASOFT: hosted27-fail ...".
#
# What this does not assume: python (the Rust tool does every step; it reads three of XnuPrelink's Python files as data to
# fingerprint the matcher, it never runs them), git (the record step, which needs one, is left out: it only writes a build
# report), a clock, a network, a reference kernel (the pairing is the same without the RELEASE reference: the collection is
# byte for byte the one made with it, checked on the PC), or a writable /work (the scratch disk holds the big files).
set -euo pipefail

BUILD={BUILD}
KC_SHA={KERNELCACHE_SHA256}

K=$A/kit
KW=$A/kwork
TOOL=$K/bin/oneios-tool
PRE=$K/oneios/kernel/prelink
XP=$K/oneios/external/XnuPrelink
PROFILE=$K/oneios/kernel/unixnu/profiles/os/ios-27.0.1-$BUILD/profile.toml
stage=start
dying=

die() {
	local code=$1
	shift
	dying=1
	echo "ASOFT: hosted27-fail $stage: $*"
	exit "$code"
}
cleanup() {
	local rc=$?
	if [ "$rc" != 0 ] && [ -z "$dying" ]; then
		echo "ASOFT: hosted27-fail $stage: exit $rc"
	fi
}
trap cleanup EXIT
last=0
timing() {
	echo "ASOFT: hosted27-time $1 $((SECONDS - last)) s"
	last=$SECONDS
}
# step NAME ARGS...: one `oneios-tool prelink` step, its output kept in the log (shown only on a failure)
log=$KW/prelink.log
step() {
	local name=$1
	shift
	echo "== prelink $name" >> "$log"
	"$TOOL" prelink "$name" "$@" >> "$log" 2>&1 || {
		local rc=$?
		tail -n 12 "$log" | sed 's/^/ASOFT: hosted27-log /'
		die 4 "prelink $name failed (exit $rc)"
	}
}

# ---- the job itself: placeholders, tools, kit
stage=inputs
progress 1 "Checking the inputs"
case "$BUILD$KC_SHA" in
*'{'* | *'}'*) die 2 "a placeholder of the job script was not filled in" ;;
esac
[[ $BUILD =~ ^[0-9]+[A-Z][0-9]+[a-z]?$ ]] || die 2 "build '$BUILD' is not a build number"
[[ $KC_SHA =~ ^[0-9a-f]{64}$ ]] || die 2 "kernelcache sha256 '$KC_SHA' is not a sha256"
for t in sha256sum mkdir stat find sort sed tail cat tr; do
	command -v "$t" > /dev/null || die 2 "the helper VM has no $t"
done
for f in bin/oneios-tool kernel/xnu.macho \
	oneios/kernel/prelink/pairs-$BUILD.json oneios/kernel/prelink/stubs-$BUILD.json oneios/kernel/prelink/reviewed-$BUILD-v54.json \
	oneios/kernel/unixnu/profiles/os/ios-27.0.1-$BUILD/profile.toml \
	oneios/external/XnuPrelink/fileset_match.py oneios/external/XnuPrelink/kc_image.py oneios/external/XnuPrelink/fileset_shape.py; do
	[ -f "$K/$f" ] || die 2 "the kit has no $f"
done
[ -x "$TOOL" ] || chmod +x "$TOOL"
[ -f "$A/inputs/kernelcache.im4p" ] || die 2 "no inputs/kernelcache.im4p"
# the kit is what the pins say, or the tool that runs from it (and every file the prelink reads) is not trusted: no kit.sums is not a warning
[ -f "$A/kit.sums" ] || die 2 "no kit.sums: the job does not run a kit it cannot check"
(cd "$K" && sha256sum -c --quiet "$A/kit.sums") > /dev/null || die 3 "a kit file is not what kit.sums says"
echo "ASOFT: hosted27 kit checked against kit.sums ($(wc -l < "$A/kit.sums") files)"
rm -rf "${KW:?}/"* 2> /dev/null || true
mkdir -p "$KW"
: > "$log"
echo "ASOFT: hosted27 kernel tool $("$TOOL" --version 2> /dev/null | head -1 || echo '?'), xnu.macho sha256 $(sha256sum "$K/kernel/xnu.macho" | cut -c1-16)"
timing inputs

# ---- 1. the kernelcache: the IM4P's payload (LZFSE), pinned by the profile
stage=kernelcache
progress 4 "Decoding Apple's kernelcache"
CACHE=$KW/kernelcache.macho
"$TOOL" image im4p "$A/inputs/kernelcache.im4p" "$CACHE" > "$KW/im4p.log" 2>&1 || {
	cat "$KW/im4p.log" | sed 's/^/ASOFT: hosted27-log /'
	die 4 "the kernelcache could not be decoded"
}
got=$(sha256sum "$CACHE" | cut -d' ' -f1)
[ "$got" = "$KC_SHA" ] || die 3 "the decoded kernelcache is $got, the pins say $KC_SHA"
want=$("$TOOL" prelink pin "$PROFILE")
[ "$got" = "$want" ] || die 3 "the profile pins kernelcache $want, the setup's pin is $KC_SHA"
timing kernelcache

# ---- 2. the steps of kernel/prelink/build.sh, without the reference and the record
stage=native-input
progress 10 "Preparing the hosted kernel"
cp "$K/kernel/xnu.macho" "$KW/xnu.macho"
step native-input "$KW/xnu.macho" "$KW/native.macho" "$KW/native-input.json"
stage=merge-reviewed
extra=()
for f in "$PRE"/lead/reviewed-*-"$BUILD"-*.json "$PRE"/user/reviewed-*-"$BUILD"-*.json; do
	[ -f "$f" ] && extra+=("$f")
done
step merge-reviewed --reviewed "$PRE/reviewed-$BUILD-v54.json" --native "$KW/native.macho" --out "$KW/reviewed.merged.json" "${extra[@]}"
REVIEWED=$KW/reviewed.merged.json
stage=roots
progress 14 "Choosing Apple's kexts"
step roots "$CACHE" "$KW/select.json" "$PROFILE"
stage=hosted
step hosted "$CACHE" "$KW/kernelcache.hosted.macho" "$KW/hosted.json" --closure "$KW/select.json"
INPUT=$CACHE
[ -f "$KW/kernelcache.hosted.macho" ] && INPUT=$KW/kernelcache.hosted.macho
timing prepare

stage=match
progress 20 "Pairing Apple's kernel with the hosted one"
step match "$INPUT" "$KW/native.macho" --out "$KW/match.map.json" --xnuprelink "$XP"
timing match
stage=align
progress 40 "Pairing what is left"
step align --xnuprelink "$XP" --kernelcache "$INPUT" --native "$KW/native.macho" --map "$KW/match.map.json" \
	--reference "$KW/native.macho" --also "$REVIEWED" --out "$KW/aligned-native.json"
stage=kclasses
step kclasses --xnuprelink "$XP" --kernelcache "$INPUT" --native "$KW/native.macho" --map "$KW/match.map.json" \
	--reviewed "$REVIEWED" --out "$KW/kclasses.json"
stage=structors
step structors --xnuprelink "$XP" --kernelcache "$INPUT" --native "$KW/native.macho" --map "$KW/match.map.json" \
	--reviewed "$REVIEWED" --classes "$KW/kclasses.json" --out "$KW/structors.json"
stage=vtables
step vtables --xnuprelink "$XP" --kernelcache "$INPUT" --native "$KW/native.macho" --map "$KW/match.map.json" \
	--reviewed "$REVIEWED" --classes "$KW/kclasses.json" --also "$KW/structors.json" --weak "$KW/aligned-native.json" \
	--out "$KW/vtables.json"
timing align

stage=emit
progress 60 "Writing the kernel collection"
step emit --xnuprelink "$XP" --kernelcache "$INPUT" --original-kernelcache "$CACHE" \
	--native "$KW/native.macho" --map "$KW/match.map.json" --roots "$KW/select.json" --reviewed "$REVIEWED" \
	--aligned "$KW/kclasses.json" --aligned "$KW/vtables.json" --aligned "$KW/structors.json" --aligned "$KW/aligned-native.json" \
	--pairs "$PRE/pairs-$BUILD.json" --stubs "$PRE/stubs-$BUILD.json" --output "$KW/kernel.kc" --report "$KW/kernel.kc.prelink.json"
timing emit

stage=audit
progress 85 "Checking every kext import"
step audit --xnuprelink "$XP" --kernelcache "$CACHE" --collection "$KW/kernel.kc" \
	--pairs "$PRE/pairs-$BUILD.json" --stubs "$PRE/stubs-$BUILD.json" --reviewed "$REVIEWED" --report "$KW/kernel.kc.binds.json"
grep -E '^(audit|unresolved|record|wrote)' "$log" | sed 's/^/ASOFT: hosted27 /' || true
timing audit

# ---- 3. the chunk hash list the image set carries, and what the runner checks after the unpack
stage=hashes
progress 92 "Hashing the collection"
"$TOOL" image hashes "$KW/kernel.kc" "$KW/kernel.kc.hashes" > /dev/null 2>&1 || die 4 "the chunk hash list failed"
[ -s "$KW/kernel.kc" ] && [ -s "$KW/kernel.kc.hashes" ] || die 6 "an output is empty"
head -c 4 "$KW/kernel.kc" | od -An -tx1 | grep -q 'cf fa ed fe' || die 6 "kernel.kc is not a 64-bit Mach-O"
# a one-line summary of the audit report (the full report is 1.7 MB and not needed after this): the counts object's members as the report
# writes them, no newline. A report with no counts is a failure, not a 1.7 MB "summary".
counts=$(tr -d '\n ' < "$KW/kernel.kc.binds.json" | grep -o '"counts":{[^}]*}' | head -n 1 | sed 's/^"counts":{\(.*\)}$/\1/') || counts=
[ -n "$counts" ] && [ "${#counts}" -le 200 ] || die 6 "the audit report has no counts"
printf '%s' "$counts" > "$KW/kernel.kc.binds.summary"
stage=sums
(cd "$KW" && sha256sum kernel.kc kernel.kc.hashes kernel.kc.binds.summary) > "$KW/sums.txt" || die 6 "sums.txt"
cat "$KW/sums.txt"
timing hashes

stage=done
progress 100 "Done"
echo "ASOFT: hosted27 ok: kernel.kc $(stat -c %s "$KW/kernel.kc") bytes, $(cut -c1-16 "$KW/sums.txt" | head -1), audit $(cat "$KW/kernel.kc.binds.summary")"
