package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;

/**
 * The words about Android's child process limit (HostedPhantom) that more than one place says: the home panel's warning, the
 * refusal of a start, the screen with the steps (HostedLimitActivity), the dialog that asks before the app changes two
 * settings, and the end of a run that Android cut. Plain functions, so a JVM test pins them (HostedPhantomTest); no Android in here.
 */
final class HostedLimitText {
    private HostedLimitText() {}

    /** The way out, short, for the end of a report. */
    static final String HOW_TO_LIFT_SHORT = "Developer options > \"Disable child process restrictions\" (Android 14 and later) lifts it,"
            + " and Start on the home screen shows the other ways.";

    /** What the limit is and why iOS 27 meets it, and why the app starts iOS 27 only once it sees the limit lifted. */
    static final String WHY = "iOS 27 runs as about 250 small processes of this app, one for each of its own tasks. Android 12 and later"
            + " end an app's child processes past a limit of " + HostedPhantom.ANDROID_DEFAULT + ", so iOS 27 would be cut off soon after it starts."
            + " That is why the app starts iOS 27 only once it sees the limit lifted: measured on a phone with the limit on, leaving the app"
            + " a minute after Start ended 108 of its 140 processes at once.";

    /** The panel's warning line under a phone that passes the gate; null when the limit is no concern. */
    static String panelWarning(HostedPhantom.State s) {
        if (s == HostedPhantom.State.IN_FORCE) {
            return "Android's limit on child processes is on, which would cut iOS 27 off. Start shows how to lift it.";
        }
        if (s == HostedPhantom.State.ASSUMED_ON) {
            return "Android's limit on child processes has to be lifted before iOS 27 starts, and the app does not see it lifted. Start shows how.";
        }
        if (s == HostedPhantom.State.CANNOT_LIFT) {
            return "Android's limit on child processes cannot be lifted on this phone (its administrator blocks Developer options), so iOS 27 does not start here.";
        }
        return null;
    }

    /** Why a start did not happen, for the toast and the service's log; null when the limit is no obstacle. */
    static String refusal(HostedPhantom.State s) {
        if (s == HostedPhantom.State.IN_FORCE) {
            return "Android's limit on child processes is on: iOS 27 would be cut off. Lift it first (Start on the home screen shows how).";
        }
        if (s == HostedPhantom.State.ASSUMED_ON) {
            return "Android's limit on child processes has to be lifted first, and the app does not see it lifted. Start on the home screen shows how.";
        }
        if (s == HostedPhantom.State.CANNOT_LIFT) {
            return "Android's limit on child processes cannot be lifted here: this phone's administrator blocks Developer options. iOS 27 does not start on this phone.";
        }
        return null;
    }

    /** The screen's heading. */
    static String headline(HostedPhantom.State s) {
        return s == HostedPhantom.State.IN_FORCE ? "Android's child process limit is on"
                : s == HostedPhantom.State.ASSUMED_ON ? "Android's child process limit has to be lifted"
                : s == HostedPhantom.State.CANNOT_LIFT ? "Android's child process limit cannot be lifted here"
                : "Android's child process limit is lifted";
    }

    /** The monitor flag as the app read it, in the words of this Android (the switch where there is one, else the setting). */
    private static String flagWords(HostedPhantom.Reading r) {
        String f = r.monitorInForce();
        switch (HostedPhantom.waysFor(r.sdk)) {
            case DEVELOPER_SWITCH:
                if (r.settingDecides()) {
                    // Android reads the setting before the switch's property: a setting that is there decides, whatever the switch says
                    return "the setting " + HostedPhantom.FLAG + " is " + f + ", which Android reads before the switch in Developer options";
                }
                // the switch ON means the limit is lifted (the property reads "false"): never say "the switch is off" for the flag
                return "\"Disable child process restrictions\" in Developer options is "
                        + (f == null ? "not on, as far as the app can read" : f.equals("false") ? "on" : "off");
            case NUMBER_BY_ADB:
                return "the setting " + HostedPhantom.FLAG + " is " + (f == null ? "not set" : f) + " (Android 12 ignores it)";
            default:
                return "the setting " + HostedPhantom.FLAG + " is " + (f == null ? "not set" : f);
        }
    }

