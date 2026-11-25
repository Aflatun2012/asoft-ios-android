#!/system/bin/sh
# Stub return script for the root script's tests: records "<who>" in $ASOFT_TEST_ROOT/.asoft/stub_return_calls.
D=$ASOFT_TEST_ROOT/.asoft
printf '%s\n' "$*" >> "$D/stub_return_calls"
exit 0
