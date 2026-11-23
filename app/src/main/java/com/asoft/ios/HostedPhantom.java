package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Android's phantom process killer against the hosted XNU mode, as pure decisions. iOS 27 runs as 217-279 Linux processes of
 * this app (xnuhost and one per iOS task, all children of the app's process, so "phantom processes" to Android). Android 12 and
 * later keep at most 32 of those per phone and end the rest, which ends the guest; a stock phone has that limit on. Two things
 * lift it: the monitor switched off (Settings.Global settings_enable_monitor_phantom_procs = false, or the property that Developer
 * options > "Disable child process restrictions" writes on Android 14 and later; honoured from Android 12L, API 32), or the
 * limit raised (DeviceConfig activity_manager max_phantom_processes, which only adb's shell may read or write: an app cannot read it).
 *
 * So what an app can know alone is the monitor flag (the setting, or the switch's property) and, with its own Wireless debugging
 * pairing (WirelessAdb), the number as well. A start needs the limit SEEN lifted: the app's own read of the setting or of the
 * switch's property, or the number read through its pairing. The user's word is not taken: a phone where nothing shows it lifted
 * ({@link State#ASSUMED_ON}, {@link State#IN_FORCE}) gets no start. Where it cannot be lifted at all ({@link State#CANNOT_LIFT})
 * a start happens only from the warning on the limit's screen, each time ({@link #mayStart}; the owner's decision of 2026-11-23).
 * The Android side (reading, the adb calls) is HostedPhantomAccess; the words are HostedLimitText. No Android in here:
 * HostedPhantomTest.
 */
final class HostedPhantom {
    private HostedPhantom() {}

    /** The monitor flag's global setting, and the device config of the number. */
    static final String FLAG = "settings_enable_monitor_phantom_procs";
    static final String MAX_NAMESPACE = "activity_manager", MAX_KEY = "max_phantom_processes";
    /**
     * The system property the Developer options switch writes, and the only thing it writes ("false" = restrictions disabled =
     * monitor off, "true" = monitor on): the global setting of the same name stays unset (read on a Galaxy S25, Android 17).
     * Android itself reads the global setting first, then this property, then its default (on). By AOSP's source, 12L to 17:
     * FeatureFlagUtils.isEnabled has that order and setEnabled writes the property alone; Settings' switch (from Android 14) calls
     * setEnabled, and puts the property back to "true" when Developer options are turned off. The property's SELinux type is
     * system_prop, which apps may read (private/domain.te, 14 to 17).
     */
    static final String PROPERTY = "persist.sys.fflag.override." + FLAG;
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

    /** What each Android offers for lifting the limit ({@link #waysFor}); the words say it by this table and the tests pin it. */
    enum Ways {
        /** Android 11 and older (SDK 30 and less): there is no limit. */
        NO_LIMIT,
        /** Android 12 (SDK 31): the limit exists and only the number counts (device_config, adb's shell only); no switch. */
        NUMBER_BY_ADB,
        /** Android 12L and 13 (SDK 32-33): the monitor flag is honoured as well (settings put global, adb's shell); no switch in Settings. */
        FLAG_OR_NUMBER_BY_ADB,
        /** Android 14 and later (SDK 34 and more): Developer options > "Disable child process restrictions" (it writes {@link #PROPERTY}). */
        DEVELOPER_SWITCH
    }

    static Ways waysFor(int sdk) {
        if (sdk < LIMIT_SDK) {
            return Ways.NO_LIMIT;
        }
        if (sdk < FLAG_SDK) {
            return Ways.NUMBER_BY_ADB;
        }
        return sdk < SWITCH_SDK ? Ways.FLAG_OR_NUMBER_BY_ADB : Ways.DEVELOPER_SWITCH;
    }

    enum State {
        /** Android 11 and older: there is no such limit. */
        NOT_APPLICABLE,
        /** A dev build's dev-gate.txt names "phantom": not asked. */
        SKIPPED,
        /** The monitor is switched off (Developer options, or the setting). */
        MONITOR_OFF,
        /** The limit was read through adb and is high enough. */
        LIFTED,
        /** Read through adb: the monitor is on and the limit is too low for iOS 27. */
        IN_FORCE,
        /** The monitor is not off and the limit could not be read (no pairing): the stock default is assumed. */
        ASSUMED_ON,
        /**
         * The limit is on or may be, and Developer options and adb are blocked by the phone's administrator: it cannot be lifted
         * here. Such a phone starts iOS 27 only from the warning on the limit's screen ({@link #startsAfterWarning}).
         */
        CANNOT_LIFT
    }

    /** What is known about the phone. */
    static final class Reading {
        int sdk;
        /** The global setting's value; null: not set. */
        String monitor;
        /**
         * {@link #PROPERTY} as read: "true" or "false"; null: not set, or not readable by this app (the two cannot be told apart:
         * both read as empty).
         */
        String property;
        /**
         * {@link #monitor} or {@link #property} is not this app's own read: the read through adb filled it in where the app's own
         * gave nothing (for the log: it tells a phone that does not let apps read the value from one where it is not set).
         */
        boolean monitorViaAdb, propertyViaAdb;
        /** Developer options and adb are blocked on this phone by its administrator. */
        boolean devBlocked;
        /** The limit was read through adb: {@link #max} is the number, or -1 when the config has none (the default applies). */
        boolean maxRead;
        long max = -1;
        boolean skipped;
        /** The app holds a pairing with Wireless debugging that the phone accepts (words only: it decides nothing). */
        boolean paired;
        /** For a pairing: why adb cannot be reached now, as a phrase (HostedAdbReach); null when it is not known to be out of reach. */
        String adbFailure;

        /** The limit in force as far as it is known. */
        long limit() {
            return maxRead && max >= 0 ? max : ANDROID_DEFAULT;
        }

        /**
         * The monitor flag the way Android reads it: the global setting when it is "true" or "false", else the property when it
         * is, else null (Android's default: on). Lower case.
         */
        String monitorInForce() {
            String m = bool(monitor);
            return m != null ? m : bool(property);
        }

        /** The global setting holds a value, so it decides and the switch's property is not looked at. */
        boolean settingDecides() {
            return bool(monitor) != null;
        }

        private static String bool(String v) {
            String t = v == null ? "" : v.trim().toLowerCase(Locale.ROOT);
            return t.equals("true") || t.equals("false") ? t : null;
        }
    }

    static State decide(Reading r) {
        if (r.sdk < LIMIT_SDK) {
            return State.NOT_APPLICABLE;
        }
        if (r.skipped) {
            return State.SKIPPED;
        }
        if (r.sdk >= FLAG_SDK && "false".equals(r.monitorInForce())) {
            return State.MONITOR_OFF;
        }
        if (r.maxRead) {
            if (r.limit() >= NEEDED) {
                return State.LIFTED;
            }
            return r.devBlocked ? State.CANNOT_LIFT : State.IN_FORCE;
        }
        return r.devBlocked ? State.CANNOT_LIFT : State.ASSUMED_ON;
    }

    /** A start must not happen: the limit is on, or may be, it can be lifted on this phone, and the app does not see it lifted. */
    static boolean blocksStart(State s) {
        return s == State.IN_FORCE || s == State.ASSUMED_ON;
    }

    /**
     * The limit is on, or may be, and cannot be lifted on this phone: a start happens only from the warning on the limit's screen,
     * and that is asked again at every start (nothing is kept of the answer).
     */
    static boolean startsAfterWarning(State s) {
        return s == State.CANNOT_LIFT;
    }

    /** The panel's Start opens the limit's screen instead of starting: the steps to lift it, or the warning. */
    static boolean opensLimitScreen(State s) {
        return blocksStart(s) || startsAfterWarning(s);
    }

    /**
     * A start may go ahead. @warned: it was asked for from the warning on the limit's screen, which opens a phone where the limit
     * cannot be lifted and nothing else: where it can be lifted the start waits for that, warning or not.
     */
    static boolean mayStart(State s, boolean warned) {
        return !blocksStart(s) && (!startsAfterWarning(s) || warned);
    }

    /** The limit is, or may be, in force: a SIGKILL of xnuhost is blamed on it first. */
    static boolean limitOn(State s) {
        return blocksStart(s) || s == State.CANNOT_LIFT;
    }

    // -- through adb's shell

    /**
     * One shell line that prints the setting, a "---" line, the number (each "null" when not set), another "---" line and the
     * Developer switch's property as "p=" and its value.
     */
    static String readCommand() {
        return "settings get global " + FLAG + "; echo ---; device_config get " + MAX_NAMESPACE + " " + MAX_KEY
                + "; echo ---; echo p=$(getprop " + PROPERTY + ")";
    }

    /** What {@link #readCommand} printed, read; {@link #parseRead} gives null for an output that is not that. */
    static final class AdbRead {
        /** The setting's value; null: not set. */
        String monitor;
        /** The number; -1: the config has none. */
        long max = -1;
        /** The Developer switch's property: "true" or "false"; null: not set. */
        String property;
    }

    static AdbRead parseRead(String out) {
        if (out == null) {
            return null;
        }
        List<StringBuilder> sections = new ArrayList<>();
        sections.add(new StringBuilder());
        for (String line : out.replace("\r", "").split("\n", -1)) {
            if (line.trim().equals("---")) {
                sections.add(new StringBuilder());
            } else {
                sections.get(sections.size() - 1).append(line).append('\n');
            }
        }
        if (sections.size() != 3) {
            return null;
        }
        String m = sections.get(0).toString().trim(), n = sections.get(1).toString().trim(), p = sections.get(2).toString().trim();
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
        // getprop prints an empty line for a property that is not set, so "p=" is "not set"
        if (p.equals("p=")) {
            r.property = null;
        } else if (p.equals("p=true") || p.equals("p=false")) {
            r.property = p.substring(2);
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
     * was not set is deleted. Only values {@link #parseRead} accepts are ever put, so nothing from the phone reaches the shell as
     * text. The property is the Developer switch's: the app never writes it, so it is not restored.
     */
    static String undoCommand(AdbRead before) {
        String a = before.monitor == null ? "settings delete global " + FLAG
                : "settings put global " + FLAG + " " + (before.monitor.equals("false") ? "false" : "true");
        String b = before.max < 0 ? "device_config delete " + MAX_NAMESPACE + " " + MAX_KEY
                : "device_config put " + MAX_NAMESPACE + " " + MAX_KEY + " " + before.max;
        return a + "; " + b;
    }

    /**
     * Two reads hold the same values (the setting and the number, "not set" being equal to "not set"). The property is the
     * Developer switch's and the app never writes it, so it is not compared.
     */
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

    /** The limit's state to blame a kill on: the one read at kill time through adb when there is one, else the one from the start. */
    static State stateForKill(State atStart, State readAtKill) {
        return readAtKill != null ? readAtKill : atStart;
    }

    /** The state after a lift went through (@after is what the read after it found): true when it is lifted for a run. */
    static boolean liftedBy(AdbRead after, int sdk) {
        Reading r = new Reading();
        r.sdk = sdk;
        r.monitor = after.monitor;
        r.property = after.property;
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
                    : state == State.IN_FORCE || state == State.CANNOT_LIFT
                    ? "its limit on an app's child processes (Android 12 and later) is on here and iOS 27 needs about 250"
                    : "its limit on an app's child processes (Android 12 and later) is on unless it was lifted, and the app could not tell";
            // where it cannot be lifted there is no way out to name: what the warning before the start said, in short
            String next = state == State.CANNOT_LIFT ? HostedLimitText.CANNOT_LIFT_SHORT : HostedLimitText.HOW_TO_LIFT_SHORT;
            return "; Android cut the child processes: " + on + ". " + next
                    + (memoryShort ? " The phone was also short of memory, which ends processes the same way." : "");
        }
        if (state == State.SKIPPED) {
            // a dev file skipped the check: the limit is the first suspect when memory was fine
            String taken = "Android's limit on an app's child processes, which a dev build was told not to check";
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
