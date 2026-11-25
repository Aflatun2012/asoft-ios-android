#!/bin/bash
# The rooted (takeover) mode's helpers into the debug build: the display helper (its launcher, library and dex), the
# camera helper and the network script, built from the same OneiOS tree and commit as the engine
# (D:\asoft-android\tmp-rooted-k0\helpers\build-rooted-helpers.sh; k2-overlay bfdc036c: runtime/display,
# runtime/bridges/camera and runtime/bridges/net are unchanged up to 4ef4cd7, the tree they were built from).
#   bash pull-rooted-runtime.sh [folder of the build's out]
# The engine and the audio helper come with pull-xnuhost.sh. Like them these files are gitignored; a debug build always carries
# them, a release only with -PasoftOneios (no licence file for OneiOS's tree yet: app/build.gradle). The app lays them out for
# root as a runtime (RootedRuntime).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-/d/asoft-android/tmp-rooted-k0/helpers/out}
check() {
    local file=$1 want=$2 got
    got=$(sha256sum "$file" | cut -d' ' -f1)
    if [ "$want" != "$got" ]; then
        echo "pull-rooted-runtime: $file is $got, expected $want" >&2
        exit 1
    fi
}
check "$SRC/jniLibs/arm64-v8a/liboneiosdisplay.so" e2331fc3b8dbe142cd84313b860f59782c758ebe024719a1356532e3b9d93c4f
check "$SRC/jniLibs/arm64-v8a/liboneios-display.so" 690b54d40626a9579c92638ca15e23ed4cfa997a3e848741c8b25941e04483bd
check "$SRC/jniLibs/arm64-v8a/liboneioscamera.so" 8eab7c14096c757204da9cb0471360c8097370485ee257eb8072816160ebcbe3
check "$SRC/assets/rooted-runtime/oneios-display.dex" c1a9fe8c0992fa78c86797089bb39606988d4f863c9c3863f872c4964edec43d
check "$SRC/assets/rooted-runtime/oneios-net.sh" 9f04f164b5d701d831260d8e6f948c50fd3259163354e69ca6fd2c4cd3279d19
mkdir -p "$HERE/app/src/debug/jniLibs/arm64-v8a" "$HERE/app/src/debug/assets/rooted-runtime"
cp "$SRC/jniLibs/arm64-v8a/liboneiosdisplay.so" "$SRC/jniLibs/arm64-v8a/liboneios-display.so" \
    "$SRC/jniLibs/arm64-v8a/liboneioscamera.so" "$HERE/app/src/debug/jniLibs/arm64-v8a/"
cp "$SRC/assets/rooted-runtime/oneios-display.dex" "$SRC/assets/rooted-runtime/oneios-net.sh" \
    "$HERE/app/src/debug/assets/rooted-runtime/"
ls -l "$HERE/app/src/debug/jniLibs/arm64-v8a" "$HERE/app/src/debug/assets/rooted-runtime"
