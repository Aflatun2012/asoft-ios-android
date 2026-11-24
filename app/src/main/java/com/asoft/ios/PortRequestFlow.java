package com.asoft.ios;

import android.app.Activity;
import android.widget.Toast;

/**
 * The port request, as the screens start it: for a phone that has no port, and for a port that needs an update (its
 * maintainer's flag, or an Android version it was not run on). The screens call these two; what a request reads, shows and
 * opens is added to this class in the next change.
 */
final class PortRequestFlow {
    private PortRequestFlow() {
    }

    /** A phone with no port. */
    static void forNewPort(Activity a) {
        Toast.makeText(a, "The port request is not in this build yet", Toast.LENGTH_LONG).show();
    }

    /** A port that needs an update; @why is the maintainer's reason or the Android version line. */
    static void forUpdate(Activity a, PortFile port, String why) {
        Toast.makeText(a, "The port request is not in this build yet", Toast.LENGTH_LONG).show();
    }
}
