package com.asoft.ios;

/**
 * iOS 27's small window: Android's picture-in-picture for the hosted screen (HostedScreenActivity). Leaving the screen
 * (Home, another app from Recents) keeps it on the display as a small window instead of hiding it.
 *
 * Why: Android gives an app with a window on the display all the cores at full clock, and an app with none, even one
 * with a foreground service and its notification, four of the eight at a capped clock. Measured on the S25 Ultra
 * (One UI 9, 2026-11-23): iOS 27's start reached its first picture in 41.0 s in the small window and 41.8 s on top,
 * against 310.9 s behind. With the phone's display off the window changes nothing.
 *
 * The window only shows: Android sends no touches into a picture-in-picture window. The pure parts are here, so
 * they are unit-tested (HostedPipTest).
 */
final class HostedPip {
    private HostedPip() {}

    /** What the cover says: iOS is starting, or its display is off. */
    static final int COVER_STARTING = 1, COVER_OFF = 2;

    /**
     * Android refuses a window narrower than 1:2.39 or wider than 2.39:1 (an IllegalArgumentException); kept a step
     * inside both ends, so a float's rounding never lands outside.
     */
    private static final int MIN_NUM = 21, MIN_DEN = 50, MAX_NUM = 119, MAX_DEN = 50;

    /**
     * The window's shape for a frame of @width x @height pixels, as {numerator, denominator} of width : height: the
     * frame's own where Android takes it (960 x 2080 and 1440 x 3120 are 6:13), else the nearest shape it takes. A
     * frame without a size gives the S25 Ultra's 6:13.
     */
    static int[] aspect(int width, int height) {
        if (width <= 0 || height <= 0) {
            return new int[] {6, 13};
        }
        if ((long) width * MIN_DEN < (long) height * MIN_NUM) {
            return new int[] {MIN_NUM, MIN_DEN};
        }
        if ((long) width * MAX_DEN > (long) height * MAX_NUM) {
            return new int[] {MAX_NUM, MAX_DEN};
        }
        int g = gcd(width, height);
        return new int[] {width / g, height / g};
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    /**
     * Whether leaving the screen makes the small window: the setting is on, the phone has picture-in-picture and
     * iOS 27 runs. (A pinned app is not left at all, so the pin needs no word here.)
     */
    static boolean wanted(boolean setting, boolean phoneHasIt, boolean guestRuns) {
        return setting && phoneHasIt && guestRuns;
    }

    /**
     * The cover's words. The full screen's cover says how to wake iOS; the small window takes no touches and is about
     * a third as wide, so it says the state alone, in one short line each.
     */
    static String coverText(int cover, boolean small) {
        if (cover == COVER_OFF) {
            return small ? "iOS's screen\nis off" : "iOS's screen is off\n\ntap to wake";
        }
        return small ? "starting\niOS 27" : "starting iOS 27\n\nthe first picture comes after about a minute";
    }

    /** The cover's text size (sp): 16 on the full screen, 9 in the small window (about 135 dp wide on the S25 Ultra). */
    static float coverTextSize(boolean small) {
        return small ? 9f : 16f;
    }

    /**
     * Whether the window holds the phone's display on. The full screen always does (as before). The small window does
     * while iOS's own display is on or iOS is starting, so a start or a download in it keeps its speed; once iOS has
     * turned its display off, the phone may sleep by its own timer.
     */
    static boolean keepsDisplayOn(boolean small, boolean guestDisplayOff) {
        return !small || !guestDisplayOff;
    }

    /**
     * The window's brightness override. iOS's brightness slider sets the phone's brightness while iOS fills the
     * screen; a small window over another app must not dim that app, so it asks for none (a negative value).
     */
    static float brightness(boolean small, float wanted) {
        return small ? -1f : wanted;
    }

    /** The setting row's value. */
    static String label(boolean on) {
        return on ? "On" : "Off";
    }

    /** The setting's sheet. */
    static String explain() {
        return "When you leave iOS 27's screen (Home, or another app from Recents), it stays on the display as a small "
                + "window (Android's picture-in-picture).\n\n"
                + "Android gives an app with a window on the display all of the phone's cores. With no window iOS 27 "
                + "gets half of them at a low clock and runs 6 to 9 times slower (measured on a Galaxy S25 Ultra: a start "
                + "took 5 minutes instead of 41 seconds).\n\n"
                + "The small window only shows iOS: touches do not reach it. Tap it and choose full screen to come back, "
                + "or drag it to the bottom edge to close it; iOS 27 then keeps running at the slow speed. With the "
                + "phone's display off the window does not help. At full speed the phone uses more power and gets warmer, "
                + "as with iOS 27 in front.";
    }

    /** Said once, the first time the small window appears. */
    static String firstTimeToast() {
        return "iOS 27 stays in a small window, so it keeps its speed. Turn this off in the app's settings.";
    }
}
