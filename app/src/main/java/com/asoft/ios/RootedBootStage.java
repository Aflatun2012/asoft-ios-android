package com.asoft.ios;

import java.math.BigInteger;
import java.util.List;

/**
 * How far iOS's boot has got, read from the engine's log lines (R-8.2) and the display helper's log (R-8.3): the
 * stage, how the boot ended when it did, and the words for the boot screen. It is pure (no files, no Android, no
 * processes). Covered by {@code RootedBootStageTest}.
 */
final class RootedBootStage {
    private RootedBootStage() {}

    static final int TOP = 10;
    static final String SAMPLE_NOTICE = "Sample notice: an ending is shown like this";

    private static final String CONSOLE = "guest ";
    private static final String ENGINE_INFO = "xnuhost I ";
    private static final String ENGINE_ERROR = "xnuhost E ";
    private static final String NEW_BOOT = "xnuhost: session ABI ";
    private static final String ENTERING = "cpu0: entering the kernel at ";
    private static final String FIRST_FRAME = "guest ready: first frame";
    private static final String MARK_ENDING = "stopping: ";
    private static final String MARK_EXIT_CODE = "exit ";
    private static final String PANIC_START = "panic(cpu ";
    private static final String PANIC_CALLER = " caller 0x";
    private static final String REASON_OPEN = " (reason ";
    private static final String REASON_CODE = ", code ";
    private static final String MARK_DISPLAY_SERVER = "backboardd[";
    private static final String MARK_HOME_SCREEN = "SpringBoard[";
    private static final String SPRINGBOARD_CRASH = "crashed: SpringBoard.";
    private static final String PICTURE_POSTED = "oneios-display: first frame posted";
    private static final String PICTURE_OWN = "oneios-display: first frame shown from its own buffer";
    private static final String LAYER_UP = "oneios-display: layer up";

    /** What was read. */
    static final class Reading {
        /** 0, or 1 to {@link #TOP}. */
        int stage;
        /** A session ABI line was among the lines: the engine started the guest (again). */
        boolean bootBegan;
        /** The kernel panic's text; "" = none. */
        String panic = "";
        /** Why the engine said it stops; "" = none. */
        String cause = "";
        /** The engine's exit code as digits; "" = none. */
        String exitCode = "";
        /** The engine's last error line; "" = none. */
        String lastFault = "";

        /** One line for the screen; "" while nothing ended. */
        String howEnded() {
            if (!panic.isEmpty()) {
                return "The iOS kernel panicked: " + panic;
            }
            if (!cause.isEmpty()) {
                return "iOS ended: " + cause + (exitCode.isEmpty() ? "" : " (engine exit code " + exitCode + ")");
            }
            if (!exitCode.isEmpty()) {
                return "The engine ended with exit code " + exitCode + (lastFault.isEmpty() ? "" : ": " + lastFault);
            }
            return "";
        }
    }

    /**
     * Reads log lines, oldest first, starting from the stage reached so far and from empty texts. Only the stage is
     * carried between calls: a caller that passes only the new lines must keep the texts (panic, cause, exit code,
     * last fault) of its earlier readings itself.
     */
    static Reading follow(List<String> newLines, int stageSoFar) {
        Reading r = new Reading();
        r.stage = Math.max(0, Math.min(TOP, stageSoFar));
        if (newLines == null) {
            return r;
        }
        for (String line : newLines) {
            if (line != null) {
                readLine(r, withoutStamp(withoutLineEnd(line)));
            }
        }
        return r;
    }

    /** True when the display helper's log tail shows that it has a picture (or, once ready, a layer). */
    static boolean helperHasPicture(String displayLogTail, boolean ready) {
        if (displayLogTail == null) {
            return false;
        }
        return displayLogTail.contains(PICTURE_POSTED) || displayLogTail.contains(PICTURE_OWN)
                || (ready && displayLogTail.contains(LAYER_UP));
    }

    /** The boot screen's line for a stage; stage 0 and anything out of range is the first thing that happens. */
    static String caption(int stage) {
        switch (stage) {
            case 1:
                return "Reading the kernel";
            case 2:
                return "Starting the kernel";
            case 3:
                return "The kernel is running";
            case 4:
                return "iOS's system volume is mounted";
            case 5:
                return "Making iOS's data: the first start takes a few minutes";
            case 6:
                return "Starting launchd";
            case 7:
                return "launchd is up";
            case 8:
                return "The display server (backboardd) is up";
            case 9:
                return "The home screen (SpringBoard) is starting";
            case 10:
                return "iOS is running: waiting for its first picture";
            default:
                return "Stopping Android's framework";
        }
    }

    /** What the boot screen shows when it runs by itself, with no session to read. Immutable. */
    static final class Sample {
        final int stage;
        final String notice;
        final boolean goingBack;

        private Sample(int stage, String notice, boolean goingBack) {
            this.stage = stage;
            this.notice = notice;
            this.goingBack = goingBack;
        }
    }

    /** The bound is cut into TOP + 3 equal slots: the stages 0 to TOP, a sample ending, a way back. */
    static Sample sample(long elapsedMs, long boundMs) {
        long bound = Math.max(1, boundMs);
        long elapsed = Math.max(0, Math.min(bound, elapsedMs));
        int slots = TOP + 3;
        // BigInteger: elapsed x slots can pass the range of a long when the bound is huge.
        BigInteger scaled = BigInteger.valueOf(elapsed).multiply(BigInteger.valueOf(slots))
                .divide(BigInteger.valueOf(bound));
        int slot = scaled.min(BigInteger.valueOf(slots - 1)).intValue();
        if (slot <= TOP) {
            return new Sample(slot, "", false);
        }
        if (slot == TOP + 1) {
            return new Sample(3, SAMPLE_NOTICE, false);
        }
        return new Sample(0, "", true);
    }

