package com.asoft.ios;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What {@code libxnuhost.so --selftest} said, read from its output and its end (HostedDevice runs it once in a process of the
 * app and keeps the answer). The engine prints, with the log prefix "[ 15544.990] xnuhost I ":
 * <pre>
 * host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads, per-thread key control
 * selftest: executable shared memfd mapping: yes
 * memory: vm.max_map_count is 0 and could not be raised to 1048576 (not root?): the kernel's mappings may run out
 * selftest: task factory: started; system-call trapping (seccomp): yes
 * selftest: this host can run xnuhost
 * </pre>
 * and exits 0, or ends with "this host lacks something xnuhost needs (see above)" and exits 1. The verdict is the engine's own
 * (page size at most 16 KiB, a user address space of 39 bits or more, PAC with one key set for threads and forks, an executable
 * shared memfd mapping, seccomp trapping); this class only reads the facts to say which of them failed, in words for the screen.
 * No Android in here: the JVM tests run it on the S25's real output and on invented failing ones (HostedSelftestTest).
 */
final class HostedSelftest {
    private HostedSelftest() {}

    /** What the engine's own verdict line says. */
    static final String VERDICT_OK = "this host can run xnuhost";
    static final String VERDICT_LACKS = "this host lacks something xnuhost needs";

    private static final Pattern HOST = Pattern.compile("host: page (\\d+), user VA (\\d+) bits, counter (\\d+) Hz, PAC ([^\\r\\n]*)");
    private static final Pattern MEMFD = Pattern.compile("selftest: executable shared memfd mapping: ([^\\r\\n]*)");
    private static final Pattern SECCOMP = Pattern.compile("system-call trapping \\(seccomp\\): (\\w+)");
    private static final Pattern MAP_COUNT = Pattern.compile("vm\\.max_map_count is (\\d+)");

    /** The parsed answer; {@link #problem()} is the reason text, null when the phone passed. */
    static final class Result {
        /** The engine printed its first line: the program started (else it was not run at all: not executable, no loader ...). */
        boolean started;
        /** Not an AArch64 Linux host ("host: not AArch64 Linux"). */
        boolean notAarch64;
        int pageSize = -1, userVaBits = -1;
        long counterHz = -1;
        /** The text after "PAC ": "yes, keys shared ...", "no", "present but keys differ ..."; null when the line is missing. */
        String pac;
        /** "yes", or the error text the engine printed instead; null when the line is missing. */
        String memfdExec;
        /** "yes" or "NO"; null when the line is missing (the task factory did not start). */
        String seccomp;
        boolean taskFactoryStarted;
        /** vm.max_map_count as the engine read it (0: not readable for an app); -1 when it did not say. */
        long mapCount = -1;
        /** The engine's verdict line: OK, LACKS or null (none). */
        String verdict;
        /** The wait status the program ended with (Render.endStatus; -1: unknown) and whether it was stopped by the app's own timeout. */
        int rawStatus = -1;
        boolean timedOut;

        boolean exitedWith(int code) {
            return rawStatus >= 0 && (rawStatus & 0x7f) == 0 && ((rawStatus >> 8) & 0xff) == code;
        }

        /** The phone can run xnuhost: the engine said so and exited 0. */
        boolean ok() {
            return !timedOut && VERDICT_OK.equals(verdict) && exitedWith(0);
        }

        /**
         * Whether this answer is the phone's own and will not change on a second try (the engine ran to its verdict). A
         * timeout, a signal, a program that did not start and the like might be this moment's, so they are not remembered.
         */
        boolean settled() {
            return !timedOut && (VERDICT_OK.equals(verdict) || VERDICT_LACKS.equals(verdict)) && (exitedWith(0) || exitedWith(1));
        }

        /** What is wrong with this phone, in words for the screen, the first thing found; null when it passed. */
        String problem() {
            if (ok()) {
                return null;
            }
            if (timedOut) {
                return "iOS 27's engine did not finish its check of this phone in time: try again.";
            }
            if (notAarch64) {
                return "iOS 27 needs a 64-bit ARM phone; the engine says this is not one.";
            }
            if (!started) {
                return "iOS 27's engine could not be run on this phone" + endNote() + ".";
            }
            if (pageSize > 16384) {
                return "This phone's memory pages are " + pageSize / 1024 + " KB; iOS 27 needs 16 KB or smaller.";
            }
            if (userVaBits >= 0 && userVaBits < 39) {
                return "This phone's kernel gives apps a " + userVaBits + "-bit address space; iOS 27 needs 39 bits or more.";
            }
            if (pac != null && !pac.startsWith("yes")) {
                if (pac.startsWith("no")) {
                    return "This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); iOS 27 needs it.";
                }
                return "This phone's pointer authentication keys " + (pac.contains("fork") ? "change when an app starts a process"
                        : "differ between threads") + "; iOS 27 needs one set of keys.";
            }
            if (memfdExec != null && !"yes".equals(memfdExec)) {
                return "This phone does not let an app run code from shared memory (" + memfdExec + "); iOS 27 needs that.";
            }
            if (seccomp != null && !"yes".equals(seccomp)) {
                return "This phone's kernel does not let an app trap system calls (seccomp); iOS 27 needs that.";
            }
            if (!taskFactoryStarted && seccomp == null && memfdExec != null) {
                return "iOS 27's engine could not start its helper process on this phone.";
            }
            if (VERDICT_LACKS.equals(verdict)) {
                return "iOS 27's engine checked this phone and says it lacks something it needs.";
            }
            return "iOS 27's engine ended its check of this phone without an answer" + endNote() + ".";
        }

