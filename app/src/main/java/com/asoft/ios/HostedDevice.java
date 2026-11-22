package com.asoft.ios;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;

/**
 * Where the hosted XNU mode (iOS 27 without root) may be offered. It ran on one phone so far, a Galaxy S25 Ultra
 * (Adreno 830, kernel 6.6, Android 17), and OneiOS's engine has no licence for the app yet: for now the panel and the
 * service are for the debug build on the S25 Ultra only. K1 puts the real gate here (selftest, KGSL, kernel, RAM).
 */
final class HostedDevice {
    private HostedDevice() {}

    /** The phone the mode ran on: the Galaxy S25 Ultra (SM-S938B, -S938U ...). */
    static boolean modelOk(String model) {
        return model != null && model.startsWith("SM-S938");
    }

    static boolean debuggable(Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** The home screen's panel: the dev build on a phone the mode ran on. */
    static boolean panelShown(Context c) {
        return debuggable(c) && modelOk(Build.MODEL);
    }

    /** Why the mode is not offered on this phone (null: it is), in words for the screen. */
    static String problem(Context c) {
        if (!debuggable(c)) {
            return "iOS 27 is only in the dev build for now";
        }
        if (!modelOk(Build.MODEL)) {
            return "iOS 27 has only been tried on the Galaxy S25 Ultra (this is a " + Build.MODEL + ")";
        }
        return null;
    }
}
