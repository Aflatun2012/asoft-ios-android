package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which one system the first-run screen recommends, and in which words. Pure: no Android in here, so a JVM test runs
 * it (OnboardingPickTest); OnboardingProbe reads the phone into {@link Facts}, this class only decides.
 * <p>
 * The order is the order of how much of the phone each system uses, best first, and it is honest about what we know:
 * <ul>
 * <li>iOS 27 when its panel is in this build and the gate (HostedGate) passed, or when the rooted mode fits: root was
 * seen on the phone, this phone model has a rooted port, and the rooted mode is in this build. Root is only looked for
 * (RootDetect: an su file, a root manager app), never asked for, so no root manager question appears on the first-run
 * screen. The model alone is not enough: most phones with a port are not rooted. A hidden root is not seen, so such a
 * phone gets the rootless answer here, and the first Start asks anyway (HostedPanel.chooseMode). It is not emulated, it runs on the
 * phone's own chip, so it is the fast one; the gate's note ("only measured on the Galaxy S25 Ultra") goes under it.</li>
 * <li>else iOS 26 when the GPU check passed (GpuCheck). Its cautions are the ones Set up shows: the compatibility
 * mode, the RAM warning, a CPU without the fast engine, a tested-phones row that says it is slow or fails.</li>
 * <li>else iOS 16. It does not use the GPU, so it is what is left for every ARM phone. This is where honesty matters
 * most: the list of tested phones (devices.json) has a free-text note per chip with the fps and the setup time that
 * were reported, and those are quoted, never rounded up or guessed. A chip nobody reported says its speed is not
 * known; a CPU without the fast engine's instructions (Guest.nativeMissing) says it will run very slowly.</li>
 * </ul>
 * A number in a sentence here always comes from the facts. The fps in a note is the best second of a run
 * ("up to 6 fps"), so it is quoted as "up to".
 */
final class OnboardingPick {
    private OnboardingPick() {}

    /** DeviceView's drawings, copied so that this class stays pure (DeviceView.ISLAND and DeviceView.HOME). */
    static final int ISLAND = 0, HOME = 1;

    /** At or under this many fps (a note's "up to N fps") iOS is called barely usable even when the note did not say so. */
    static final int SLOW_FPS = 5;

    /** What the probe found. A field left at its default means "not found out" and is never read as a pass. */
    static final class Facts {
        String model = "";
        /** No ARM phone (HostArch.notArm): nothing to recommend. */
        boolean notArm;

        /** iOS 27's panel is in this build (HostedDevice.panelShown). */
        boolean hostedPanel;
        /** The gate ran and answered. */
        boolean hostedRan;
        boolean hostedOk;
        final List<String> hostedReasons = new ArrayList<>();
        /** The gate's caution for a phone that passes ("" for none). */
        String hostedNote = "";

        /** The GPU check ran (or an earlier pass was read back) and answered. */
        boolean gpuRan;
        boolean gpuPass;
        /** A pass in the compatibility mode (GpuCheck.Result.nosparse). */
        boolean gpuNoSparse;
        /** A pass on the phone's own Vulkan driver, experimental (GpuCheck.Result.system). */
        boolean gpuSystem;
        /** Failed for good (GpuCheck.Result.never), as against "not supported yet". */
        boolean gpuNever;
        final List<String> gpuWhy = new ArrayList<>();
        /** GpuCheck.Result.slow: a note that is not a reason by itself. */
        String gpuSlow = "";
        /** GpuCheck.ramWarning, "" when the memory is enough. */
        String ramWarning = "";
        String gpuName = "";

        long ramBytes;
        /** Guest.nativeMissing: the instructions the fast engine needs and this CPU lacks, "" when none. */
        String nativeMissing = "";

        /** Root was seen on this phone (RootDetect.look(context).any()): an su file or a root manager app. Never asked for. */
        boolean rootSeen;
        /** This phone model has a rooted port in ports/ (RootedDevice.fits(RootedDevice.here())). */
        boolean rootedPort;
        /** The rooted mode is in this build: it is started from iOS 27's panel, so the panel is (HostedDevice.panelShown). */
        boolean rootedInBuild;

