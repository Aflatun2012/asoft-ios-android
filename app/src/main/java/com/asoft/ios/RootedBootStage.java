package com.asoft.ios;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How far iOS's boot has got, read from xnuhost's log, for the boot screen's line (RootedBootScreen) and its tests:
 * the nine markers of the session log (xnuhost loads the kernel, enters it, the kernel starts, the root volume
 * mounts, a new Data volume is made, launchd is loaded and runs, backboardd and SpringBoard start) and the tenth, the
 * guest's first frame, and how xnuhost ended when it did. The markers are R-8.2 and R-8.3 of docs/rooted-session-spec.md (the
 * stage only ever goes up; a new "session ABI" line begins a boot again). Pure (RootedBootStageTest).
 */
final class RootedBootStage {
    private RootedBootStage() {}

    static final int LAST = 10;

    /** The notice the boot screen by itself shows once, in the colour an ending has (RootedDev: not run on a phone yet). */
    static final String ALONE_NOTICE = "Sample notice: an ending is shown like this";

    /** What the boot screen by itself shows at one moment. */
    static final class Alone {
        final int stage;
        /** The notice line; "" = the stage's own words. */
        final String ended;
        /** The "Returning to Android" look. */
        final boolean back;

        Alone(int stage, String ended, boolean back) {
            this.stage = stage;
            this.ended = ended;
            this.back = back;
        }
    }

    /**
     * The boot screen by itself, with nothing of a session to read: the bound is cut into LAST + 3 equal slots, the stages 0
     * to LAST one after the other, then the stage 3 with a notice, then the return's look. Before the start is the first slot,
     * after the bound the last; a bound below 1 ms counts as 1.
     */
    static Alone alone(long elapsedMs, long boundMs) {
        long bound = Math.max(1, boundMs);
        int slots = LAST + 3;
        long at = Math.max(0, Math.min(elapsedMs, bound));
        int slot = (int) Math.min(slots - 1, at * slots / bound);
        if (slot <= LAST) {
            return new Alone(slot, "", false);
        }
        return slot == LAST + 1 ? new Alone(3, ALONE_NOTICE, false) : new Alone(0, "", true);
    }

    static final class Scan {
        /** 0 = nothing yet, else 1 to [LAST]. */
        int stage;
        /** A boot began in the lines (xnuhost started the guest again in place). */
        boolean newBoot;
        /** The kernel panic's text, the reason xnuhost gave for stopping, its exit code and its last error line; "" = none. */
        String panic = "", why = "", code = "", error = "";

        /** "Kernel panic: ...", "iOS stopped: ..." and the like; "" while nothing ended. */
        String ending() {
            if (!panic.isEmpty()) {
                return "Kernel panic: " + panic;
            }
            if (!why.isEmpty()) {
                return "iOS stopped: " + why + (code.isEmpty() ? "" : " (xnuhost exit " + code + ")");
            }
            if (!code.isEmpty()) {
                return "xnuhost ended with exit " + code + (error.isEmpty() ? "" : ": " + error);
            }
            return "";
        }
    }

    private static final Pattern STAMP = Pattern.compile("^\\[ *[0-9]+\\.[0-9]{3}\\] ");
    private static final Pattern PANIC = Pattern.compile("^panic\\(cpu [0-9]+ caller 0x[0-9a-f]+\\): (.*)$");
    private static final Pattern WHY_TAIL = Pattern.compile(" \\(reason [0-9]+, code [0-9]+\\)$");

    /** @lines new lines of the log; @stage the stage so far. */
    static Scan scan(List<String> lines, int stage) {
        Scan s = new Scan();
        s.stage = stage;
        for (String raw : lines) {
            String line = STAMP.matcher(raw).replaceFirst("");
            if (line.startsWith("guest ")) {
                String t = line.substring(6).replaceFirst("^ +", "");
                if (t.startsWith("Darwin Kernel Version")) {
                    up(s, 3);
                } else if (t.startsWith("BSD root: ")) {
                    up(s, 4);
                } else if (t.startsWith("OneiOS Data: first start") || t.startsWith("OneiOS Data: unpacking the seed")) {
                    up(s, 5);
                } else if (t.startsWith("load_init_program: attempting to load")) {
                    up(s, 6);
                } else if (t.startsWith("com.apple.xpc.launchd|")) {
                    up(s, 7);
                } else {
                    Matcher m = PANIC.matcher(t);
                    if (s.panic.isEmpty() && m.matches()) {
                        s.panic = m.group(1);
                    }
                }
                if (t.contains("backboardd[")) {
                    up(s, 8);
                }
                if (t.contains("SpringBoard[") || t.contains("crashed: SpringBoard.")) {
                    up(s, 9);
                }
            } else if (line.startsWith("xnuhost I ")) {
                String t = line.substring(10);
                if (t.startsWith("xnuhost: session ABI ")) {
                    s.stage = 1;
                    s.newBoot = true;
                    s.panic = s.why = s.code = s.error = "";
                } else if (t.startsWith("cpu0: entering the kernel at ")) {
                    up(s, 2);
                } else if (t.startsWith("guest ready: first frame")) {
                    up(s, 10);
                } else if (t.startsWith("stopping: ")) {
                    s.why = WHY_TAIL.matcher(t.substring(10)).replaceFirst("");
                } else if (t.matches("^exit [0-9]+$")) {
                    s.code = t.substring(5);
                }
            } else if (line.startsWith("xnuhost E ")) {
                s.error = line.substring(10);
            }
        }
        return s;
    }

    /**
     * Whether the display helper's log (@displayLog, its tail) says iOS's picture is on the helper's layer, which is above the
     * boot screen's: the helper put out its first frame, by either of its two ways (a frame copied from xnuhost's memfd says
     * "first frame posted"; a frame xnuhost wrote into the helper's own buffers, OneiOS's helper since its commit 586150b,
     * says "first frame shown from its own buffer"), or xnuhost said ready (@ready: session/ready is there) with the
     * helper's layer up.
     */
    static boolean helperDraws(String displayLog, boolean ready) {
        return displayLog.contains("oneios-display: first frame posted")
                || displayLog.contains("oneios-display: first frame shown from its own buffer")
                || ready && displayLog.contains("oneios-display: layer up");
    }

    private static void up(Scan s, int n) {
        if (n > s.stage) {
            s.stage = n;
        }
    }

    /** The words for a stage. */
    static String text(int stage) {
        switch (stage) {
            case 1:
                return "xnuhost is loading the kernel";
            case 2:
                return "Entering the kernel";
            case 3:
                return "Kernel started";
            case 4:
                return "Root volume mounted";
            case 5:
                return "Making iOS's data: the first start takes a few minutes";
            case 6:
                return "Loading launchd";
            case 7:
                return "launchd is running";
            case 8:
                return "backboardd started";
            case 9:
                return "SpringBoard started";
            case 10:
                return "iOS is up: waiting for its first frame";
            default:
                return "Stopping Android's framework";
        }
    }
}
