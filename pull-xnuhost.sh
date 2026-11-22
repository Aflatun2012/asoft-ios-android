#!/bin/bash
# The hosted XNU mode's engine (xnuhost, iOS 27 without root) into the debug build's jniLibs:
#   bash pull-xnuhost.sh [path of libxnuhost.so]
# The default is the test app's copy (D:\asoft-android\tmp-rootless\xhprobe), built by its build-xnuhost.sh from my copy of
# the OneiOS sources. Its SHA-256 must be the one app/src/main/assets/hosted/runtime.json records. The file is
# gitignored and goes into debug builds only: there is no licence for OneiOS's tree yet, so no release APK and no
# commit carries it.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-/d/asoft-android/tmp-rootless/xhprobe/app/src/main/jniLibs/arm64-v8a/libxnuhost.so}
OUT=$HERE/app/src/debug/jniLibs/arm64-v8a
JSON=$HERE/app/src/main/assets/hosted/runtime.json
WANT=$(python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["engine"]["sha256"])' "$JSON")
GOT=$(sha256sum "$SRC" | cut -d' ' -f1)
if [ "$WANT" != "$GOT" ]; then
    echo "pull-xnuhost: $SRC is $GOT, runtime.json records $WANT" >&2
    exit 1
fi
mkdir -p "$OUT"
cp "$SRC" "$OUT/libxnuhost.so"
ls -l "$OUT/libxnuhost.so"
echo "$GOT  libxnuhost.so"