        /** The tested-phones list was there to ask. Without it a missing row means nothing. */
        boolean listKnown;
        /** The list's best row for this phone and each system, null = none (TestedPhones.find). */
        TestedPhones.Entry row27, row26, row16, rowWatch;
    }

    /** The screen's answer; exactly these fields are read by OnboardingActivity. */
    static final class Pick {
        /** TestedPhones.IOS27 / IOS26 / IOS16, "" = nothing to recommend. */
        String guest = "";
        /** DeviceView.ISLAND for iOS 27 and 26, DeviceView.HOME for iOS 16. */
        int device;
        String title = "";
        String line = "";
        /** Drawn in orange, "" for none. */
        String caution = "";
        /** A faint line, "" for none. */
        String also = "";
        String button = "";
        /** The button is an outline (the slow case), not filled. */
        boolean quiet;
        String otherLink = "";
        /** The lines of the dialog behind {@link #otherLink}: each other system, and why or why not. */
        final List<String> others = new ArrayList<>();
    }

    /** Under the pick when the rootless gate passes and root is also seen with a port. */
    static final String ROOT_ALSO = "This phone has root: iOS 27 can also run in rooted mode. The first Start asks which.";

    static Pick decide(Facts f) {
        Pick p = new Pick();
        if (f.notArm) {
            return p;
        }
        boolean ok27 = f.hostedPanel && f.hostedRan && f.hostedOk;
        boolean ok26 = f.gpuRan && f.gpuPass;
        boolean watchOk = ok26 && f.ramBytes >= GpuCheck.RAM_WATCH;
        boolean rooted = f.rootSeen && f.rootedPort && f.rootedInBuild;
        if (ok27) {
            p.guest = TestedPhones.IOS27;
            p.device = ISLAND;
            p.title = "iOS 27 fits this phone";
            p.line = "Not emulated: it runs on the phone's own chip.";
            p.caution = f.hostedNote == null ? "" : f.hostedNote;
            p.button = "Set up iOS 27";
            p.also = also(true, ok26, watchOk) + (rooted ? "\n" + ROOT_ALSO : "");
            p.otherLink = "See the others";
        } else if (rooted) {
            p.guest = TestedPhones.IOS27;
            p.device = ISLAND;
            p.title = "iOS 27 fits this phone, with root";
            p.line = "Not emulated: it runs on the phone's own chip. Android pauses while iOS runs.";
            p.caution = "Root was seen on this phone. The first Start asks for it; without root iOS 27 does not start here.";
            p.button = "Set up iOS 27";
            p.also = also(true, ok26, watchOk);
            p.otherLink = "See the others";
            p.others.add(line27(f).replaceFirst("^iOS 27:", "iOS 27 without root:"));
        } else if (ok26) {
            p.guest = TestedPhones.IOS26;
            p.device = ISLAND;
            pick26(f, p);
            p.also = also(false, true, watchOk);
            p.otherLink = "See the others";
        } else {
            p.guest = TestedPhones.IOS16;
            p.device = HOME;
            pick16(f, p);
            p.otherLink = "Why not the others";
        }
        if (!TestedPhones.IOS27.equals(p.guest)) {
            p.others.add(line27(f));
            if (f.rootSeen && !f.rootedPort && f.rootedInBuild) {
                p.others.add("iOS 27 with root: root was seen, but this phone model has no rooted port yet.");
            }
        }
        if (!TestedPhones.IOS26.equals(p.guest)) {
            p.others.add(line26(f, ok26));
        }
        if (!TestedPhones.IOS16.equals(p.guest)) {
            p.others.add(line16(f));
        }
        p.others.add(lineWatch(f, ok26, watchOk));
        return p;
    }

    // -- iOS 26

