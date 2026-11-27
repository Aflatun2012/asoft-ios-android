package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * What the app needs to call one verb of the rooted mode's root script: the verb table, the checks of every argument,
 * and the launcher text that is handed to {@code su -c}. This class is the boundary to a root shell: an argument that
 * is not exactly the shape the root script accepts is a problem, never repaired, and shell text is built only from
 * validated words and a fixed template. It is pure (no files, no Android, no processes). Covered by
 * {@code RootedLauncherTest}.
 */
final class RootedLauncher {
    private RootedLauncher() {}

    /** The root script, an asset of the app. */
    static final String ASSET = "rooted/asoft_root.sh";
    /** The launcher text of the specification's R-3.7, an asset of the app. */
    static final String TEMPLATE_ASSET = "rooted/asoft_launcher.sh.in";
    static final String STAGE = "/data/adb/asoft-ios";
    static final String SESSION_SCRIPT = "asoft_session.sh";
    static final String RETURN_SCRIPT = "asoft_return.sh";
    static final String BOOT_PATH = "boot.path";
    /** The stage file that names the app's data folder (R-14.4). */
    static final String APP_PATH = "app.path";
    /** The stage file with this phone's resolved port (PortConf): what the engine and the scripts read about the phone. */
    static final String PORT_CONF = "port.conf";
    /** The five names {@code put} takes, in that order. */
    static final List<String> PUT_NAMES =
            Collections.unmodifiableList(Arrays.asList(SESSION_SCRIPT, RETURN_SCRIPT, BOOT_PATH, APP_PATH, PORT_CONF));
    /** The only identity word {@code runtime} takes today (R-14.9). */
    static final String RUNTIME_IDENTITY = "none";
    /**
     * The start's word (R-4.7): "full" or "fast" (the render size), then ",hz60" (iOS is told the panel runs at 60 Hz),
     * ",fps" (the engine's frame counter) and ",cell" (iOS gets the phone's modem) when wanted, in that order. Every word
     * the scripts take.
     */
    static final List<String> RENDERS = Collections.unmodifiableList(Arrays.asList("full", "fast", "full,hz60", "fast,hz60",
            "full,fps", "fast,fps", "full,hz60,fps", "fast,hz60,fps", "full,cell", "fast,cell", "full,hz60,cell", "fast,hz60,cell",
            "full,fps,cell", "fast,fps,cell", "full,hz60,fps,cell", "fast,hz60,fps,cell"));
    static final int RETURN_MIN = 30;
    static final int RETURN_MAX = 600;

    private static final int BYTES_MAX = 1048576;
    private static final int BOOT_PATH_BYTES_MAX = 512;
    private static final int APP_PATH_BYTES_MAX = 64;
    private static final int PORT_CONF_BYTES_MAX = PortConf.MAX_BYTES;
    private static final String APP_DATA_PREFIX = "/data/data/";
    private static final String APP_PACKAGE = "com.asoft.ios";
    private static final String APP_PACKAGE_DEV = "com.asoft.ios.dev";
    private static final int WORD_MAX = 200;
    private static final int APK_PATH_MAX = 300;
    private static final String WORD_REST = "._+,/-";
    private static final String APK_PATH_CHARS = "._/=~+-";
    private static final String XNUHOST_SEGMENT_REST = "._+-";
    private static final String APK_PREFIX = "/data/app/";
    private static final String APK_MIDDLE = "/com.asoft.ios";
    private static final String APK_SUFFIX = "/base.apk";

    /** What the app feeds the {@code su} process: nothing, the root script itself (the launcher may install it), or the verb's payload. */
    enum Input { NOTHING, OWN_SCRIPT, PAYLOAD }

    /** The verbs of the root script; {@code word} is the verb as the script takes it. */
    enum Verb {
        SETUP("setup", Input.OWN_SCRIPT),
        STATUS("status", Input.OWN_SCRIPT),
        PUT("put", Input.PAYLOAD),
        PREFLIGHT("preflight", Input.NOTHING),
        START("start", Input.NOTHING),
        RETURN("return", Input.NOTHING),
        LOGS("logs", Input.NOTHING),
        LOGFILE("logfile", Input.NOTHING),
        /** {@code runtime none}: root copies the runtime the app carries into its stage (R-14.5). */
        RUNTIME("runtime", Input.NOTHING),
        /** Root hashes the app's image set (R-14.6): minutes. */
        IMAGE_LIST("image-list", Input.NOTHING),
        /** Root gives the Data store's files back to the app (R-14.8). */
        STORE_FIX("store-fix", Input.NOTHING);

