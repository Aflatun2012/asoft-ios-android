package com.asoft.ios;

/**
 * Android's phantom process killer against the hosted XNU mode, as pure decisions. iOS 27 runs as 217-279 Linux processes of
 * this app (xnuhost and one per iOS task, all children of the app's process, so "phantom processes" to Android). Android 12 and
 * later keep at most 32 of those per phone and end the rest, which ends the guest; a stock phone has that limit on. Two things
 * lift it: the monitor switched off (Settings.Global settings_enable_monitor_phantom_procs = false, which Developer options >
 * "Disable child process restrictions" writes on Android 14 and later; honoured from Android 12L, API 32), or the limit raised
 * (DeviceConfig activity_manager max_phantom_processes, which only adb's shell may read or write: an app cannot read it).
 *
 * So what an app can know alone is the switch (CrashReport reads it too) and, with its own Wireless debugging pairing
 * (WirelessAdb), both. Without the pairing a switch that is not off leaves the raised-limit case unknown: {@link State#ASSUMED_ON}
 * (the stock default), which the user can answer with "I lifted it another way" ({@link State#ACKNOWLEDGED}); a kill while that
 * stands takes the answer back (HostedService). The Android side (reading, the adb calls, the remembered answer) is
 * HostedPhantomAccess; the words are HostedLimitText. No Android in here: HostedPhantomTest.
 */
final class HostedPhantom {
    private HostedPhantom() {}

    /** The global setting the Developer options switch writes, and the device config of the number. */
    static final String FLAG = "settings_enable_monitor_phantom_procs";
    static final String MAX_NAMESPACE = "activity_manager", MAX_KEY = "max_phantom_processes";
    /** Android's own limit when nothing sets one. */
    static final long ANDROID_DEFAULT = 32;
    /** The largest limit a lift sets (an int's maximum: the number Android's own guides use). */
    static final long LIFTED_MAX = 2147483647L;
    /** The child processes a run needs room for: 217-279 measured on the S25, with room to spare. */
    static final long NEEDED = 400;
    /** The first Android whose monitor switch is honoured (12L); on Android 12 only the number counts. */
    static final int FLAG_SDK = 32;
    /** The first Android with the phantom process limit at all (Android 12). */
    static final int LIMIT_SDK = 31;
    /** The first Android with the Developer options switch. */
    static final int SWITCH_SDK = 34;

    enum State {
        /** Android 11 and older: there is no such limit. */
        NOT_APPLICABLE,
        /** A dev build's dev-gate.txt names "phantom": not asked. */
        SKIPPED,
        /** The monitor is switched off (Developer options, or the setting). */
        MONITOR_OFF,
        /** The limit was read through adb and is high enough. */
        LIFTED,
        /** The user said they lifted it another way and nothing read says otherwise. */
        ACKNOWLEDGED,
        /** Read through adb: the monitor is on and the limit is too low for iOS 27. */
        IN_FORCE,
        /** The monitor is not off and the limit could not be read (no pairing): the stock default is assumed. */
        ASSUMED_ON
    }

    /** What is known about the phone. */
    static final class Reading {
        int sdk;
        /** The global setting's value; null: not set. */
        String monitor;
        /** The limit was read through adb: {@link #max} is the number, or -1 when the config has none (the default applies). */
        boolean maxRead;
        long max = -1;
        boolean acked, skipped;
        /** The app holds a pairing with Wireless debugging that the phone accepts (words only: it decides nothing). */
        boolean paired;
        /** For a pairing: why adb cannot be reached now, as a phrase (HostedAdbReach); null when it is not known to be out of reach. */
        String adbFailure;

        /** The limit in force as far as it is known. */
        long limit() {
            return maxRead && max >= 0 ? max : ANDROID_DEFAULT;
        }
    }