    private static void pick26(Facts f, Pick p) {
        Report r = f.row26 == null ? null : Report.read(f.row26.note, "iOS 26");
        boolean slow = !f.nativeMissing.isEmpty() || r != null && f.row26.works && r.slow();
        p.title = "iOS 26 runs here";
        p.line = "The graphics test passed" + (f.gpuName.isEmpty() ? "." : " (" + f.gpuName + ").")
                + (f.row26 != null && f.row26.works ? " The list of tested phones has this phone as working." : "");
        List<String> c = new ArrayList<>();
        if (f.gpuSystem) {
            c.add("Experimental: it runs on the phone's own graphics driver, which we have not tested on this GPU.");
        } else if (f.gpuNoSparse) {
            c.add("Compatibility mode: this graphics driver lacks sparse binds from host memory, so a long session can end early;"
                    + " it saves before that when it can.");
        }
        if (!f.ramWarning.isEmpty()) {
            c.add(f.ramWarning);
        }
        if (!f.gpuSlow.isEmpty()) {
            c.add(f.gpuSlow);
        } else if (!f.nativeMissing.isEmpty()) {
            c.add(nativeSentence(f, "iOS 26"));
        }
        if (r != null && f.row26.works && r.slow()) {
            c.add("A report for this chip: " + r.quote() + ".");
        }
        if (f.row26 != null && !f.row26.works) {
            c.add("The list of tested phones marks iOS 26 as failing on this GPU" + (f.row26.note.isEmpty() ? "" : " (" + f.row26.note + ")")
                    + "; this phone passed the graphics test.");
            slow = true;
        }
        p.caution = String.join(" ", c);
        p.quiet = slow;
        p.button = slow ? "Set up iOS 26 anyway" : "Set up iOS 26";
    }

    // -- iOS 16

    private static void pick16(Facts f, Pick p) {
        TestedPhones.Entry row = f.row16;
        Report r = row == null ? null : Report.read(row.note, "iOS 16");
        boolean reported = row != null && row.works && r != null && (r.fps >= 0 || !r.word.isEmpty());
        boolean native0 = !f.nativeMissing.isEmpty();
        boolean slow = native0 || reported && r.slow() || row != null && !row.works;
        List<String> caution = new ArrayList<>();
        String report = reported ? "A report for this chip: " + r.quote() + "." : "";
        if (native0) {
            p.line = nativeSentence(f, "iOS 16");
            if (!report.isEmpty()) {
                caution.add(report);
            }
        } else if (reported) {
            p.line = report;
        } else if (row != null && row.works) {
            p.line = "The list of tested phones has this chip as working, with no speed in its report.";
        } else if (f.listKnown) {
            p.line = "Nobody has reported this chip yet, so how fast iOS 16 runs here is not known.";
        } else {
            p.line = "The list of tested phones could not be checked, so how fast iOS 16 runs here is not known.";
        }
        if (r != null && !r.setup.isEmpty() && r.setupHours() >= 3) {
            caution.add("Setup took " + r.setup + " in that report.");
        }
        if (row != null && !row.works) {
            caution.add("The list of tested phones marks iOS 16 as failing on this chip" + (row.note.isEmpty() ? "." : ": " + row.note));
        }
        p.title = slow ? "iOS 16 runs here, slowly" : "iOS 16 runs here";
        p.caution = String.join(" ", caution);
        p.quiet = slow;
        p.button = slow ? "Set up iOS 16 anyway" : "Set up iOS 16";
    }

    private static String nativeSentence(Facts f, String guest) {
        return "This phone's CPU lacks what the fast engine needs (" + f.nativeMissing + "), so " + guest + " will run very slowly.";
    }

    // -- the dialog's lines

    private static String line27(Facts f) {
        if (!f.hostedPanel) {
            return "iOS 27: not in this build.";
        }
        if (!f.hostedRan) {
            return "iOS 27: its test did not finish.";
        }
        return "iOS 27: " + end(String.join(" ", f.hostedReasons).trim().isEmpty() ? "does not fit this phone"
                : String.join(" ", f.hostedReasons).replace('\n', ' '));
    }

