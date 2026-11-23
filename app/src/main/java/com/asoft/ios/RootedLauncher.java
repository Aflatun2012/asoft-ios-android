package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The root script of the rooted mode (assets/rooted/oneios_root.sh) and its launcher. Every root command of the mode
 * is `su -c "<launcher>"`: a fixed text with only the verb's arguments, the script's SHA-256 and its length filled in
 * (what the app holds as the script is what root runs, or nothing runs). The launcher runs `$STAGE/bin/oneios_root.sh`
 * only when the stage, its `bin` and the script are root's and the script has the app's hash; `status` and `begin`
 * may first install it there from su's stdin. `status` on a phone without a stage answers without making one.
 *
 * The launcher's checks and the verbs' argument rules are those of OneOS's launcher (Apache-2.0, see
 * ROOTED-MODE-CREDITS.md), with `remove` (deleting the stage), the hardware checks and the boot screen files left out.
 * Pure (RootedLauncherTest).
 */
final class RootedLauncher {
    private RootedLauncher() {}

    static final String ASSET = "rooted/oneios_root.sh";
    static final String STAGE = "/data/local/tmp/oneios";

    /** The session scripts root stages beside the runtime and the image set (assets/rooted). */
    static final List<String> SESSION_SCRIPTS = Arrays.asList("oneios_switch.sh", "oneios_return.sh");

    /** The boot screen's one input, staged with them: one line, the path of this app's apk (RootedBootScreen runs out of it). */
    static final String BOOT_PATH = "rooted_boot.path";
    static final List<String> SESSION_FILES = Arrays.asList("oneios_switch.sh", "oneios_return.sh", BOOT_PATH);

    enum Stdin { NONE, SCRIPT, DATA }

    enum Verb {
        STATUS("status", Stdin.SCRIPT),
        BEGIN("begin", Stdin.SCRIPT),
        RECEIVE("receive", Stdin.DATA),
        SCRIPT("script", Stdin.DATA),
        FINISH("finish", Stdin.NONE),
        SWITCH("switch", Stdin.NONE),
        /** Back to One UI: runs oneios_return.sh; nothing happens without an open session. */
        RETURN("return", Stdin.NONE),
        /** Read only: the session logs in the stage, each with its size, time and last lines. */
        LOGS("logs", Stdin.NONE),
        /** Read only: up to 1 MiB of one log, whole lines, ending at a byte offset (0 = the file's end). */
        LOGFILE("logfile", Stdin.NONE);

        final String word;
        final Stdin stdin;

        Verb(String word, Stdin stdin) {
            this.word = word;
            this.stdin = stdin;
        }
    }

    /** What the launcher's checks look at: the phone, or a fake root in the tests. */
    static final class Layout {
        final String stage, sh, proc, uid, owner;

        Layout(String stage, String sh, String proc, String uid, String owner) {
            this.stage = stage;
            this.sh = sh;
            this.proc = proc;
            this.uid = uid;
            this.owner = owner;
        }

        static final Layout PHONE = new Layout(STAGE, "/system/bin/sh", "/proc", "0", "0:0");
    }

    /**
     * The render sizes the switch takes as its optional third argument (xnuhost's `render=`): full, the panel's own pixels
     * at @3x, or fast, two thirds of them per side at @2x (the same points), which the display helper scales up to the panel.
     */
    static final List<String> RENDERS = Arrays.asList("full", "fast");

    /** The render size the next switch uses for a kept setting: the setting when it is one of [RENDERS], anything else is full. */
    static String render(String kept) {
        return kept != null && RENDERS.contains(kept) ? kept : RENDERS.get(0);
    }

    static final long LOG_CHUNK_MAX = 1048576;

