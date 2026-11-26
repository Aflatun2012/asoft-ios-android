package com.asoft.ios;

/**
 * "Pause after this step" (PauseAfterTest): what the setup screens and the notification offer, and when the pause takes
 * effect. A step that cannot stop halfway (the guest's first boot, a helper VM build that would have to start over) has
 * no Pause; there the user can ask for a pause that comes when the step has ended, before the next one begins. The request
 * stops, holds or interrupts nothing: SetupService only looks at it between two steps (Progress.between).
 */
final class PauseAfter {
    /** What a tap on the setup's main button does. */
    enum Tap { RESUME, PAUSE, PAUSE_AFTER, DROP_REQUEST }

    /** The status line while the request waits for the step to end. */
    static final String PENDING_TEXT = "Pausing after this step…";

    private PauseAfter() {
    }

    /**
     * What a tap on the button does: Resume when paused; Pause when the step can stop at once (that Pause also ends a
     * pending request); otherwise the request is made, or dropped when it is already made.
     */
    static Tap tap(boolean paused, boolean pausableNow, boolean requested) {
        if (paused) {
            return Tap.RESUME;
        }
        if (pausableNow) {
            return Tap.PAUSE;
        }
        return requested ? Tap.DROP_REQUEST : Tap.PAUSE_AFTER;
    }

    /** The button's text for the same three facts, as the screens show it for a running setup. */
    static String label(boolean paused, boolean pausableNow, boolean requested) {
        switch (tap(paused, pausableNow, requested)) {
            case RESUME: return "Resume";
            case PAUSE: return "Pause";
            case DROP_REQUEST: return "Don't pause";
            default: return "Pause after this step";
        }
    }

    /** The status line while a request waits; empty otherwise (paused already, or the step can pause at once). */
    static String status(boolean paused, boolean requested) {
        return requested && !paused ? PENDING_TEXT : "";
    }

    /** The notification's text: the step's own, with the pending request after it. */
    static String noteText(String text, boolean requested, boolean paused) {
        return requested && !paused ? text + "\n" + PENDING_TEXT : text;
    }

    /** Whether the service accepts a request now: a setup runs, it is not paused or pausing, and the step cannot pause at once. */
    static boolean canRequest(boolean running, boolean paused, boolean pauseAsked, boolean pausableNow) {
        return running && !paused && !pauseAsked && !pausableNow;
    }

    /**
     * Whether the setup pauses at this boundary (between a step that ended and the next one): a request is pending and no
     * Cancel is. The request is used up then.
     */
    static boolean takesEffect(boolean requested, boolean cancelled) {
        return requested && !cancelled;
    }
}