    /** What the app found, in a line under the heading. */
    static String finding(HostedPhantom.State s, HostedPhantom.Reading r) {
        switch (s) {
            case IN_FORCE:
                return "Read through Wireless debugging: the limit is " + r.limit() + " child processes"
                        + (r.maxRead && r.max < 0 ? " (Android's own, nothing sets another)" : "") + ", and " + flagWords(r) + ".";
            case ASSUMED_ON:
                return "The app does not see the limit lifted: " + flagWords(r) + ". The limit's number can only be read through adb, and "
                        + pairingNow(r.paired, r.adbFailure) + ", so the limit does not count as lifted.";
            case CANNOT_LIFT:
                return "Developer options are blocked on this phone by its administrator (a work profile or a device policy), so neither the"
                        + " switch nor Wireless debugging can lift the limit, and iOS 27 does not start here.";
            case LIFTED:
                return "Read through Wireless debugging: the limit is " + r.limit() + ", enough for iOS 27.";
            case MONITOR_OFF:
                return "Read: " + flagWords(r) + ", so Android does not end child processes.";
            case SKIPPED:
                return "Not checked: dev-gate.txt names \"phantom\".";
            default:
                return "This Android has no such limit.";
        }
    }

    /**
     * What the app read, in one line for the log. A value the app's own read did not give and adb's did says "only through adb":
     * on such a phone an app cannot read it itself.
     */
    static String readSummary(HostedPhantom.Reading r) {
        return "setting " + (r.monitor == null ? "not set" : r.monitor + (r.monitorViaAdb ? " (only through adb)" : ""))
                + ", switch property " + (r.property == null ? "not set" : r.property + (r.propertyViaAdb ? " (only through adb)" : ""))
                + ", number " + (!r.maxRead ? "not read" : r.max < 0 ? "not set" : String.valueOf(r.max))
                + (r.devBlocked ? ", developer options blocked" : "");
    }

    /**
     * Under the Settings steps of an Android with the switch, while the app does not see the limit lifted: some phones do not let an
     * app read the switch, and Wireless debugging reads it.
     */
    static String switchUnseenNote() {
        return "If the switch is on and this screen still does not see it, this phone does not let apps read that switch."
                + " Pair Wireless debugging below and the app reads it through that.";
    }

    /**
     * Under the steps: what switches it back. Settings' own code does that when Developer options are turned off (Android 14 to 17,
     * PhantomProcessPreferenceController.onDeveloperOptionsSwitchDisabled), and the next Start then finds the limit on again.
     */
    static final String SWITCH_RESET_NOTE = "It stays on until Developer options themselves are switched off: Android then switches it back,"
            + " and this screen returns.";

    /** The numbered steps of the Settings way for this Android; empty where there is no switch (Android 12 and 13). */
    static List<String> settingsSteps(int sdk) {
        List<String> steps = new ArrayList<>();
        if (sdk >= HostedPhantom.SWITCH_SDK) {
            steps.add("Tap Open Developer options below.");
            steps.add("Find \"Disable child process restrictions\" (in the Apps part of the list, or search for \"child process\") and switch it on.");
            steps.add("Come back here and tap Check again.");
        }
        return steps;
    }

    /** The paragraph for an Android with no switch: the computer's adb, and the app's own way below. */
    static String noSwitchNote(int sdk) {
        if (sdk < HostedPhantom.FLAG_SDK) {
            // Android 12 has no monitor flag: only the number counts, and an app can read that only through adb
            return "Android 12 has no switch for this in Settings, and only the limit's number counts there, which an app can read only"
                    + " through adb. Use the Wireless debugging way below: the app sets the number and reads it back. A computer's adb"
                    + " can set it as well (adb shell device_config put " + HostedPhantom.MAX_NAMESPACE + " " + HostedPhantom.MAX_KEY + " "
                    + HostedPhantom.LIFTED_MAX + "), but the app still needs the pairing below to see it.";
        }
        return "Android " + (sdk >= 33 ? "13" : "12L") + " has no switch for this in Settings. Use the Wireless debugging way below,"
                + " or from a computer with adb: adb shell settings put global " + HostedPhantom.FLAG + " false (then Check again).";
    }

    /** The button of the app's own way, by whether the pairing is there. */
    static String liftButton(boolean paired) {
        return paired ? "Lift it for me…" : "Pair Wireless debugging to lift it for me";
    }

