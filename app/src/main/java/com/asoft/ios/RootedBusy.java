package com.asoft.ios;

import android.content.Context;

/**
 * Whether anything of this app is running that the switch would end: it stops Android's framework, and every process of
 * the app with it, so an emulated iOS, the rootless iOS 27, a setup or an .ipa install would be lost without a save.
 * [reason] is pure (RootedBusyTest); [now] asks the app.
 */
final class RootedBusy {
    private RootedBusy() {}

    /** One sentence for the screen about the first thing that runs (hosted, guest, save, setup, ipa); null when nothing does. */
    static String reason(boolean guestRunning, String guestName, boolean saving, boolean setup, boolean hosted, boolean ipa) {
        if (hosted) {
            return "iOS 27 is running in the app: turn it off first. "
                    + "The switch stops Android, and it would end without a clean shutdown.";
        }
        if (guestRunning) {
            String name = guestName == null || guestName.isEmpty() ? "An emulated system" : guestName;
            return name + " is running in the app: turn it off (or save and close it) first. "
                    + "The switch stops Android, and it would be lost.";
        }
        if (saving) {
            return "A save is being written: wait for it to finish before the switch.";
        }
        if (setup) {
            return "A setup is running: let it finish, or pause it, before the switch.";
        }
        if (ipa) {
            return "An app is being installed into iOS 26: wait for it to finish before the switch.";
        }
        return null;
    }

    /** [reason] for what the app is doing now; null when nothing is in the switch's way. */
    static String now(Context c) {
        return reason(Guest.running(), Guest.osName(Guest.os(c)), Guest.saving(), Guest.setupOwns() || SetupService.busy(),
                HostedService.running(), Ipa26.busy());
    }
}
