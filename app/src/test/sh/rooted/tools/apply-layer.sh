#!/bin/sh
# apply-layer.sh <script>
# Replace the text between the lines "# LAYER-BEGIN" and "# LAYER-END" of ONE script
# with scripts/layer.inc (or the file named by ASOFT_LAYER). The two marker lines stay.
# POSIX sh; works in WSL and in Git Bash.

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "usage: apply-layer.sh <script>" >&2
  exit 3
fi
script=$1
here=$(cd "$(dirname "$0")" && pwd)
layer=${ASOFT_LAYER:-$here/../scripts/layer.inc}
if [ ! -f "$layer" ]; then
  echo "apply-layer: no layer file $layer" >&2
  exit 3
fi
nb=$(grep -c '^# LAYER-BEGIN$' "$script")
ne=$(grep -c '^# LAYER-END$' "$script")
if [ "$nb" != 1 ] || [ "$ne" != 1 ]; then
  echo "apply-layer: $script needs exactly one '# LAYER-BEGIN' and one '# LAYER-END' line" >&2
  exit 3
fi
new=$script.layer-new
awk -v inc="$layer" '
  /^# LAYER-BEGIN$/ { print; while ((getline l < inc) > 0) print l; close(inc); skip = 1; next }
  /^# LAYER-END$/ { skip = 0 }
  !skip { print }
' "$script" > "$new" || { rm -f "$new"; exit 4; }
# write into the existing file so its mode stays
cat "$new" > "$script" || { rm -f "$new"; exit 4; }
rm -f "$new"
exit 0
