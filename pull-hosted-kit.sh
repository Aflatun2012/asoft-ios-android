#!/bin/bash
# The hosted XNU setup's helper files (the "kit": OneiOS's hook scripts and the iOS binaries built from its tree, one tar)
# into the debug build's assets:
#   bash pull-hosted-kit.sh [path of hosted27-kit-24A446.tar]
# The kit step then takes the tar from the APK instead of a download (PhoneSetupHosted.kitAsset), checked against the same
# pins. Its size and SHA-256 must be the ones setup/hosted27.json pins. The file is gitignored and goes into debug builds
# only: there is no licence for OneiOS's tree yet, so no release APK and no commit carries it (as with pull-xnuhost.sh).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
JSON=$HERE/setup/hosted27.json
NAME=$(python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["kit"]["url"].rsplit("/", 1)[1])' "$JSON")
WANT=$(python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["kit"]["sha256"])' "$JSON")
SRC=${1:-/d/asoft-android/tmp-hosted-setup/kit/$NAME}
OUT=$HERE/app/src/debug/assets/hosted
GOT=$(sha256sum "$SRC" | cut -d' ' -f1)
if [ "$WANT" != "$GOT" ]; then
    echo "pull-hosted-kit: $SRC is $GOT, hosted27.json pins $WANT" >&2
    exit 1
fi
mkdir -p "$OUT"
cp "$SRC" "$OUT/$NAME"
ls -l "$OUT/$NAME"
echo "$GOT  $NAME"
