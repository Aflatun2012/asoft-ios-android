#!/bin/sh
# lib_lint.sh: reading the scripts' text for the format and lint tests (T-01 to T-05).
# POSIX sh; every function works on the scripts found through ASOFT_SCRIPTS and ASOFT_LAYER.

# script_files: the paths of the scripts that exist in scripts/ now (root, session, return, dev), one per line
script_files() {
  for _f in asoft_root.sh asoft_session.sh asoft_return.sh asoft_dev.sh; do
    if [ -f "$SCRIPTS/$_f" ]; then printf '%s\n' "$SCRIPTS/$_f"; fi
  done
}

# layer_text <script>: the text between the LAYER-BEGIN and LAYER-END lines (empty when there is no pair)
layer_text() {
  awk '/^# LAYER-BEGIN$/ { f = 1; next } /^# LAYER-END$/ { f = 0 } f' "$1"
}
# has_layer <script>: it has the pair of marker lines
has_layer() {
  grep -q '^# LAYER-BEGIN$' "$1" && grep -q '^# LAYER-END$' "$1"
}

# code_lines <script> [keep]: the code lines outside the layer block, numbered "n:text": comments cut off and,
# unless "keep" is given, the contents of '...' and "..." blanked (quote marks stay); quotes are followed across lines
code_lines() {
  awk -v keep="${2:-}" '
    BEGIN { blk = 0; q = 0 }
    /^# LAYER-BEGIN$/ { blk = 1; next }
    /^# LAYER-END$/ { blk = 0; next }
    blk { next }
    {
      line = $0; out = ""; n = length(line)
      for (i = 1; i <= n; i++) {
        c = substr(line, i, 1)
        if (q == 1) { if (c == "\047") { q = 0; out = out c } else if (keep != "") out = out c; continue }
        if (q == 2) {
          if (c == "\\") { if (keep != "") out = out c substr(line, i + 1, 1); i++; continue }
          if (c == "\"") { q = 0; out = out c } else if (keep != "") out = out c
          continue
        }
        if (c == "\\") { out = out c substr(line, i + 1, 1); i++; continue }
        if (c == "\047") { q = 1; out = out c; continue }
        if (c == "\"") { q = 2; out = out c; continue }
        if (c == "#" && (i == 1 || substr(line, i - 1, 1) ~ /[ \t]/)) break
        out = out c
      }
      if (out ~ /[^ \t]/) print NR ":" out
    }' "$1"
}

