package com.asoft.ios;

/**
 * The home screen's line "Nothing is set up yet. Tap Set up ...": shown while no system is there and no setup runs.
 * It counted iOS 16, iOS 26 and watchOS only, so a phone whose one system was iOS 27 kept reading that nothing was
 * set up, above a card that said Ready (S25, 2026-11-29).
 */
final class HomeHint {
    private HomeHint() {
    }

    /** @ios27: its panel is on the home screen and its files are in. */
    static boolean show(boolean ios16, boolean ios26, boolean watch, boolean ios27, boolean setupBusy) {
        return !ios16 && !ios26 && !watch && !ios27 && !setupBusy;
    }
}
