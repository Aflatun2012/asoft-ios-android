package com.asoft.ios;

import android.os.Handler;
import android.os.Looper;

import java.util.Arrays;

/**
 * A scripted check for looking at the first-run screen without the real checks: debug builds only (the activity takes
 * {@code adb shell am start -n com.asoft.ios/.OnboardingActivity --es demo strong|weak}). The times are made to show
 * what the real check does: one row slow enough for its ring part to creep, a caution in orange, a quick result.
 */
final class OnboardingDemo {
    private OnboardingDemo() {}

    /** Plays the script into {@code to} on the main thread; the returned Runnable stops it. */
    static Runnable play(boolean strong, OnboardingProbe.Listener to) {
        Handler h = new Handler(Looper.getMainLooper());
        String[] value;
        int[] state;
        long[] begin, end;
        if (strong) {
            value = new String[] {"SM8750", "12 GB", "Adreno 830, passed", "passed", "iOS 26, 16, watchOS work"};
            state = new int[] {OnboardingProbe.OK, OnboardingProbe.OK, OnboardingProbe.OK, OnboardingProbe.OK, OnboardingProbe.NEUTRAL};
            begin = new long[] {300, 1100, 1900, 3000, 8600};
            end = new long[] {900, 1700, 2900, 8400, 9200};
        } else {
            value = new String[] {"UMS9230E", "4 GB", "not supported yet", "needs an Adreno GPU", "iOS 16: up to 1 fps"};
            state = new int[] {OnboardingProbe.OK, OnboardingProbe.CAUTION, OnboardingProbe.CAUTION, OnboardingProbe.CAUTION, OnboardingProbe.CAUTION};
            begin = new long[] {300, 1100, 1900, 3000, 4600};
            end = new long[] {900, 1700, 2900, 4400, 5200};
        }
        for (int i = 0; i < OnboardingProbe.ROWS; i++) {
            int row = i;
            h.postDelayed(() -> to.row(row, OnboardingProbe.label(row), "checking", OnboardingProbe.CHECKING), begin[i]);
            h.postDelayed(() -> to.row(row, OnboardingProbe.label(row), value[row], state[row]), end[i]);
        }
        h.postDelayed(() -> to.done(pick(strong)), end[OnboardingProbe.ROWS - 1] + 100);
        return () -> h.removeCallbacksAndMessages(null);
    }

    private static OnboardingPick.Pick pick(boolean strong) {
        OnboardingPick.Pick p = new OnboardingPick.Pick();
        if (strong) {
            p.guest = "ios27";
            p.device = DeviceView.ISLAND;
            p.title = "iOS 27 fits this phone";
            p.line = "Not emulated: it runs on the phone's own chip.";
            p.caution = "Only measured on the Galaxy S25 Ultra so far.";
            p.also = "Also runs here: iOS 26, iOS 16, watchOS";
            p.button = "Set up iOS 27";
            p.otherLink = "Pick another system";
            p.quiet = false;
            p.others.addAll(Arrays.asList("iOS 26: runs here, slower than iOS 27.", "iOS 16: runs here.", "watchOS: runs here."));
        } else {
            p.guest = "ios16";
            p.device = DeviceView.HOME;
            p.title = "iOS 16 runs here, slowly";
            p.line = "It will be slow, and we'd rather say so now.";
            p.caution = "One report from this chip: up to 1 fps, barely usable.";
            p.also = "";
            p.button = "Set up iOS 16 anyway";
            p.otherLink = "Why not the others?";
            p.quiet = true;
            p.others.addAll(Arrays.asList("iOS 27: needs an Adreno GPU.", "iOS 26: the graphics test is not supported yet."));
        }
        return p;
    }
}
