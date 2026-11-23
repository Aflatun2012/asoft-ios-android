package com.asoft.ios;

/**
 * What iOS 27's Start asks on a phone where the rooted mode can run: with root or without. The decisions and every text
 * are here, free of Android, so that a JVM test can check them (StartChoiceTest). The dialogs are HostedPanel's.
 */
final class StartChoice {
    private StartChoice() {
    }

    /** Where the root answer leads. */
    enum Next { ROOTED_SCREEN, ASK_ACCESS_OR_ROOTLESS }

    /** The question is asked only where the rooted mode can run at all; elsewhere Start goes the rootless way as before. */
    static boolean asks(boolean rootedFitsPhone) {
        return rootedFitsPhone;
    }

    /** Root allowed: the rooted screen (which starts on its own); anything else, including no answer yet: ask again or go rootless. */
    static Next afterGrant(RootedGrant.Reading g) {
        return g != null && g.isRoot() ? Next.ROOTED_SCREEN : Next.ASK_ACCESS_OR_ROOTLESS;
    }

    static final String TITLE = "Start iOS 27";

    static final String QUESTION =
            "With root (faster)\n"
            + "iOS runs directly on the phone's own kernel instead of inside this app, so it is clearly faster and smoother. "
            + "Android (One UI) stops while iOS runs and starts again when you come back: until then no calls, messages, "
            + "alarms or notifications come in, emergency calls included, and open Android apps are closed. To come back, "
            + "press both volume keys together for 3 seconds. It is experimental: the phone gets warm, and if Android cannot "
            + "come back in place, the phone restarts instead.\n"
            + "\n"
            + "Without root\n"
            + "iOS runs inside this app, next to Android. It is slower, but calls and notifications keep working.";

    static final String WITH_ROOT = "With root";
    static final String WITHOUT_ROOT = "Without root";
    static final String CANCEL = "Cancel";

    static final String ASKING_TITLE = "Asking for root";
    static final String ASKING_TEXT = "Your root manager may ask whether ASoftware may use root. Allow it to continue.";

    static final String START_WITHOUT_ROOT = "Start without root";
    static final String TRY_AGAIN = "Try again";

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

    static String noRootText(RootedGrant.Reading g) {
        if (g == null) {
            return fault(BUSY);
        }
        switch (g.answer) {
            case NO_SU:
                return "This phone shows no root access that this app can use. To use the faster mode, root the phone and allow "
                        + "ASoftware in your root manager (Magisk, KernelSU or APatch), then tap Start again. "
                        + "Or start iOS 27 without root now.";
            case REFUSED:
                return "Your root manager did not allow ASoftware. Open the root manager, allow ASoftware, and tap Try again; "
                        + "or start iOS 27 without root now.";
            case NO_ANSWER:
                return "The root manager did not answer within " + (RootedGrant.WAIT_MS / 1000) + " seconds. Tap Try again and "
                        + "accept its question, or start iOS 27 without root now.";
            default:
                return fault(g.said.isEmpty() ? "no reason given" : g.said);
        }
    }

    private static String fault(String detail) {
        return "Asking for root failed (" + detail + "). Tap Try again, or start iOS 27 without root now.";
    }
}