        final String word;
        final Input input;

        Verb(String word, Input input) {
            this.word = word;
            this.input = input;
        }
    }

    /** What the launcher's checks look at: the phone, or a fake root in tests (the layout placeholders of R-3.7). */
    static final class Layout {
        static final Layout PHONE = new Layout(STAGE, "/system/bin/sh", "/proc", "0", "0:0");

        final String stage;
        final String sh;
        final String proc;
        final String uid;
        final String owner;

        Layout(String stage, String sh, String proc, String uid, String owner) {
            this.stage = stage;
            this.sh = sh;
            this.proc = proc;
            this.uid = uid;
            this.owner = owner;
        }
    }

    /** The start's word of these settings: the render size, the frame rate of 60, the frame counter and the modem. */
    static String screen(boolean fast, boolean hz60, boolean fps, boolean cell) {
        return (fast ? "fast" : "full") + (hz60 ? ",hz60" : "") + (fps ? ",fps" : "") + (cell ? ",cell" : "");
    }

    /** {@code kept} when it is one of {@link #RENDERS}, else "full". */
    static String render(String kept) {
        return kept != null && RENDERS.contains(kept) ? kept : "full";
    }

    /** The content rule of boot.path (R-4.6): a plain path, no "..", at most 300 characters, matching the apk glob. */
    static boolean validApkPath(String path) {
        if (path == null || path.length() > APK_PATH_MAX) {
            return false;
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (!isAlnum(c) && APK_PATH_CHARS.indexOf(c) < 0) {
                return false;
            }
        }
        if (path.contains("..")) {
            return false;
        }
        // The shell glob /data/app/*/com.asoft.ios*/base.apk, where each star may match anything, slashes included.
        if (!path.startsWith(APK_PREFIX) || !path.endsWith(APK_SUFFIX)) {
            return false;
        }
        if (path.length() < APK_PREFIX.length() + APK_MIDDLE.length() + APK_SUFFIX.length()) {
            return false;
        }
        String middle = path.substring(APK_PREFIX.length(), path.length() - APK_SUFFIX.length());
        return middle.contains(APK_MIDDLE);
    }