# command_words <script>: for every simple command of the code outside the layer block "n:first word [second word]"
# (assignments, if/then/do/else/!, env and nice with their options, command/nohup, timeout N cut off; a command that
# is a variable, "" or a busybox gives its next word too; the word is cut to its last path segment)
command_words() {
  code_lines "$1" | awk '
    {
      split($0, a, ":"); ln = a[1]; s = substr($0, length(ln) + 2)
      gsub(/\$\(/, "\n", s); gsub(/[;&|(){}`]/, "\n", s)
      m = split(s, F, "\n")
      for (j = 1; j <= m; j++) {
        f = F[j]
        k = split(f, W, /[ \t]+/); i = 1
        while (i <= k && W[i] == "") i++
        while (i <= k) {
          w = W[i]
          if (w ~ /^(env|nice)$/) {
            # options of the wrapper come off with it: env -i kill 1, env -u X kill 1, nice -n 5 kill 1
            i++
            while (i <= k && (W[i] == "" || W[i] ~ /^-/)) {
              opt = W[i]; i++
              if ((opt == "-n" || opt == "-u" || opt == "-C" || opt == "-S") && i <= k) i++
            }
            continue
          }
          if (w ~ /^(if|then|do|else|elif|while|until|!|command|nohup)$/) { i++; continue }
          if (w == "timeout" && i < k) { i += 2; continue }
          if (w ~ /^[A-Za-z_][A-Za-z0-9_]*=/) { i++; continue }
          break
        }
        if (i > k) continue
        w = W[i]; x = ""
        if (w ~ /^\$/ || w == "\"\"" || w ~ /(^|\/)busybox$/) { x = W[i + 1]; if (x == "--") x = W[i + 2] }
        sub(/.*\//, "", w); sub(/.*\//, "", x)
        print ln ":" w (x != "" ? " " x : "")
      }
    }'
}

# banned_commands: the commands that may only be called inside the layer block (R-9.4)
banned_commands() {
  printf '%s\n' setprop resetprop kill mount umount sleep reboot nsenter unshare setsid renice sync vdc wifictl
}

# lint_layer_calls <script>: lines that call a banned command outside the layer block, as "n:text". It also sees an
# acting command behind env with options, behind nice, inside the text of eval, and as an applet of the busybox
# written as a word (busybox mount).
lint_layer_calls() {
  banned_commands > "$TW/banned"
  command_words "$1" | awk -v bf="$TW/banned" '
    BEGIN { while ((getline l < bf) > 0) B[l] = 1 }
    {
      split($0, a, ":"); rest = substr($0, length(a[1]) + 2); split(rest, w, " ")
      if (w[1] in B) print $0
      else if ((rest ~ /^[$]/ || w[1] == "\"\"" || w[1] == "busybox") && (w[2] in B)) print $0
    }'
  # an acting command behind exec, as an argument of xargs, or inside the text of sh -c "..."
  code_lines "$1" keep | awk -v bf="$TW/banned" '
    BEGIN { while ((getline l < bf) > 0) B[l] = 1 }
    {
      ln = $0; sub(/:.*/, "", ln); s = substr($0, length(ln) + 2)
      n = split(s, T, /[^A-Za-z0-9_]+/)
      for (i = 1; i <= n; i++) {
        if (!(T[i] in B)) continue
        if (s ~ ("(^|[^A-Za-z0-9_])exec[ \t]+(env[ \t]+(-[A-Za-z]+[ \t]+)*([A-Za-z_][A-Za-z0-9_]*=[^ \t]*[ \t]+)*)?" T[i] "([ \t]|$)")) { print ln ":exec " T[i]; break }
        if (s ~ ("xargs[ \t]+(-[^ \t]+[ \t]+([0-9]+[ \t]+)?)*" T[i] "([ \t]|$)")) { print ln ":xargs " T[i]; break }
      }
      # an acting command inside the text of eval
      if (match(s, /(^|[ \t;&|(])eval[ \t]/)) {
        rest = substr(s, RSTART + RLENGTH)
        m = split(rest, V, /[^A-Za-z0-9_]+/)
        for (i = 1; i <= m; i++) if (V[i] in B) { print ln ":eval " V[i]; break }
      }
      if (match(s, /-c[ \t]+["\047]/)) {
        rest = substr(s, RSTART + RLENGTH)
        m = split(rest, U, /[^A-Za-z0-9_]+/)
        for (i = 1; i <= m; i++) if (U[i] in B) { print ln ":sh -c " U[i]; break }
      }
    }'
  # date +%s outside the layer (time comes from now)
  code_lines "$1" keep | grep -E "date[[:space:]]+[\"']?\\+%s" | sed 's/^/date: /'
  # writes to /sys /proc /dev nodes by redirection (they go through a_write)
  code_lines "$1" keep | grep -E ">>?[[:space:]]*[\"']?(\\\$TR|\\\$\\{TR\\})?/(sys|proc|dev)/" | grep -Ev '/dev/null' | sed 's/^/node write: /'
  return 0
}

# lint_forbidden <script>: R-1.5 / T-04 findings as "n:what"
lint_forbidden() {
  code_lines "$1" | awk '
    function bad(w) { print ln ":" w }
    {
      split($0, a, ":"); ln = a[1]; s = substr($0, length(ln) + 2)
      if (s ~ /echo[ \t]+-[ne]/) bad("echo -n/-e")
      if (s ~ /\[\[/) bad("[[")
      if (s ~ /(^|[^A-Za-z0-9_])local[ \t]/) bad("local")
      if (s ~ /[A-Za-z_][A-Za-z0-9_]*=\(/) bad("array")
      if (s ~ /[<>]\(/) bad("process substitution")
      if (s ~ /<<</) bad("here-string")
      if (s ~ /&>/ || s ~ /\|&/) bad("&> or |&")
      if (s ~ /\$\{[^}]*(\/\/|:[0-9])/) bad("bash parameter expansion")
      if (s ~ /\$\047/) bad("dollar quote string")
      if (s ~ /^[ \t]*function[ \t]/) bad("function keyword")
      if (s ~ /(^|[ \t;])(source|let|declare|typeset|select)[ \t]/) bad("bash keyword")
      if (s ~ /\$(RANDOM|BASHPID|EPOCHSECONDS|SECONDS)([^A-Za-z0-9_]|$)/) bad("bash variable")
      if (s ~ /\[[^]]*==/) bad("== in test")
    }'
  # a special builtin with a redirection (also after && || ;)
  code_lines "$1" | awk '
    {
      split($0, a, ":"); ln = a[1]; s = substr($0, length(ln) + 2)
      gsub(/\$\(/, "\n", s); gsub(/[;|&(){}`]/, "\n", s)
      m = split(s, F, "\n")
      for (j = 1; j <= m; j++) {
        k = split(F[j], W, /[ \t]+/); i = 1
        while (i <= k && W[i] == "") i++
        while (i <= k && (W[i] ~ /^(if|then|do|else|elif|while|until|!)$/ || W[i] ~ /^[A-Za-z_][A-Za-z0-9_]*=/)) i++
        if (i > k) continue
        w = W[i]
        if (w !~ /^(:|\.|eval|exec|set|shift|unset|trap)$/) continue
        if (F[j] !~ /[<>]/) continue
        if (w == "exec" && (F[j] ~ /3</ || F[j] ~ /setsid/ || F[j] ~ /asoft_return/)) continue
        print ln ":special builtin " w " with a redirection"
      }
    }'
  # tr reading straight from /proc (R-1.6.5)
  code_lines "$1" keep | grep -E "tr[^|]*<[[:space:]]*[\"']?[^ ]*/proc/" | sed 's/^/tr from proc: /'
  lint_arith "$1"
  return 0
}

# lint_arith <script>: R-1.6.1. Shell arithmetic is for small counters only. Every $(( )) whose text contains a
# multiplication (*) or a name that stands for a size, a time in milliseconds or a block count (ms, size, sz,
# bytes, blocks, free, clock, mib, kib; a name counts when it is one of the words between non-letters, case
# ignored) is reported as "n:arithmetic ...". Epoch seconds and counters are fine.
lint_arith() {
  code_lines "$1" keep | awk '
    {
      ln = $0; sub(/:.*/, "", ln); s = substr($0, length(ln) + 2)
      pos = 1
      while ((i = index(substr(s, pos), "$((")) > 0) {
        st = pos + i + 2; d = 2; e = st
        while (e <= length(s) && d > 0) {
          c = substr(s, e, 1)
          if (c == "(") d++; else if (c == ")") d--
          e++
        }
        t = substr(s, st, e - st - 2)
        if (t ~ /[*]/) print ln ":arithmetic with * in $((" t "))"
        else if (tolower(t) ~ /(^|[^a-z])(ms|size|sz|bytes|blocks|free|clock|mib|kib)([^a-z]|$)/) print ln ":arithmetic on a size or a time in ms: $((" t "))"
        pos = e
      }
    }'
}
