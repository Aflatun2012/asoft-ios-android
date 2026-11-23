#!/system/bin/sh
# Stub session script for the root script's tests (the real one is written elsewhere).
# Every call is recorded in $ASOFT_TEST_ROOT/.asoft/stub_calls as "<mode> <args> | ASOFT_APP=<v> ASOFT_ACK=<v> PWD..".
# --preflight answers what the fixture .asoft/stub_preflight says (first word, then the text):
#   pass (default)  refuse <text>  failed <text>  silent (no closing line)  noisy (junk lines around a pass)
#   long (a step, a result and a closing line of 700 characters each)
D=$ASOFT_TEST_ROOT/.asoft
printf '%s | ASOFT_APP=%s ASOFT_ACK=%s\n' "$*" "${ASOFT_APP-unset}" "${ASOFT_ACK-unset}" >> "$D/stub_calls"
case $1 in
  --preflight)
    mode=pass
    text=
    if [ -f "$D/stub_preflight" ]; then read -r mode text < "$D/stub_preflight"; fi
    case $mode in
      refuse) printf '@@REFUSED %s\n' "$text"; exit 2 ;;
      failed) printf '@@FAILED %s\n' "$text"; exit 4 ;;
      silent) printf '@@RESULT preflight stub\n'; exit 0 ;;
      long)
        text=$(awk 'BEGIN { for (i = 0; i < 700; i++) printf "x" }')
        printf '@@STEP %s\n@@RESULT %s\n@@OK preflight %s\n' "$text" "$text" "$text"
        exit 0 ;;
      noisy) printf 'junk before\n@@RESULT preflight stub\r\n| a row\n@@OK preflight\nafter the closing line\n'; exit 0 ;;
    esac
    printf '@@RESULT preflight model STUB device stub soc STUB\n'
    printf '@@RESULT preflight xnuhost %s abi %s render %s\n' "$2" "$3" "$4"
    printf '@@OK preflight\n'
    exit 0
    ;;
  --session)
    printf 'stub session %s\n' "$*"
    exit 0
    ;;
esac
printf 'stub session: unknown mode\n'
exit 3