    private static String line26(Facts f, boolean ok26) {
        if (!f.gpuRan) {
            return "iOS 26: the graphics test did not finish.";
        }
        if (ok26) {
            return "iOS 26: runs here" + (f.gpuNoSparse ? " in compatibility mode." : ".");
        }
        String why = String.join("; ", f.gpuWhy);
        return "iOS 26: " + (f.gpuNever ? "will not run here" : "not supported yet") + (why.isEmpty() ? "." : ": " + end(why));
    }

    private static String line16(Facts f) {
        return "iOS 16: runs on any ARM phone; it does not use the graphics chip."
                + (f.nativeMissing.isEmpty() ? "" : " On this CPU it will run very slowly.");
    }

    private static String lineWatch(Facts f, boolean ok26, boolean watchOk) {
        if (!f.gpuRan || !ok26) {
            return "watchOS: it needs the same graphics test as iOS 26, which this phone did not pass.";
        }
        if (!watchOk) {
            return String.format(Locale.ROOT, "watchOS: this phone has %.1f GB of memory, which is low for it.", f.ramBytes / 1e9);
        }
        return "watchOS: runs here" + (f.gpuNoSparse ? " in compatibility mode." : ".");
    }

    private static String also(boolean ios27Picked, boolean ok26, boolean watchOk) {
        List<String> l = new ArrayList<>();
        if (ios27Picked && ok26) {
            l.add("iOS 26");
        }
        l.add("iOS 16");
        if (watchOk) {
            l.add("watchOS");
        }
        return "Also runs here: " + String.join(", ", l);
    }

    /** @s with a full stop at its end, unless it has one. */
    private static String end(String s) {
        String t = s.trim();
        return t.endsWith(".") || t.endsWith("!") || t.endsWith("?") ? t : t + ".";
    }

    /**
     * What a row's free-text note says of one system: the best fps ("up to N fps"), the setup time ("the setup took
     * 1 h 11 min") and whether it says slow. Notes can tell of several systems ("iOS 26 ran ..., up to 46 fps. iOS 16
     * on a OnePlus ran ..., up to 27 fps"), so only the part about @tag is read: from its first mention to the next
     * mention of another system.
     */
    static final class Report {
        /** -1 = the note has no fps. */
        int fps = -1;
        String setup = "";
        /** The note's own word for slow ("barely usable", "very slow", "laggy"), "" when it has none. */
        String word = "";

        private static final Pattern FPS = Pattern.compile("up to (\\d+) fps");
        private static final Pattern SETUP = Pattern.compile("setup took (\\d+ h(?: \\d+ min)?|\\d+ min(?: \\d+ s)?)");
        private static final Pattern WORD = Pattern.compile("barely usable|very slow|very laggy|laggy|slow");
        private static final String[] TAGS = {"iOS 16", "iOS 26", "iOS 27", "watchOS"};

        static Report read(String note, String tag) {
            Report r = new Report();
            String s = note == null ? "" : note;
            int from = s.indexOf(tag);
            if (from >= 0) {
                int to = s.length();
                for (String other : TAGS) {
                    if (!other.equals(tag)) {
                        int i = s.indexOf(other, from + tag.length());
                        if (i >= 0 && i < to) {
                            to = i;
                        }
                    }
                }
                s = s.substring(from, to);
            }
            Matcher m = FPS.matcher(s);
            if (m.find()) {
                r.fps = Integer.parseInt(m.group(1));
            }
            m = SETUP.matcher(s);
            if (m.find()) {
                r.setup = m.group(1);
            }
            m = WORD.matcher(s);
            if (m.find()) {
                r.word = m.group();
            }
            return r;
        }

        /** The data says slow: its own word, or an fps this low. */
        boolean slow() {
            return !word.isEmpty() || fps >= 0 && fps <= SLOW_FPS;
        }

        /** "up to 1 fps, barely usable": only what the note says. */
        String quote() {
            String s = fps >= 0 ? "up to " + fps + " fps" : "";
            if (!word.isEmpty()) {
                s += (s.isEmpty() ? "" : ", ") + word;
            }
            return s;
        }

        /** The setup time's hours, 0 when it is under an hour or there is none. */
        int setupHours() {
            Matcher m = Pattern.compile("^(\\d+) h").matcher(setup);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        }
    }
}