    static State decide(Reading r) {
        if (r.sdk < LIMIT_SDK) {
            return State.NOT_APPLICABLE;
        }
        if (r.skipped) {
            return State.SKIPPED;
        }
        if (r.sdk >= FLAG_SDK && "false".equalsIgnoreCase(r.monitor == null ? "" : r.monitor.trim())) {
            return State.MONITOR_OFF;
        }
        if (r.maxRead) {
            return r.limit() >= NEEDED ? State.LIFTED : State.IN_FORCE;
        }
        return r.acked ? State.ACKNOWLEDGED : State.ASSUMED_ON;
    }

    /** A start must not happen: the limit is on, or may be, and nothing says it is lifted. */
    static boolean blocksStart(State s) {
        return s == State.IN_FORCE || s == State.ASSUMED_ON;
    }

    /** The limit is, or may be, in force: a SIGKILL of xnuhost is blamed on it first. */
    static boolean limitOn(State s) {
        return blocksStart(s);
    }

    // -- through adb's shell

    /** One shell line that prints the switch, a "---" line and the number (each "null" when not set). */
    static String readCommand() {
        return "settings get global " + FLAG + "; echo ---; device_config get " + MAX_NAMESPACE + " " + MAX_KEY;
    }

    /** What {@link #readCommand} printed, read; {@link #parseRead} gives null for an output that is not that. */
    static final class AdbRead {
        /** The switch's value; null: not set. */
        String monitor;
        /** The number; -1: the config has none. */
        long max = -1;
    }

    static AdbRead parseRead(String out) {
        if (out == null) {
            return null;
        }
        String[] lines = out.replace("\r", "").split("\n", -1);
        int sep = -1;
        for (int i = 0; i < lines.length && sep < 0; i++) {
            if (lines[i].trim().equals("---")) {
                sep = i;
            }
        }
        if (sep < 0) {
            return null;
        }
        StringBuilder before = new StringBuilder(), after = new StringBuilder();
        for (int i = 0; i < sep; i++) {
            before.append(lines[i]).append('\n');
        }
        for (int i = sep + 1; i < lines.length; i++) {
            after.append(lines[i]).append('\n');
        }
        String m = before.toString().trim(), n = after.toString().trim();
        // a value that is not set prints the word "null"; an empty section is a read that failed (the shell printed nothing), and
        // is no reading: taken as "not set" it would become the lift's "before" and Undo would delete both settings
        AdbRead r = new AdbRead();
        if (m.equals("null")) {
            r.monitor = null;
        } else if (m.equals("true") || m.equals("false")) {
            r.monitor = m;
        } else {
            return null;
        }
        if (n.equals("null")) {
            r.max = -1;
        } else if (n.matches("\\d{1,12}")) {
            r.max = Long.parseLong(n);
        } else {
            return null;
        }
        return r;
    }

    /** The two settings of a lift, in one shell line. */
    static String applyCommand() {
        return "settings put global " + FLAG + " false; device_config put " + MAX_NAMESPACE + " " + MAX_KEY + " " + LIFTED_MAX;
    }

    /**
     * The shell line that puts the two settings back to what {@link #parseRead} found before the lift (@before): a value that
     * was not set is deleted. Only values {@link #parseRead} accepts are ever put, so nothing from the phone reaches the shell as text.
     */
    static String undoCommand(AdbRead before) {
        String a = before.monitor == null ? "settings delete global " + FLAG
                : "settings put global " + FLAG + " " + (before.monitor.equals("false") ? "false" : "true");
        String b = before.max < 0 ? "device_config delete " + MAX_NAMESPACE + " " + MAX_KEY
                : "device_config put " + MAX_NAMESPACE + " " + MAX_KEY + " " + before.max;
        return a + "; " + b;
    }

    /** Two reads hold the same values (the switch and the number, "not set" being equal to "not set"). */
    static boolean sameValues(AdbRead a, AdbRead b) {
        return a != null && b != null && java.util.Objects.equals(a.monitor, b.monitor) && a.max == b.max;
    }

    /**
     * The values a lift must be undone to: the ones saved when the app first changed anything (@saved, null when it has not), else
     * the ones just read (@fresh). A second lift after a first that changed the switch and then failed reads the switch already
     * changed: that is never the "before".
     */
    static AdbRead beforeToKeep(AdbRead saved, AdbRead fresh) {
        return saved != null ? saved : fresh;
    }

