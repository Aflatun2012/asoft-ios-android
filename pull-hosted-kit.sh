#!/bin/bash
# The hosted XNU setup's two kits into a debug build's assets (app/src/debug/assets/hosted):
#   bash pull-hosted-kit.sh [path of hosted27-kit-24A446.tar] [path of hosted27-kernel-kit-24A446.tar]
# The helper kit (OneiOS's hook scripts and the iOS binaries built from its tree, one tar) and the kernel kit (the hosted
# layer the phone builds the kernel collection with). The kit steps then take each tar from the APK instead of a download
# (PhoneSetupHosted.kitAsset, kernelKitAsset), checked against the same pins: their size and SHA-256 must be the ones
# setup/hosted27.json pins. The files are gitignored and go into debug builds only: a release does not carry them (most people
# never set iOS 27 up), its setup downloads them from the urls setup/hosted27.json pins.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
JSON=$HERE/setup/hosted27.json
OUT=$HERE/app/src/debug/assets/hosted
pin() {
    python -I -c 'import json,sys; k=json.load(open(sys.argv[1]))[sys.argv[2]]; k=k.get("kit", k); print(k[sys.argv[3]])' "$JSON" "$1" "$2"
}
take() {
    local key=$1 src=$2 name=$3 want got
    want=$(pin "$key" sha256)
    got=$(sha256sum "$src" | cut -d' ' -f1)
    if [ "$want" != "$got" ]; then
        echo "pull-hosted-kit: $src is $got, hosted27.json pins $want for $key" >&2
        exit 1
    fi
    mkdir -p "$OUT"
    cp "$src" "$OUT/$name"
    ls -l "$OUT/$name"
    echo "$got  $name"
}
NAME=$(pin kit url | sed 's#.*/##')
KNAME=$(pin kernelKit url | sed 's#.*/##')
take kit "${1:-/d/asoft-android/tmp-hosted-setup/kit/$NAME}" "$NAME"
take kernelKit "${2:-/d/asoft-android/tmp-hosted-kernel/wifi-ts-btn/$KNAME}" "$KNAME"
