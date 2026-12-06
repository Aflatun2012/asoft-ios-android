#!/bin/bash
# iOS 27's GPU plug-in (the Metal add-on laid beside the kernel, HostedAddon) into app/src/oneios/assets/hosted, which every build carries:
#   bash pull-gpuaddon.sh [path of kernel.kc.gpuaddon]
# The default is the candidate built on the PC (D:\asoft-android\tmp-oneios-sync\metal\phone-ready\cand0). Its SHA-256 must be the one
# app/src/main/assets/hosted/runtime.json records (gpu_addon). The file is gitignored: no commit carries it, every APK does (app/build.gradle).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-/d/asoft-android/tmp-oneios-sync/metal/phone-ready/cand0/kernel.kc.gpuaddon}
OUT=$HERE/app/src/oneios/assets/hosted
JSON=$HERE/app/src/main/assets/hosted/runtime.json
want=$(python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["gpu_addon"]["sha256"])' "$JSON")
got=$(sha256sum "$SRC" | cut -d' ' -f1)
if [ "$want" != "$got" ]; then
    echo "pull-gpuaddon: $SRC is $got, runtime.json (gpu_addon) records $want" >&2
    exit 1
fi
mkdir -p "$OUT"
cp "$SRC" "$OUT/kernel.kc.gpuaddon"
ls -l "$OUT/kernel.kc.gpuaddon"
echo "$want  kernel.kc.gpuaddon"
