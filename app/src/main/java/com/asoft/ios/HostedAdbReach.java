package com.asoft.ios;

import java.io.IOException;

/**
 * Whether asking adb through the Wireless debugging pairing (WirelessAdb) has a chance right now, and what a try that failed teaches
 * the ones after it. A read for the child process limit is asked by Start, by the limit screen and by the service one after the
 * other; each one used to look for adbd's port on its own (two searches of 6 s each, so about 24 s of Start in all when the phone was
 * paired and Wireless debugging could not be reached). Now:
 * - what cannot succeed is not tried at all (not paired, the key refused, no Wi-Fi, Wireless debugging off): an answer at once;
 * - a try that failed is remembered for {@link #MEMO_MS} as long as nothing it depended on has changed (Wi-Fi, Wireless debugging's
 *   switch, a new pairing): the next calls fail at once with the same words;
 * - a read nobody asked for looks for the port for {@link #SEARCH_MS} only; one the user asked for ({@code force}) ignores the memory
 *   and waits the usual time.
 * Plain functions over small facts, so a JVM test pins them (HostedAdbReachTest); no Android in here.
 */
final class HostedAdbReach {
    private HostedAdbReach() {}

    /** How long a failed try stands in for the next ones while nothing it depended on has changed. */
    static final long MEMO_MS = 120_000L;
    /** How long a read that nobody asked for (Start, the service, the screen opening) looks for adbd's port; WirelessAdb's own is 6 s. */
    static final int SEARCH_MS = 3_000;

    /** What the phone says about the pairing and the network; the ints are 1 yes, 0 no, -1 cannot tell. */
    static final class Facts {
        /** Android 11 or later: it has Wireless debugging. */
        boolean supported = true;
        boolean paired, refused;
        /** Wireless debugging's switch in Developer options. */
        int wirelessDebugging = -1;
        /** Connected to a Wi-Fi network (Wireless debugging needs one). */
        int wifi = -1;
        /** WirelessAdb.epoch: changes with each pairing made or forgotten. */
        int epoch;
    }

    /** adb was not asked, or did not answer; the message is a sentence without a full stop, for the screen. */
    static final class Unreachable extends IOException {
        Unreachable(String why) {
            super(why);
        }
    }

    /** One read through adb's shell (WirelessAdb): blocking, throws when it cannot get an answer. */
    interface Reader {
        HostedPhantom.AdbRead read() throws IOException;
    }

    /** Why adb cannot be asked now, as a phrase for the screen (no full stop); null when a try has a chance. */
    static String cannot(Facts f) {
        if (!f.supported) {
            return "Wireless debugging needs Android 11 or later";
        }
        if (!f.paired) {
            return "the app is not paired with Wireless debugging";
        }
        if (f.refused) {
            return "the phone no longer accepts the app's key, so it has to be paired again";
        }
        if (f.wifi == 0) {
            return "the phone is not connected to Wi-Fi, which Wireless debugging needs";
        }
        if (f.wirelessDebugging == 0) {
            return "Wireless debugging is switched off in Developer options";
        }
        return null;
    }

    /** What a failed try depended on: when this changes, the memory of the failure no longer counts. */
    static String key(Facts f) {
        return f.wifi + "/" + f.wirelessDebugging + "/" + f.epoch + "/" + (f.refused ? "r" : "-");
    }

    /** A message as a phrase for the middle of a sentence: one line, no full stop or question mark at the end, not too long. */
    static String plain(String s) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        while (!t.isEmpty() && ".?!:;,".indexOf(t.charAt(t.length() - 1)) >= 0) {
            t = t.substring(0, t.length() - 1).trim();
        }
        if (t.isEmpty()) {
            return "adb did not answer";
        }
        return t.length() > 140 ? t.substring(0, 140).trim() + "…" : t;
    }

    /** The last try that failed. */
    static final class Memo {
        private boolean has;
        private long at;
        private String key, reason;

        synchronized void failed(long nowMs, String key, String reason) {
            has = true;
            at = nowMs;
            this.key = key;
            this.reason = reason;
        }

        /** The reason of a failure that still counts (young enough, nothing it depended on changed); else null. */
        synchronized String recent(long nowMs, String key) {
            if (!has || !this.key.equals(key) || nowMs < at || nowMs - at >= MEMO_MS) {
                return null;
            }
            return reason;
        }

        synchronized void forget() {
            has = false;
        }
    }

    /**
     * One read through adb, or the reason there is none. Throws {@link Unreachable} without calling @reader when the facts rule it out
     * or (unless @force, a read the user asked for) a try failed a moment ago and nothing changed since; a failure of @reader is
     * remembered and thrown on. A read that worked wipes the memory.
     */
    static HostedPhantom.AdbRead fetch(Facts f, long nowMs, boolean force, Memo memo, Reader reader) throws IOException {
        String ruledOut = cannot(f);
        if (ruledOut != null) {
            // Wi-Fi or Wireless debugging went off (or the pairing is gone): a failure from before it does not describe what comes
            // after it, when they are on again
            memo.forget();
            throw new Unreachable(ruledOut);
        }
        String failedBefore = force ? null : memo.recent(nowMs, key(f));
        if (failedBefore != null) {
            throw new Unreachable(failedBefore);
        }
        try {
            HostedPhantom.AdbRead r = reader.read();
            memo.forget();
            return r;
        } catch (IOException e) {
            memo.failed(nowMs, key(f), plain(e.getMessage()));
            throw e;
        }
    }

    /** Why adb is out of reach as far as is known without asking it: a rule-out, else a failure that still counts; null: not known to be. */
    static String trouble(Facts f, long nowMs, Memo memo) {
        String why = cannot(f);
        return why != null ? why : memo.recent(nowMs, key(f));
    }
}