        /** " (ended by signal 9)", " (exit 3)" or "" for how the program ended. */
        private String endNote() {
            if (rawStatus < 0) {
                return "";
            }
            int sig = rawStatus & 0x7f;
            return sig != 0 ? " (ended by signal " + sig + ")" : " (exit " + ((rawStatus >> 8) & 0xff) + ")";
        }

        /** One line for the app's log: the facts the check read and how it ended. */
        String summary() {
            StringBuilder s = new StringBuilder();
            s.append(started ? "ran" : "did not start");
            if (timedOut) {
                s.append(", timed out");
            }
            s.append(", ").append(rawStatus < 0 ? "end unknown" : (rawStatus & 0x7f) != 0 ? "signal " + (rawStatus & 0x7f) : "exit " + ((rawStatus >> 8) & 0xff));
            if (pageSize >= 0) {
                s.append(", page ").append(pageSize).append(", VA ").append(userVaBits).append(" bits");
            }
            if (pac != null) {
                s.append(", PAC ").append(pac.indexOf(',') > 0 ? pac.substring(0, pac.indexOf(',')) : pac);
            }
            if (memfdExec != null) {
                s.append(", exec memfd ").append(memfdExec);
            }
            if (seccomp != null) {
                s.append(", seccomp ").append(seccomp);
            }
            if (mapCount >= 0) {
                s.append(", max_map_count ").append(mapCount);
            }
            s.append(", verdict ").append(verdict == null ? "none" : verdict.equals(VERDICT_OK) ? "ok" : "lacks");
            return s.toString();
        }
    }

    /**
     * Reads @output (what the engine wrote, its log prefix and all) and how it ended: @rawStatus is the wait status
     * (Render.endStatus; -1 when not known) and @timedOut says the app stopped it for taking too long.
     */
    static Result parse(String output, int rawStatus, boolean timedOut) {
        Result r = new Result();
        r.rawStatus = rawStatus;
        r.timedOut = timedOut;
        String text = output == null ? "" : output;
        r.started = text.contains("xnuhost: session ABI") || text.contains("host: ");
        r.notAarch64 = text.contains("host: not AArch64 Linux");
        Matcher m = HOST.matcher(text);
        if (m.find()) {
            r.pageSize = toInt(m.group(1));
            r.userVaBits = toInt(m.group(2));
            r.counterHz = toLong(m.group(3));
            r.pac = m.group(4).trim();
        }
        m = MEMFD.matcher(text);
        if (m.find()) {
            r.memfdExec = m.group(1).trim();
        }
        m = SECCOMP.matcher(text);
        if (m.find()) {
            r.seccomp = m.group(1);
        }
        r.taskFactoryStarted = text.contains("selftest: task factory: started");
        m = MAP_COUNT.matcher(text);
        if (m.find()) {
            r.mapCount = toLong(m.group(1));
        }
        if (text.contains("selftest: " + VERDICT_OK)) {
            r.verdict = VERDICT_OK;
        } else if (text.contains("selftest: " + VERDICT_LACKS)) {
            r.verdict = VERDICT_LACKS;
        }
        return r;
    }

    /**
     * What an answer is kept for: the app version, the engine's SHA-256, the OS build (an update brings a new kernel and may change
     * the seccomp policy) and the kernel release (a custom kernel on the same build). Any of them changing runs the check again.
     */
    static String cacheKey(String appVersion, String engineSha, String fingerprint, String kernelRelease) {
        return appVersion + "/" + engineSha + "/" + (fingerprint == null ? "" : fingerprint) + "/" + (kernelRelease == null ? "" : kernelRelease);
    }

    private static final int KEEP_LINE = 400, KEEP_LINES = 30;

    /** Whether a line is one {@link #parse} reads. */
    private static boolean relevant(String line) {
        return line.contains("xnuhost: session ABI") || line.contains("host: ") || line.contains("selftest: ") || line.contains("vm.max_map_count is");
    }

    /**
     * Only the lines {@link #parse} reads, each cut to 400 characters and at most the first and the last 30 of them: what is kept of
     * an output between runs. Cutting the output to its first N characters instead would lose the verdict line, which comes last,
     * whenever something noisy came before it; this keeps the host line (first) and the verdict (last) whatever the noise. Parsing
     * the digest gives what parsing the output gives.
     */
    static String digest(String output) {
        if (output == null) {
            return "";
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String l : output.split("\r?\n", -1)) {
            if (relevant(l)) {
                lines.add(l.length() > KEEP_LINE ? l.substring(0, KEEP_LINE) : l);
            }
        }
        if (lines.size() > 2 * KEEP_LINES) {
            java.util.List<String> kept = new java.util.ArrayList<>(lines.subList(0, KEEP_LINES));
            kept.addAll(lines.subList(lines.size() - KEEP_LINES, lines.size()));
            lines = kept;
        }
        return String.join("\n", lines) + (lines.isEmpty() ? "" : "\n");
    }

    private static int toInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long toLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