    /**
     * How the app stands with Wireless debugging, in the one wording the screen uses wherever it says so: not paired; paired but out
     * of reach now (@unreachable, a phrase from HostedAdbReach: Wi-Fi off, Wireless debugging off, its port not found); paired with
     * nothing known against it. Starts with "this app" (the lift offer capitalises it).
     */
    static String pairingNow(boolean paired, String unreachable) {
        if (!paired) {
            return "this app is not paired with Wireless debugging";
        }
        if (unreachable != null) {
            return "this app is paired with Wireless debugging but cannot reach it now (" + unreachable + ")";
        }
        return "this app is paired with Wireless debugging but has not read through it yet (tap Check again)";
    }

    /** What the way through Wireless debugging is, under its button; @unreachable: why a paired app cannot reach it now (null: not known to be out of reach). */
    static String liftOffer(boolean paired, String unreachable) {
        if (!paired) {
            return "The app can set it itself through Wireless debugging, once you have paired it (Android 11 and later; Developer options"
                    + " > Wireless debugging > Pair device with pairing code). It asks you before it changes anything.";
        }
        if (unreachable != null) {
            String s = pairingNow(true, unreachable);
            return Character.toUpperCase(s.charAt(0)) + s.substring(1) + ". Fix that (Wi-Fi on, Wireless debugging on in Developer options)"
                    + " and tap Check again. It asks you before it changes anything.";
        }
        return "The app is paired with Wireless debugging. It asks you before it changes anything.";
    }

    /** "now: X" for a value read through adb; @read false: it could not be read. */
    private static String now(boolean read, String v) {
        return !read ? "could not be read" : v == null ? "not set" : v;
    }

    /**
     * The dialog before the app changes anything: exactly the two settings with what they are now and what they become, what
     * that does, and the two ways back. @before is what adb read just now.
     */
    static String confirmBody(HostedPhantom.AdbRead before) {
        return confirmBody(before, false);
    }

    /** As above; @appliedEarlier: the app lifted the limit before and has not undone it, so Undo goes back to the values from before that. */
    static String confirmBody(HostedPhantom.AdbRead before, boolean appliedEarlier) {
        String max = before.max < 0 ? "not set (Android's own " + HostedPhantom.ANDROID_DEFAULT + ")" : String.valueOf(before.max);
        return (appliedEarlier ? "The app changed these settings earlier and has not undone it (or that change stopped half way). Undo still"
                + " goes back to the values from before the first change.\n\n" : "")
                + "The app will change two settings of the whole phone through its Wireless debugging pairing (adb's shell on this phone):\n\n"
                + "• device_config " + HostedPhantom.MAX_NAMESPACE + " " + HostedPhantom.MAX_KEY + ": now " + max + ", becomes "
                + HostedPhantom.LIFTED_MAX + "\n"
                + "• global setting " + HostedPhantom.FLAG + ": now " + now(true, before.monitor) + ", becomes false\n\n"
                + "That has the same effect as Developer options > \"Disable child process restrictions\" on Android 14 and later: Android stops"
                + " ending the child processes of every app, not only this one's.\n\n"
                + "To undo it: tap Undo on this screen (the app puts both back to what they are now)."
                + " Android can also reset the first one by itself; this screen comes back then.";
    }

    static final String CONFIRM_TITLE = "Lift Android's child process limit?";

    /** The result of a lift, after the read that checks it. */
    static String liftResult(boolean lifted, String error) {
        if (error != null) {
            return "It did not work: " + error;
        }
        return lifted ? "Done: Android no longer ends this app's child processes. Undo puts both settings back."
                : "The settings were written, but a read afterwards still shows the limit on. Check again in a moment, or use Developer options.";
    }

    /** The undo's result. */
    static String undoResult(String error) {
        return error != null ? "It did not work: " + error : "Both settings are back to what they were before the app changed them.";
    }

    /** "switch X, limit N" for a read, as the undo's message says it. */
    private static String values(HostedPhantom.AdbRead r) {
        return "switch " + (r.monitor == null ? "not set" : r.monitor) + ", limit " + (r.max < 0 ? "not set" : String.valueOf(r.max));
    }

    /** What an undo found when the settings did not hold the saved values after it. */
    static String undoMismatch(HostedPhantom.AdbRead saved, HostedPhantom.AdbRead after) {
        return "the settings did not go back: they read " + values(after) + " now, and should be " + values(saved)
                + ". The app keeps the values to go back to: tap Undo again, or put them back from a computer with adb";
    }

    /** What the screen says about a lift the app did earlier (null: it did none). */
    static String undoOffer(boolean appliedByApp) {
        return appliedByApp ? "The app changed these settings earlier. Undo puts them back to what they were." : null;
    }
}