    /**
     * The content of the stage file app.path (R-14.4): {@code /data/data/<package>} and an LF, for this app's package
     * ({@code com.asoft.ios} or {@code com.asoft.ios.dev}); null for any other package name.
     */
    static byte[] appPathBytes(String packageName) {
        if (!APP_PACKAGE.equals(packageName) && !APP_PACKAGE_DEV.equals(packageName)) {
            return null;
        }
        return (APP_DATA_PREFIX + packageName + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** The engine file name rule (R-4.7, R-2.6): relative, segments of the file-name shape, no "..", at most 200 characters. */
    static boolean validXnuhost(String name) {
        if (name == null || name.isEmpty() || name.length() > WORD_MAX || name.contains("..")) {
            return false;
        }
        int start = 0;
        while (true) {
            int slash = name.indexOf('/', start);
            int end = slash < 0 ? name.length() : slash;
            if (!validSegment(name, start, end)) {
                return false;
            }
            if (slash < 0) {
                return true;
            }
            start = slash + 1;
        }
    }

    /** The ids of R-4.11: session, start, return, display, feeder, or xnuhost-1..18 digits. */
    static boolean validLogId(String id) {
        if (id == null) {
            return false;
        }
        if (id.equals("session") || id.equals("start") || id.equals("return") || id.equals("display")
                || id.equals("feeder")) {
            return true;
        }
        String prefix = "xnuhost-";
        return id.startsWith(prefix) && isDigits(id.substring(prefix.length()), 1, 18);
    }

    /** Empty means these arguments are what the root script accepts. Each problem is one sentence naming verb and argument. */
    static List<String> problems(Verb verb, List<String> args) {
        List<String> out = new ArrayList<>();
        if (verb == null) {
            out.add("The verb is missing.");
            return out;
        }
        if (args == null) {
            out.add(verb.word + ": the argument list is missing.");
            return out;
        }
        String[] names = argNames(verb);
        if (args.size() != names.length) {
            out.add(verb.word + ": expected " + names.length + " argument(s) but got " + args.size() + ".");
            return out;
        }
        for (int i = 0; i < names.length; i++) {
            String value = args.get(i);
            if (!isWord(value)) {
                out.add(verb.word + ": " + names[i] + " must start with a letter or digit and hold only letters, digits and . _ + , / - (200 at most).");
                continue;
            }
            String need = shapeNeeded(verb, names[i], value, args);
            if (need != null) {
                out.add(verb.word + ": " + names[i] + " must be " + need + ".");
            }
        }
        return out;
    }

    /**
     * The launcher text for one verb: {@code template} with its eight placeholders filled. Throws
     * IllegalArgumentException (message = the reasons) for anything that does not have exactly the allowed shape.
     */
    static String launcher(String template, Verb verb, List<String> args, String sha256, long bytes, Layout layout) {
        List<String> why = problems(verb, args);
        if (!isHex64(sha256)) {
            why.add("The root script's SHA-256 must be 64 lowercase hex digits.");
        }
        if (bytes < 1 || bytes > BYTES_MAX) {
            why.add("The root script's length must be 1 to " + BYTES_MAX + " bytes.");
        }
        why.addAll(layoutProblems(layout));
        if (template == null) {
            why.add("The launcher template is missing.");
        }
        if (!why.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", why));
        }
        String[] tokens = {"@STAGE@", "@SH@", "@PROC@", "@UID@", "@OWNER@", "@SHA256@", "@BYTES@", "@ARGS@"};
        String[] values = {layout.stage, layout.sh, layout.proc, layout.uid, layout.owner, sha256,
                Long.toString(bytes), argsText(verb, args)};
        for (String token : tokens) {
            if (!template.contains(token)) {
                why.add("The launcher template lacks " + token + ".");
            }
        }
        if (!why.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", why));
        }
        String filled = fill(template, tokens, values);
        for (String token : tokens) {
            if (filled.contains(token)) {
                throw new IllegalArgumentException("The filled launcher still contains " + token + ".");
            }
        }
        return filled;
    }

    // One left-to-right pass: a value is copied as it is and never scanned again.
    private static String fill(String template, String[] tokens, String[] values) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int hit = -1;
            if (template.charAt(i) == '@') {
                for (int k = 0; k < tokens.length; k++) {
                    if (template.startsWith(tokens[k], i)) {
                        hit = k;
                        break;
                    }
                }
            }
            if (hit < 0) {
                b.append(template.charAt(i));
                i++;
            } else {
                b.append(values[hit]);
                i += tokens[hit].length();
            }
        }
        return b.toString();
    }

    private static String argsText(Verb verb, List<String> args) {
        StringBuilder b = new StringBuilder("'").append(verb.word).append('\'');
        for (String a : args) {
            b.append(" '").append(a).append('\'');
        }
        return b.toString();
    }

    private static List<String> layoutProblems(Layout layout) {
        List<String> out = new ArrayList<>();
        if (layout == null) {
            out.add("The layout is missing.");
            return out;
        }
        if (!validLayoutPath(layout.stage)) {
            out.add("The layout's stage must be an absolute path of letters, digits and . _ / -, without \"..\".");
        }
        if (!validLayoutPath(layout.sh)) {
            out.add("The layout's sh must be an absolute path of letters, digits and . _ / -, without \"..\".");
        }
        if (!validLayoutPath(layout.proc)) {
            out.add("The layout's proc must be an absolute path of letters, digits and . _ / -, without \"..\".");
        }
        if (!isDigits(layout.uid, 1, 10)) {
            out.add("The layout's uid must be 1 to 10 digits.");
        }
        if (!validOwner(layout.owner)) {
            out.add("The layout's owner must be digits:digits.");
        }
        return out;
    }

