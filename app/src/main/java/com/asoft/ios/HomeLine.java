package com.asoft.ios;

/**
 * The words of the rooted mode's entry on home: its state line and the one detail under it, from what the mode's
 * screen last read from the root script (home never asks root itself, so it never raises a grant prompt) and from the
 * phone's own facts. Pure (HomeLineTest).
 */
final class HomeLine {
    private HomeLine() {}

    /** Nothing read yet; the phone is not supported; not set up; ready to start; a session is open; the last one ended badly. */
    static final int UNKNOWN = 0, UNSUPPORTED = 1, NOT_SET_UP = 2, READY = 3, OPEN = 4, TROUBLE = 5;

    /** @offered the phone is one the mode is offered on; @status what the screen last read (null: nothing yet). */
    static int of(boolean offered, RootedStatus status) {
        if (!offered) {
            return UNSUPPORTED;
        }
        if (status == null || !status.answered) {
            return UNKNOWN;
        }
        if (status.sessionOpen) {
            return OPEN;
        }
        if (status.ready) {
            return status.lastReturn != null && status.lastReturn.equals("failsafe") ? TROUBLE : READY;
        }
        return NOT_SET_UP;
    }

    static String state(int s) {
        switch (s) {
            case UNSUPPORTED:
                return "Not supported on this phone yet";
            case NOT_SET_UP:
                return "Not set up on this phone";
            case READY:
                return "Ready";
            case OPEN:
                return "A session is open";
            case TROUBLE:
                return "Ready, the last return was a restart";
            default:
                return "Experimental, needs root";
        }
    }

    /** The line under the state. */
    static String detail(int s, RootedStatus status) {
        switch (s) {
            case UNSUPPORTED:
                return "Made for the Galaxy S24 Ultra and S25 Ultra.";
            case READY:
            case TROUBLE:
                return status != null && status.image != null
                        ? "iOS " + status.image.version + " runs on this phone's own kernel. Android stops while it runs."
                        : "Android stops while iOS runs.";
            case OPEN:
                return "Hold Volume Up and Volume Down for 3 seconds to go back to Android.";
            case NOT_SET_UP:
                return status != null && status.notReady != null ? status.notReady : "The image set and the runtime are not staged.";
            default:
                return "iOS 27 on this phone's own kernel, not in an emulator. Android stops while it runs.";
        }
    }
}