    private static void readLine(Reading r, String line) {
        if (line.startsWith(CONSOLE)) {
            readConsole(r, afterSpaces(line, CONSOLE.length()));
        } else if (line.startsWith(ENGINE_INFO)) {
            readInfo(r, line.substring(ENGINE_INFO.length()));
        } else if (line.startsWith(ENGINE_ERROR)) {
            r.lastFault = line.substring(ENGINE_ERROR.length());
        }
    }

    private static void readConsole(Reading r, String text) {
        int marked = markerStage(text);
        if (marked > 0) {
            raise(r, marked);
        } else if (r.panic.isEmpty()) {
            String panicText = panicText(text);
            if (panicText != null) {
                r.panic = panicText;
            }
        }
        if (text.contains(MARK_DISPLAY_SERVER)) {
            raise(r, 8);
        }
        if (text.contains(MARK_HOME_SCREEN) || text.contains(SPRINGBOARD_CRASH)) {
            raise(r, 9);
        }
    }

    private static void readInfo(Reading r, String text) {
        if (text.startsWith(NEW_BOOT)) {
            r.stage = 1;
            r.bootBegan = true;
            r.panic = "";
            r.cause = "";
            r.exitCode = "";
            r.lastFault = "";
        } else if (text.startsWith(ENTERING)) {
            raise(r, 2);
        } else if (text.startsWith(FIRST_FRAME)) {
            raise(r, TOP);
        } else if (text.startsWith(MARK_ENDING)) {
            r.cause = withoutReasonTail(text.substring(MARK_ENDING.length()));
        } else if (text.startsWith(MARK_EXIT_CODE) && isDigits(text, MARK_EXIT_CODE.length(), text.length())) {
            r.exitCode = text.substring(MARK_EXIT_CODE.length());
        }
    }

    private static int markerStage(String text) {
        if (text.startsWith("Darwin Kernel Version")) {
            return 3;
        }
        if (text.startsWith("BSD root: ")) {
            return 4;
        }
        if (text.startsWith("OneiOS Data: first start") || text.startsWith("OneiOS Data: unpacking the seed")) {
            return 5;
        }
        if (text.startsWith("load_init_program: attempting to load")) {
            return 6;
        }
        if (text.startsWith("com.apple.xpc.launchd|")) {
            return 7;
        }
        return 0;
    }

    /** The text of {@code panic(cpu <digits> caller 0x<lower-case hex>): <text>}, or null when it is not that line. */
    private static String panicText(String text) {
        if (!text.startsWith(PANIC_START)) {
            return null;
        }
        int at = PANIC_START.length();
        int end = digitsEnd(text, at);
        if (end == at || !text.startsWith(PANIC_CALLER, end)) {
            return null;
        }
        at = end + PANIC_CALLER.length();
        end = at;
        while (end < text.length() && isLowerHex(text.charAt(end))) {
            end++;
        }
        if (end == at || !text.startsWith("): ", end)) {
            return null;
        }
        return text.substring(end + 3);
    }

    /** Removes a tail of the form {@code  (reason <digits>, code <digits>)}. */
    private static String withoutReasonTail(String s) {
        int open = s.lastIndexOf(REASON_OPEN);
        if (open < 0 || !s.endsWith(")")) {
            return s;
        }
        int at = open + REASON_OPEN.length();
        int end = digitsEnd(s, at);
        if (end == at || !s.startsWith(REASON_CODE, end)) {
            return s;
        }
        at = end + REASON_CODE.length();
        end = digitsEnd(s, at);
        if (end == at || end != s.length() - 1) {
            return s;
        }
        return s.substring(0, open);
    }

    /** Removes {@code [<spaces><digits>.<three digits>] } at the start, when it is exactly that. */
    private static String withoutStamp(String line) {
        if (!line.startsWith("[")) {
            return line;
        }
        int at = 1;
        while (at < line.length() && line.charAt(at) == ' ') {
            at++;
        }
        int dot = digitsEnd(line, at);
        if (dot == at || dot >= line.length() || line.charAt(dot) != '.') {
            return line;
        }
        int frac = dot + 1;
        if (digitsEnd(line, frac) != frac + 3 || !line.startsWith("] ", frac + 3)) {
            return line;
        }
        return line.substring(frac + 5);
    }

    private static String withoutLineEnd(String line) {
        int end = line.length();
        while (end > 0 && (line.charAt(end - 1) == '\n' || line.charAt(end - 1) == '\r')) {
            end--;
        }
        return line.substring(0, end);
    }

    private static void raise(Reading r, int stage) {
        if (stage > r.stage) {
            r.stage = stage;
        }
    }

    private static String afterSpaces(String s, int from) {
        int at = from;
        while (at < s.length() && s.charAt(at) == ' ') {
            at++;
        }
        return s.substring(at);
    }

    private static int digitsEnd(String s, int from) {
        int at = from;
        while (at < s.length() && s.charAt(at) >= '0' && s.charAt(at) <= '9') {
            at++;
        }
        return at;
    }

    private static boolean isDigits(String s, int from, int to) {
        return to > from && digitsEnd(s, from) == to;
    }

    private static boolean isLowerHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
    }
}