    /**
     * The user's "I lifted it another way" is a guess the app cannot read; a read that shows the limit in force (the number read
     * through adb, the switch not off) contradicts it and takes it back.
     */
    static boolean ackContradicted(Reading r) {
        return r.acked && decide(r) == State.IN_FORCE;
    }

    /**
     * A SIGKILL nobody asked for takes "I lifted it another way" back only when memory was not short: with memory short the kill
     * is the memory one and says nothing against the answer.
     */
    static boolean revokesAck(State state, long lowestAvailKb) {
        return state == State.ACKNOWLEDGED && lowestAvailKb >= CrashText.NOT_SHORT_KB;
    }

    /** The limit's state to blame a kill on: the one read at kill time through adb when there is one, else the one from the start. */
    static State stateForKill(State atStart, State readAtKill) {
        return readAtKill != null ? readAtKill : atStart;
    }

    /** The state after a lift went through (@after is what the read after it found): true when it is lifted for a run. */
    static boolean liftedBy(AdbRead after, int sdk) {
        Reading r = new Reading();
        r.sdk = sdk;
        r.monitor = after.monitor;
        r.maxRead = true;
        r.max = after.max;
        State s = decide(r);
        return s == State.LIFTED || s == State.MONITOR_OFF;
    }

    // -- how a run ended

    /**
     * What follows "xnuhost was ended by signal 9 (KILL)" in the report of a run that ended on its own: Android cut the child
     * processes, when the limit is on or may be, else the memory cause the QEMU path names (CrashText.sigkillText).
     * @sdk the phone's SDK, @state the limit's state when the run started, @lowestAvailKb the lowest MemAvailable sampled while it
     * ran (-1: none, which counts as possibly short).
     */
    static String killText(int sdk, State state, long lowestAvailKb) {
        return killText(sdk, state, state, lowestAvailKb);
    }

    /**
     * As above, with the state the run started in (@atStart) and the one read when it was killed (@state, see
     * {@link #stateForKill}): a limit that was lifted at the start and is on again now (Android or the system reset the number)
     * says so.
     */
    static String killText(int sdk, State atStart, State state, long lowestAvailKb) {
        String memory = "Android ends an app's processes this way when the phone is short of memory";
        boolean memoryShort = lowestAvailKb < CrashText.NOT_SHORT_KB;
        if (sdk < LIMIT_SDK) {
            return "; " + memory;
        }
        if (limitOn(state)) {
            boolean reset = !limitOn(atStart) && atStart != State.NOT_APPLICABLE;
            String on = reset
                    ? "its limit on an app's child processes (Android 12 and later) was lifted when iOS 27 started and is on again now"
                    : state == State.IN_FORCE
                    ? "its limit on an app's child processes (Android 12 and later) is on here and iOS 27 needs about 250"
                    : "its limit on an app's child processes (Android 12 and later) is on unless it was lifted, and the app could not tell";
            return "; Android cut the child processes: " + on + ". " + HostedLimitText.HOW_TO_LIFT_SHORT
                    + (memoryShort ? " The phone was also short of memory, which ends processes the same way." : "");
        }
        if (state == State.ACKNOWLEDGED || state == State.SKIPPED) {
            // the limit was taken as lifted on the user's word: it is the first suspect when memory was fine
            String taken = "Android's limit on an app's child processes, which was taken as lifted but could not be read";
            if (memoryShort) {
                return "; " + memory + ". It may also be " + taken;
            }
            return "; the phone did not look short of memory, so it may be " + taken + ". " + HostedLimitText.HOW_TO_LIFT_SHORT
                    + " Otherwise " + memory;
        }
        boolean lifted = state == State.LIFTED || state == State.MONITOR_OFF;
        return "; " + memory + (lifted ? " (the child process limit is lifted on this phone)" : "");
    }
}
