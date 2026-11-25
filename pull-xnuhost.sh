#!/bin/bash
# The hosted XNU mode's engine (xnuhost, iOS 27 without root) and its audio helper into the debug build's jniLibs:
#   bash pull-xnuhost.sh [path of libxnuhost.so]
# The default is the K2 build (D:\asoft-android\tmp-k2, made by D:\asoft-android\k2\build-k2.sh from the k2-overlay branch of my copy of the
# OneiOS sources): libxnuhost.so and liboneiosaudio.so beside it. The SHA-256 of each must be the one app/src/main/assets/hosted/runtime.json
# records (engine, audio_helper). The files are gitignored. A debug build always carries them; a release only when it is built with
# -PasoftOneios (app/build.gradle): OneiOS's tree has no licence file yet, so whoever builds a release to publish decides. No commit
# carries them.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-/d/asoft-android/tmp-k2/jniLibs/arm64-v8a/libxnuhost.so}
HELPER=$(dirname "$SRC")/liboneiosaudio.so
OUT=$HERE/app/src/debug/jniLibs/arm64-v8a
JSON=$HERE/app/src/main/assets/hosted/runtime.json
want() { python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["sha256"])' "$JSON" "$1"; }
check() {
    local file=$1 key=$2 got
    got=$(sha256sum "$file" | cut -d' ' -f1)
    if [ "$(want "$key")" != "$got" ]; then
        echo "pull-xnuhost: $file is $got, runtime.json ($key) records $(want "$key")" >&2
        exit 1
    fi
}
check "$SRC" engine
check "$HELPER" audio_helper
mkdir -p "$OUT"
cp "$SRC" "$OUT/libxnuhost.so"
cp "$HELPER" "$OUT/liboneiosaudio.so"
ls -l "$OUT/libxnuhost.so" "$OUT/liboneiosaudio.so"
echo "$(want engine)  libxnuhost.so"
echo "$(want audio_helper)  liboneiosaudio.so"