    /** The switch's optional fourth argument: the watcher's limit, in seconds, for the guest's "ready" (600 without one). */
    static final int RETURN_MIN = 30, RETURN_MAX = 600;

    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._+,/-]{0,199}$");
    private static final Pattern DEC = Pattern.compile("^[0-9]{1,18}$");
    private static final Pattern HEX64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern WORD = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$");
    private static final Pattern FORMATS = Pattern.compile("^[0-9]{1,4}(,[0-9]{1,4}){0,15}$");
    private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._+-]*$");
    private static final Pattern PATH = Pattern.compile("^/[A-Za-z0-9._/-]+$");
    private static final Pattern NUMBER = Pattern.compile("^[0-9]{1,10}$");
    private static final Pattern OWNER = Pattern.compile("^[0-9]{1,10}:[0-9]{1,10}$");

    /** A relative path of plain segments (what root's `receive` accepts). */
    static boolean validPath(String path) {
        if (path.isEmpty() || path.length() > 200 || path.contains("..")) {
            return false;
        }
        for (String seg : path.split("/", -1)) {
            if (!SEGMENT.matcher(seg).matches()) {
                return false;
            }
        }
        return true;
    }

    /** The ids of the session logs `logfile` takes. */
    static boolean validLogId(String id) {
        switch (id) {
            case "session":
            case "switch":
            case "return":
            case "display":
            case "feeder":
                return true;
            default:
                return id.matches("^xnuhost-[0-9]{1,18}$");
        }
    }

    /** Problems with these arguments for @verb; empty = the launcher may carry them. */
    static List<String> problems(Verb verb, List<String> args) {
        List<String> p = new ArrayList<>();
        for (String a : args) {
            if (!TOKEN.matcher(a).matches()) {
                p.add("argument '" + cut(a) + "' is not a plain word");
            }
        }
        switch (verb) {
            case STATUS:
            case RETURN:
            case LOGS:
                need(verb, args, 0, p);
                break;
            case LOGFILE:
                need(verb, args, 3, p);
                if (args.size() > 0 && !validLogId(args.get(0))) {
                    p.add("logfile: '" + cut(args.get(0)) + "' is not a session log");
                }
                arg(verb, args, 1, DEC, "an offset", p);
                if (args.size() > 2) {
                    long n = DEC.matcher(args.get(2)).matches() ? Long.parseLong(args.get(2)) : 0;
                    if (n < 1 || n > LOG_CHUNK_MAX) {
                        p.add("logfile: 1 to " + LOG_CHUNK_MAX + " bytes a call");
                    }
                }
                break;
            case BEGIN:
                need(verb, args, 1, p);
                kind(verb, args, 0, p);
                break;
            case RECEIVE:
                need(verb, args, 5, p);
                kind(verb, args, 0, p);
                if (args.size() > 1 && !validPath(args.get(1))) {
                    p.add("receive: '" + cut(args.get(1)) + "' is not a plain relative path");
                }
                arg(verb, args, 2, DEC, "a size", p);
                arg(verb, args, 3, HEX64, "a SHA-256", p);
                if (args.size() > 4 && !args.get(4).equals("0644") && !args.get(4).equals("0755")) {
                    p.add("receive: mode '" + cut(args.get(4)) + "'");
                }
                break;
            case SCRIPT:
                need(verb, args, 3, p);
                if (args.size() > 0 && !SESSION_FILES.contains(args.get(0))) {
                    p.add("script: '" + cut(args.get(0)) + "' is not a session script");
                }
                arg(verb, args, 1, DEC, "a size", p);
                arg(verb, args, 2, HEX64, "a SHA-256", p);
                break;
            case FINISH:
                String kind = args.isEmpty() ? "" : args.get(0);
                if (kind.equals("runtime")) {
                    need(verb, args, 7, p);
                    arg(verb, args, 1, DEC, "a file count", p);
                    arg(verb, args, 2, WORD, "a version", p);
                    arg(verb, args, 3, DEC, "a session ABI", p);
                    if (args.size() > 4 && !validPath(args.get(4))) {
                        p.add("finish: '" + cut(args.get(4)) + "' is not a plain relative path");
                    }
                    arg(verb, args, 5, FORMATS, "a list of image formats", p);
                    if (args.size() > 6 && !args.get(6).equals("0") && !args.get(6).equals("1")) {
                        p.add("finish: placeholder is 0 or 1");
                    }
                } else if (kind.equals("image")) {
                    need(verb, args, 5, p);
                    arg(verb, args, 1, DEC, "a file count", p);
                    arg(verb, args, 2, DEC, "a format", p);
                    arg(verb, args, 3, WORD, "a version", p);
                    arg(verb, args, 4, WORD, "a build", p);
                } else {
                    p.add("finish: runtime or image");
                }
                break;
            case SWITCH:
                if (args.size() < 2 || args.size() > 4) {
                    p.add("switch takes 2 to 4 arguments, got " + args.size());
                }
                arg(verb, args, 0, DEC, "a versionCode", p);
                if (args.size() > 1 && !args.get(1).equals("0") && !args.get(1).equals("1")) {
                    p.add("switch: the tick is 0 or 1");
                }
                if (args.size() > 2 && !RENDERS.contains(args.get(2))) {
                    p.add("switch: the render size is full or fast");
                }
                if (args.size() > 3) {
                    long n = DEC.matcher(args.get(3)).matches() ? Long.parseLong(args.get(3)) : 0;
                    if (n < RETURN_MIN || n > RETURN_MAX) {
                        p.add("switch: the return limit is " + RETURN_MIN + " to " + RETURN_MAX + " seconds");
                    }
                }
                break;
            default:
                break;
        }
        return p;
    }

    private static String cut(String s) {
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static void need(Verb verb, List<String> args, int n, List<String> p) {
        if (args.size() != n) {
            p.add(verb.word + " takes " + n + " arguments, got " + args.size());
        }
    }

    private static void arg(Verb verb, List<String> args, int i, Pattern re, String what, List<String> p) {
        if (i < args.size() && !re.matcher(args.get(i)).matches()) {
            p.add(verb.word + ": '" + cut(args.get(i)) + "' is not " + what);
        }
    }

    private static void kind(Verb verb, List<String> args, int i, List<String> p) {
        if (i < args.size() && !args.get(i).equals("runtime") && !args.get(i).equals("image")) {
            p.add(verb.word + ": '" + cut(args.get(i)) + "' is not runtime or image");
        }
    }

    /** The launcher text for `su -c`; @sha256 and @bytes are those of the script inside the app. */
    static String launcher(Verb verb, List<String> args, String sha256, long bytes, Layout layout) {
        List<String> p = problems(verb, args);
        if (!p.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", p));
        }
        if (!HEX64.matcher(sha256).matches()) {
            throw new IllegalArgumentException("bad script hash");
        }
        if (bytes < 1 || bytes > 1_048_576) {
            throw new IllegalArgumentException("bad script size");
        }
        for (String v : new String[] {layout.stage, layout.sh, layout.proc}) {
            if (!PATH.matcher(v).matches()) {
                throw new IllegalArgumentException("bad path " + v);
            }
        }
        if (!NUMBER.matcher(layout.uid).matches() || !OWNER.matcher(layout.owner).matches()) {
            throw new IllegalArgumentException("bad owner");
        }
        List<String> words = new ArrayList<>();
        words.add(verb.word);
        words.addAll(args);
        return TEMPLATE
                .replace("@ARGS@", String.join(" ", words))
                .replace("@STAGE@", layout.stage)
                .replace("@SH@", layout.sh)
                .replace("@PROC@", layout.proc)
                .replace("@UID@", layout.uid)
                .replace("@OWNER@", layout.owner)
                .replace("@SHA@", sha256)
                .replace("@LEN@", Long.toString(bytes));
    }

    static String launcher(Verb verb, List<String> args, String sha256, long bytes) {
        return launcher(verb, args, sha256, bytes, Layout.PHONE);
    }

    // Adapted from OneOS's OneiosRoot.TEMPLATE (Apache-2.0): without the `remove` verb.
    static final String TEMPLATE = """
umask 077
set -- @ARGS@
S=@STAGE@
F=$S/bin/oneios_root.sh
W=@SHA@
mine() {
    [ -L "$1" ] && return 1
    [ -e "$1" ] || return 1
    case "$(stat -c '%u %A' "$1" 2>/dev/null)" in
        "@UID@ "?????w*|"@UID@ "????????w*) return 1 ;;
        "@UID@ "*) return 0 ;;
    esac
    return 1
}
if mine "$S" && mine "$S/bin" && mine "$F" && [ "$(sha256sum "$F" 2>/dev/null | cut -d' ' -f1)" = "$W" ]; then
    exec @SH@ "$F" "$@"
fi
case "$1" in
    status)
        if [ ! -e "$S" ] && [ ! -L "$S" ]; then
            echo "@@RESULT stage none"
            echo "@@OK status"
            exit 0
        fi
        ;;
    begin) ;;
    *)
        echo "@@REFUSED the root script is not in the stage, or it changed: open the rooted mode again"
        exit 2
        ;;
esac
for m in @PROC@/1/mountinfo @PROC@/self/mountinfo; do
    awk '$5 == "/" { f = 1 } END { exit !f }' "$m" 2>/dev/null || { echo "@@REFUSED could not read $m"; exit 2; }
done
if awk -v s="$S" '$5 == s || index($5, s "/") == 1 { f = 1 } END { exit !f }' @PROC@/1/mountinfo @PROC@/self/mountinfo; then
    echo "@@REFUSED something is mounted in the stage - restart the phone first"
    exit 2
fi
if [ -L "$S" ] || { [ -e "$S" ] && [ ! -d "$S" ]; }; then
    echo "@@REFUSED $S is not a folder"
    exit 2
fi
[ -d "$S" ] || mkdir "$S" || { echo "@@FAILED could not make the stage"; exit 4; }
chown @OWNER@ "$S" && chmod 0700 "$S" || { echo "@@FAILED could not make the stage root's"; exit 4; }
if [ -e "$S/bin" ] || [ -L "$S/bin" ]; then
    if [ -L "$S/bin" ] || [ ! -d "$S/bin" ] || ! mine "$S/bin"; then
        mv "$S/bin" "$S/bin.old-$(date +%s)-$$" || { echo "@@FAILED could not move the old bin aside"; exit 4; }
    fi
fi
[ -d "$S/bin" ] || mkdir "$S/bin" || { echo "@@FAILED could not make the stage's bin"; exit 4; }
chown @OWNER@ "$S/bin" && chmod 0700 "$S/bin" || { echo "@@FAILED could not make bin root's"; exit 4; }
rm -f "$F.new"
head -c @LEN@ > "$F.new" || { rm -f "$F.new"; echo "@@FAILED could not write the root script"; exit 4; }
if [ "$(sha256sum "$F.new" 2>/dev/null | cut -d' ' -f1)" != "$W" ]; then
    rm -f "$F.new"
    echo "@@REFUSED the root script did not arrive intact"
    exit 2
fi
chown @OWNER@ "$F.new" && chmod 0700 "$F.new" && mv -f "$F.new" "$F" || { echo "@@FAILED could not install the root script"; exit 4; }
exec @SH@ "$F" "$@"
""";
}
