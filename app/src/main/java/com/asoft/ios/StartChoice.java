package com.asoft.ios;

/**
 * iOS 27's start mode: with root (the rooted mode, RootedActivity) or without (the hosted start). The first Start asks on
 * every phone, whatever RootDetect sees (a root can be hidden from apps, so only asking su tells); the answer is kept
 * (RootedPrefs.startMode) and later Starts go that way; the panel's corner menu switches it. The decisions and every text
 * are here, free of Android, so that a JVM test can check them (StartChoiceTest). The dialogs are HostedPanel's.
 */
final class StartChoice {
    private StartChoice() {
    }

    /** The kept mode: not chosen yet, with root, without root. */
    enum Mode {
        UNSET(""), ROOTED("rooted"), ROOTLESS("rootless");

        final String word;

        Mode(String word) {
            this.word = word;
        }

        /** The kept word back as a mode; anything else (nothing kept, an unknown word) is not chosen yet. */
        static Mode of(String word) {
            for (Mode m : values()) {
                if (m != UNSET && m.word.equals(word)) {
                    return m;
                }
            }
            return UNSET;
        }
    }

    /** What a Start tap does. */
    enum Step { ASK, WITH_ROOT, WITHOUT_ROOT }

    /** Where a "with root" came from: the first Start's question, a Start in the kept rooted mode, the menu's switch. */
    enum Origin { QUESTION, KEPT, SWITCH }

    /** Where the root answer leads. */
    enum Next { ROOTED_SCREEN, ASK_ACCESS_OR_ROOTLESS }

    /** Not chosen yet: the question, on every phone. Chosen: that way, without asking. */
    static Step atStart(Mode kept) {
        switch (kept == null ? Mode.UNSET : kept) {
            case ROOTED:
                return Step.WITH_ROOT;
            case ROOTLESS:
                return Step.WITHOUT_ROOT;
            default:
                return Step.ASK;
        }
    }

    /** Root allowed: the rooted screen (which starts on its own); anything else, including no answer yet: ask again or go rootless. */
    static Next afterGrant(RootedGrant.Reading g) {
        return g != null && g.isRoot() ? Next.ROOTED_SCREEN : Next.ASK_ACCESS_OR_ROOTLESS;
    }

    /**
     * The mode kept when the user starts without root from a no-root or no-port dialog. From the question it is the answer:
     * without root. From a kept rooted Start it is this once: a temporary root is gone after every restart, and the next
     * Start should try root again.
     */
    static Mode afterFallback(Origin from) {
        return from == Origin.KEPT ? Mode.ROOTED : Mode.ROOTLESS;
    }

    /** The corner menu's entry: to the other mode. */
    static String switchLabel(Mode kept) {
        return kept == Mode.ROOTED ? SWITCH_TO_ROOTLESS : SWITCH_TO_ROOTED;
    }

    static final String SUBTITLE_EITHER = "Runs on the phone's own CPU and GPU, with or without root. Experimental, dev build.";
    static final String SUBTITLE_ROOTED = "Rooted mode: Android stops while iOS runs and comes back after it. Experimental, dev build.";

    /** The line under iOS 27's title on its panel, for the kept mode (never chosen: both are still open). */
    static String subtitle(Mode kept) {
        if (kept == Mode.ROOTED) {
            return SUBTITLE_ROOTED;
        }
        return kept == Mode.ROOTLESS ? HostedSetupText.PANEL_SUBTITLE : SUBTITLE_EITHER;
    }

    static final String TITLE = "Start iOS 27";

    static final String QUESTION =
            "With root (faster)\n"
            + "iOS runs directly on the phone's own kernel instead of inside this app, so it is clearly faster and smoother. "
            + "Android (One UI) stops while iOS runs and starts again when you come back: until then no calls, messages, "
            + "alarms or notifications come in, emergency calls included, and open Android apps are closed. To come back, "
            + "press both volume keys together for 3 seconds. It is experimental: the phone gets warm, and if Android cannot "
            + "come back in place, the phone restarts instead. A temporary root is enough, even one that is gone after the "
            + "next restart, as long as it lets apps use su.\n"
            + "\n"
            + "Without root\n"
            + "iOS runs inside this app, next to Android. It is slower, but calls and notifications keep working.\n"
            + "\n"
            + "Your answer is kept for the next starts. To change it later, use the ⋯ menu of this panel.";

    static final String WITH_ROOT = "With root";
    static final String WITHOUT_ROOT = "Without root";
    static final String CANCEL = "Cancel";

    static final String ASKING_TITLE = "Asking for root";
    static final String ASKING_TEXT = "Your root manager may ask whether ASoftware may use root. Allow it to continue.";

    static final String START_WITHOUT_ROOT = "Start without root";
    static final String TRY_AGAIN = "Try again";

    static final String SWITCH_TO_ROOTED = "Switch to the rooted mode…";
    static final String SWITCH_TO_ROOTLESS = "Switch to the mode without root";
    static final String NOW_ROOTLESS = "iOS 27 starts without root from now on";
    static final String NOW_ROOTED_TITLE = "Rooted mode on";
    static final String NOW_ROOTED_TEXT =
            "Root is allowed. From now on Start runs iOS 27 with root; the ⋯ menu switches back to the mode without root.";
    static final String START_NOW = "Start now";
    static final String LATER = "Later";

    static final String NO_PORT_TITLE = "No rooted mode for this phone yet";

    private static final String BUSY = "the rooted mode is busy";

    static String noRootTitle(RootedGrant.Reading g) {
        if (g == null) {
            return "Root could not be checked";
        }
        switch (g.answer) {
            case NO_SU:
                return "No root access found";
            case REFUSED:
                return "Root access was not allowed";
            case NO_ANSWER:
                return "No answer from the root manager";
            default:
                return "Root could not be checked";
        }
    }

    /** Why root could not be used, then what is left: the start without root, or (from the menu) the mode as it is. */
    static String noRootText(RootedGrant.Reading g, Origin from) {
        String why;
        if (g == null) {
            why = fault(BUSY);
        } else {
            switch (g.answer) {
                case NO_SU:
                    why = "This app could not run su, so it found no root it can use. If the phone is rooted, the root may be "
                            + "hidden from apps: let ASoftware use it in your root manager (Magisk, KernelSU or APatch) and "
                            + "try again. A temporary root works too.";
                    break;
                case REFUSED:
                    why = "Your root manager did not allow ASoftware. Open the root manager, allow ASoftware, and tap Try again.";
                    break;
                case NO_ANSWER:
                    why = "The root manager did not answer within " + (RootedGrant.WAIT_MS / 1000) + " seconds. Tap Try again "
                            + "and accept its question.";
                    break;
                default:
                    why = fault(g.said.isEmpty() ? "no reason given" : g.said);
            }
        }
        return why + " " + rest(from);
    }

    /** A phone the rooted mode has no port for: @why is RootedDevice.whyNot's sentence. */
    static String noPortText(String why, Origin from) {
        return why + " " + rest(from);
    }

    private static String fault(String detail) {
        return "Asking for root failed (" + detail + "). Tap Try again.";
    }

    private static String rest(Origin from) {
        if (from == Origin.SWITCH) {
            return "iOS 27 stays in the mode without root.";
        }
        if (from == Origin.KEPT) {
            return "You can start iOS 27 without root this time.";
        }
        return "You can start iOS 27 without root now.";
    }
}
