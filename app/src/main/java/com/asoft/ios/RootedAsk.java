package com.asoft.ios;

/**
 * The one question at the app's start: "this phone has root, try the experimental rooted mode?". Asked once, on a
 * phone where root was found and the mode is offered; whatever the user answers (or whether they dismiss it) it is
 * not asked again, and the mode stays reachable from home. A phone without root, or one the mode is not offered on,
 * is not asked and does not use up the question. Pure (RootedAskTest); [RootedPrefs] is the store on the phone.
 */
final class RootedAsk {
    private RootedAsk() {}

    /** Where the once-only fact is kept. */
    interface Store {
        boolean getBoolean(String key);

        void putBoolean(String key, boolean value);
    }

    static final String KEY_ASKED = "asked";

    /** Whether the question is due now. */
    static boolean due(boolean rootFound, boolean offered, Store s) {
        return rootFound && offered && !s.getBoolean(KEY_ASKED);
    }

    /** The question is on screen: it is used up, whichever way it ends. */
    static void shown(Store s) {
        s.putBoolean(KEY_ASKED, true);
    }
}