    private static boolean validLayoutPath(String p) {
        if (p == null || p.length() < 2 || p.length() > 4096 || p.charAt(0) != '/' || p.contains("..")) {
            return false;
        }
        boolean named = false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (isAlnum(c) || c == '.' || c == '_' || c == '-') {
                named = true;
            } else if (c != '/') {
                return false;
            }
        }
        return named;
    }

    private static boolean validOwner(String s) {
        if (s == null) {
            return false;
        }
        int colon = s.indexOf(':');
        return colon > 0 && isDigits(s.substring(0, colon), 1, 10) && isDigits(s.substring(colon + 1), 1, 10);
    }

    private static String[] argNames(Verb verb) {
        switch (verb) {
            case PUT:
                return new String[] {"name", "bytes", "sha256"};
            case RUNTIME:
                return new String[] {"identity"};
            case PREFLIGHT:
                return new String[] {"xnuhost", "abi", "render"};
            case START:
                return new String[] {"versionCode", "ack", "xnuhost", "abi", "render", "returnMax"};
            case LOGFILE:
                return new String[] {"id", "end", "bytes"};
            default:
                return new String[0];
        }
    }

    /** The requirement an argument fails, as text after "must be"; null when the value has the shape. */
    private static String shapeNeeded(Verb verb, String name, String value, List<String> args) {
        switch (name) {
            case "name":
                return PUT_NAMES.contains(value) ? null : "one of " + String.join(", ", PUT_NAMES);
            case "bytes":
                int max = BYTES_MAX;
                if (verb == Verb.PUT && BOOT_PATH.equals(args.get(0))) {
                    max = BOOT_PATH_BYTES_MAX;
                } else if (verb == Verb.PUT && APP_PATH.equals(args.get(0))) {
                    max = APP_PATH_BYTES_MAX;
                } else if (verb == Verb.PUT && PORT_CONF.equals(args.get(0))) {
                    max = PORT_CONF_BYTES_MAX;
                }
                return inRange(value, 1, max) ? null : "a whole number from 1 to " + max;
            case "identity":
                return RUNTIME_IDENTITY.equals(value) ? null : RUNTIME_IDENTITY;
            case "sha256":
                return isHex64(value) ? null : "64 lowercase hex digits";
            case "xnuhost":
                return validXnuhost(value) ? null : "the engine's file name relative to runtime/";
            case "abi":
                return isDigits(value, 1, 4) ? null : "1 to 4 digits";
            case "render":
                return RENDERS.contains(value) ? null : "full or fast, then ,hz60, ,fps and ,cell when wanted";
            case "versionCode":
                return isDigits(value, 1, 10) ? null : "1 to 10 digits";
            case "ack":
                return value.equals("0") || value.equals("1") ? null : "0 or 1";
            case "returnMax":
                return inRange(value, RETURN_MIN, RETURN_MAX)
                        ? null : "a whole number from " + RETURN_MIN + " to " + RETURN_MAX;
            case "id":
                return validLogId(value) ? null : "session, start, return, display, feeder or xnuhost-<digits>";
            case "end":
                return isDigits(value, 1, 18) ? null : "1 to 18 digits";
            default:
                return "a known argument";
        }
    }

    private static boolean validSegment(String s, int from, int to) {
        if (to <= from) {
            return false;
        }
        char first = s.charAt(from);
        if (!isAlnum(first) && first != '_') {
            return false;
        }
        for (int i = from + 1; i < to; i++) {
            char c = s.charAt(i);
            if (!isAlnum(c) && XNUHOST_SEGMENT_REST.indexOf(c) < 0) {
                return false;
            }
        }
        return true;
    }

    /** One plain word of R-3.1: [A-Za-z0-9][A-Za-z0-9._+,/-]{0,199}. */
    private static boolean isWord(String s) {
        if (s == null || s.isEmpty() || s.length() > WORD_MAX || !isAlnum(s.charAt(0))) {
            return false;
        }
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!isAlnum(c) && WORD_REST.indexOf(c) < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAlnum(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    static boolean isHex64(String s) {
        if (s == null || s.length() != 64) {
            return false;
        }
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    /** Only ASCII digits, between min and max of them. */
    private static boolean isDigits(String s, int min, int max) {
        if (s == null || s.length() < min || s.length() > max) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** A canonical decimal (no leading zero) from lo to hi. */
    private static boolean inRange(String s, int lo, int hi) {
        if (!isDigits(s, 1, 7) || (s.length() > 1 && s.charAt(0) == '0')) {
            return false;
        }
        int v = Integer.parseInt(s);
        return v >= lo && v <= hi;
    }
}
